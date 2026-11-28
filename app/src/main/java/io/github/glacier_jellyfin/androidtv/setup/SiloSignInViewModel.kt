package io.github.glacier_jellyfin.androidtv.setup

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.QuickConnectState
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerFinder
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.glacier_jellyfin.androidtv.core.jellyfin.SignInResult
import io.github.glacier_jellyfin.androidtv.core.jellyfin.SignedInUser
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.glacier_jellyfin.androidtv.navigation.HomeRoute
import io.github.glacier_jellyfin.androidtv.navigation.SiloSignInRoute
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.jellyfin.HintCheck
import io.github.mbustos27.nixie.tv.jellyfin.PublicUrl
import io.github.mbustos27.nixie.tv.jellyfin.ServerBusyException
import io.github.mbustos27.nixie.tv.jellyfin.SiloApi
import io.github.mbustos27.nixie.tv.jellyfin.SiloApiFactory
import io.github.mbustos27.nixie.tv.jellyfin.SiloConnectInfo
import io.github.mbustos27.nixie.tv.jellyfin.SiloException
import io.github.mbustos27.nixie.tv.jellyfin.SiloFailure
import io.github.mbustos27.nixie.tv.jellyfin.SiloProfile
import io.github.mbustos27.nixie.tv.start.NixieServerBusy
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the Silo sign-in screen shows. */
enum class SiloStage { Code, Password, Profiles, Pin, Address, Confirm, Working }

enum class SiloField { Username, Password, Pin, Address }

/** A string and its arguments, as the screen shows them. */
typealias Words = Pair<Int, List<Any>>

data class SiloUiState(
    val stage: SiloStage = SiloStage.Working,
    val siloAddress: String = "",
    val userCode: String = "",
    val verificationUri: String = "",
    val username: String = "",
    val password: String = "",
    val pin: String = "",
    val jellyfinAddress: String = "",
    val profiles: List<SiloProfile> = emptyList(),
    val profileName: String = "",
    /** The Jellyfin address Silo named, when the viewer is asked before it is used. */
    val proposed: String = "",
    val status: Words? = null,
    val message: Words? = null,
    val field: SiloField? = null,
)

/**
 * TV 1.0.2 (Silo native, step 2a): the address typed is Silo's own, which Jellyfin apps are not served at. Sign in to Silo
 * (a code first, a password as the other way), pick the profile (and its PIN), ask where its Jellyfin layer is, check that
 * address, and sign in there by Quick Connect approved with the native session (the password only when Silo says it works
 * there). The native session then ends; the saved server is the Jellyfin address, with Silo's kept beside it.
 * The password, tokens, codes and PINs are never logged.
 */
@Suppress("MaxLineLength", "CyclomaticComplexMethod", "LoopWithTooManyJumpStatements", "TooGenericExceptionCaught")
@HiltViewModel
class SiloSignInViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val factory: SiloApiFactory,
    private val finder: ServerFinder,
    private val authenticator: Authenticator,
    private val connector: ServerConnector,
    private val accounts: AccountRepository,
    private val sessions: SessionManager,
) : ViewModel() {

    private val siloAddress = savedStateHandle.toRoute<SiloSignInRoute>().address
    private val api: SiloApi = factory.create(siloAddress)

    private val _state = MutableStateFlow(SiloUiState(siloAddress = siloAddress))
    val state: StateFlow<SiloUiState> = _state.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var job: Job? = null
    private var token: String? = null
    private var profileId: String? = null
    private var profileToken: String? = null
    private var info: SiloConnectInfo? = null
    private var deviceCode: String? = null
    private var viaPassword = false
    private var pending: ServerInfo? = null

    /** The viewer has left the screen: nothing more is done for it, and it never navigates anywhere. */
    @Volatile
    private var left = false

    init {
        newCode()
    }

    // ---- leaving, and ending what is open

    /** The viewer left (Back, or the screen went away): the poll stops, Silo's session and open code end. Safe to call twice. */
    fun leave() {
        left = true
        job?.cancel()
        endSession()
    }

    override fun onCleared() = leave()

    /** Ends the native session and the pending code, whatever the reason, and forgets the profile and the layer password. */
    private fun endSession(clearPassword: Boolean = true) {
        val t = token
        val code = deviceCode
        token = null
        deviceCode = null
        profileId = null
        profileToken = null
        info = null
        pending = null
        if (clearPassword) _state.update { it.copy(password = "", pin = "", profileName = "", proposed = "") }
        if (t != null || code != null) {
            cleanup.launch {
                withContext(NonCancellable) {
                    code?.let { api.cancelDeviceLogin(it) }
                    t?.let { api.logout(it) }
                }
            }
        }
    }

    // ---- the viewer's actions

    fun setText(field: SiloField, value: String) = _state.update {
        when (field) {
            SiloField.Username -> it.copy(username = value)
            SiloField.Password -> it.copy(password = value)
            SiloField.Pin -> it.copy(pin = value)
            SiloField.Address -> it.copy(jellyfinAddress = value)
        }
    }

    fun edit(field: SiloField?) = _state.update { it.copy(field = field) }

    fun usePassword() {
        job?.cancel()
        endSession()
        viaPassword = true
        _state.update { it.copy(stage = SiloStage.Password, message = null, status = null) }
    }

    fun newCode() {
        endSession()
        viaPassword = false
        run {
            _state.update { it.copy(stage = SiloStage.Working, message = null, status = null) }
            val start = api.startDevice()
            deviceCode = start.deviceCode
            _state.update {
                it.copy(stage = SiloStage.Code, userCode = start.userCode, verificationUri = start.verificationUri)
            }
            pollCode(start.deviceCode, start.interval, start.expiresIn)
        }
    }

    fun signInWithPassword() {
        val s = _state.value
        if (s.username.isBlank() || s.password.isEmpty() || job?.isActive == true) return
        run {
            _state.update { it.copy(stage = SiloStage.Working, message = null, status = null) }
            token?.let { endSession(clearPassword = false) } // a second sign-in never keeps the first token
            try {
                token = api.login(s.username.trim(), s.password)
            } catch (e: SiloException) {
                if (e.failure == SiloFailure.Refused) {
                    _state.update {
                        it.copy(
                            stage = SiloStage.Password,
                            password = "",
                            message = R.string.nixie_silo_wrong_password to emptyList(),
                        )
                    }
                    return@run
                }
                throw e
            }
            profileId = null
            profileToken = null
            chooseProfile()
        }
    }

    fun pickProfile(profile: SiloProfile) {
        _state.update {
            it.copy(
                profileName = profile.name.takeIf { _ -> !profile.isPrimary }.orEmpty(),
                message = null,
            )
        }
        if (profile.hasPin) {
            profileId = profile.id
            _state.update { it.copy(stage = SiloStage.Pin, pin = "") }
        } else {
            run { useProfile(profile.id, null) }
        }
    }

    fun submitPin() {
        val id = profileId ?: return
        val pin = _state.value.pin
        if (pin.isEmpty() || job?.isActive == true) return
        run {
            val granted = api.verifyPin(token!!, id, pin)
            if (granted == null) {
                _state.update { it.copy(pin = "", message = R.string.nixie_silo_wrong_pin to emptyList()) }
            } else {
                useProfile(id, granted)
            }
        }
    }

    fun useJellyfinAddress() {
        val typed = _state.value.jellyfinAddress.trim()
        if (job?.isActive == true) return
        if (!typed.startsWith("http://", true) && !typed.startsWith("https://", true)) {
            _state.update { it.copy(message = R.string.nixie_silo_address_incomplete to emptyList()) }
            return
        }
        run {
            val found = checkJellyfin(typed)
            if (found == null) {
                val host = typed.substringAfter("://").substringBefore('/')
                _state.update { it.copy(message = R.string.nixie_silo_address_bad to listOf(host)) }
            } else {
                signInThere(found)
            }
        }
    }

    // ---- the steps

    /** Polls at Silo's pace (never faster than asked, never over [MAX_WAIT]) until the code is settled or [expiresIn] has passed. */
    private suspend fun pollCode(
        code: String,
        interval: Int,
        expiresIn: Int,
    ) {
        val deadline = System.nanoTime() + expiresIn.coerceAtLeast(1) * NS
        var pause = interval.coerceIn(1, MAX_WAIT)
        while (true) {
            val remaining = (deadline - System.nanoTime()) / MS_NS
            if (remaining <= 0) break
            delay(minOf(pause * MS, remaining))
            if (System.nanoTime() >= deadline) break
            val poll = try {
                api.pollDevice(code)
            } catch (e: SiloException) {
                if (e.failure != SiloFailure.Busy) throw e
                pause = (e.retryAfterSeconds ?: interval).coerceIn(interval.coerceIn(1, MAX_WAIT), MAX_WAIT)
                continue
            }
            pause = poll.pollAfter.coerceIn(1, MAX_WAIT)
            when (poll.status) {
                "denied", "canceled" -> return fail(R.string.nixie_silo_denied)

                "expired" -> return fail(R.string.nixie_silo_expired)

                else -> if (poll.accessToken != null) {
                    deviceCode = null
                    token = poll.accessToken
                    profileId = poll.profileId?.takeIf { it.isNotEmpty() }
                    profileToken = poll.profileToken?.takeIf { it.isNotEmpty() }
                    return if (profileId != null) handoff() else chooseProfile()
                }
            }
        }
        fail(R.string.nixie_silo_expired)
    }

    private suspend fun chooseProfile() {
        _state.update {
            it.copy(
                stage = SiloStage.Working,
                status = R.string.nixie_silo_status_profiles to emptyList(),
            )
        }
        val profiles = api.profiles(token!!)
        val only = profiles.singleOrNull()
        when {
            only != null && !only.hasPin -> {
                _state.update { it.copy(profileName = only.name.takeIf { _ -> !only.isPrimary }.orEmpty()) }
                useProfile(only.id, null)
            }

            profiles.isEmpty() -> fail(R.string.nixie_silo_refused)

            else -> _state.update { it.copy(stage = SiloStage.Profiles, profiles = profiles, status = null) }
        }
    }

    private suspend fun useProfile(id: String, granted: String?) {
        profileId = id
        profileToken = granted
        handoff()
    }

    /** Asks where the Jellyfin layer is, and checks that address. */
    private suspend fun handoff() {
        _state.update {
            it.copy(
                stage = SiloStage.Working,
                message = null,
                status = R.string.nixie_silo_status_asking to emptyList(),
            )
        }
        val connect = api.connectInfo(token!!)
        info = connect
        if (!connect.enabled) return fail(R.string.nixie_silo_layer_off)
        when (val trust = PublicUrl.judge(siloAddress, connect.publicUrl)) {
            is HintCheck.Same -> checkJellyfin(trust.url)?.let { return signInThere(it) }

            // Another address: only a look at who answers (no credentials), then the viewer is asked before it is used.
            is HintCheck.Ask -> checkJellyfin(trust.url)?.let { found ->
                pending = found
                return _state.update {
                    it.copy(
                        stage = SiloStage.Confirm,
                        status = null,
                        proposed = trust.url,
                        message = R.string.nixie_silo_confirm to listOf(trust.url),
                    )
                }
            }

            HintCheck.Rejected -> Unit
        }
        _state.update {
            it.copy(stage = SiloStage.Address, status = null, message = R.string.nixie_silo_no_address to emptyList())
        }
    }

    /** The viewer accepted the address Silo named. */
    fun acceptProposed() {
        val found = pending ?: return
        if (job?.isActive == true) return
        run { signInThere(found) }
    }

    /** The viewer wants to type the Jellyfin address instead. */
    fun typeAnother() {
        pending = null
        _state.update {
            it.copy(
                stage = SiloStage.Address,
                proposed = "",
                message = R.string.nixie_silo_no_address to emptyList(),
            )
        }
    }

    /** One look at an address: the Jellyfin server answering there (the address is only a hint), or null. */
    private suspend fun checkJellyfin(address: String): ServerInfo? {
        val host = address.substringAfter("://").substringBefore('/')
        _state.update {
            it.copy(
                stage = SiloStage.Working,
                status = R.string.nixie_silo_status_checking to listOf(host),
            )
        }
        return finder.identify(address.trimEnd('/'))
    }

    /** Quick Connect on the Jellyfin address, approved with the native session; the password only when Silo says it works there. */
    private suspend fun signInThere(server: ServerInfo) {
        _state.update { it.copy(stage = SiloStage.Working, status = R.string.nixie_silo_status_signing to emptyList()) }
        var user: SignedInUser? = null
        try {
            authenticator.quickConnect(server).collect { qc ->
                when (qc) {
                    is QuickConnectState.WaitingForApproval -> api.approveHandoff(
                        token!!,
                        profileId!!,
                        profileToken,
                        qc.code,
                    )

                    is QuickConnectState.Authorized -> user = qc.user

                    else -> Unit
                }
            }
        } catch (e: SiloException) {
            Log.w(TAG, "The handoff was refused (${e.failure} ${e.status})")
        }
        if (user == null && info?.passwordLoginAvailable == true && _state.value.password.isNotEmpty()) {
            val s = _state.value
            val name = s.username.trim() + s.profileName.takeIf { it.isNotEmpty() }?.let { "#$it" }.orEmpty()
            user = (authenticator.signIn(server, name, s.password) as? SignInResult.Success)?.user
        }
        val signedIn = user
        when {
            signedIn == null -> fail(R.string.nixie_silo_handoff_failed)

            left -> authenticator.signOut(server.address, signedIn.accessToken, signedIn.deviceId)

            // gone: end what was made
            else -> finish(server, signedIn)
        }
    }

    private suspend fun finish(server: ServerInfo, user: SignedInUser) {
        // Saved only now, after the Jellyfin sign-in worked, and as one step the viewer leaving cannot cut in two.
        withContext(NonCancellable) {
            connector.adopt(server)
            accounts.rememberServer(server)
            accounts.rememberSilo(server.id, siloAddress)
            accounts.rememberSignIn(user)
            sessions.open(user.serverId, user.userId.toString())
        }
        endSession()
        if (left) return
        _events.send(UiEvent.Toast(R.string.quick_connect_signed_in))
        _events.send(UiEvent.Navigate(HomeRoute, clearBackStack = true))
    }

    // ---- words for what went wrong

    /** Any failure ends Silo's session and the code, forgets the profile and the layer password, and says it. */
    private fun fail(words: Words) {
        endSession()
        _state.update {
            it.copy(
                stage = if (viaPassword) SiloStage.Password else SiloStage.Code,
                status = null,
                message = words,
                userCode = "",
            )
        }
    }

    private fun fail(message: Int) = fail(message to emptyList())

    private fun failWith(e: SiloException) = fail(
        when (e.failure) {
            SiloFailure.Unreachable -> R.string.nixie_silo_unreachable to emptyList()

            SiloFailure.Busy -> NixieServerBusy.message(
                ServerBusyException(e.status, e.retryAfterSeconds?.coerceAtMost(MAX_TOLD)),
            )

            else -> R.string.nixie_silo_refused to emptyList()
        },
    )

    private fun run(block: suspend () -> Unit) {
        job?.cancel()
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SiloException) {
                Log.w(TAG, "Silo answered ${e.status} (${e.failure})")
                if (!left) failWith(e)
            } catch (e: Exception) {
                // Anything else (a reply of another shape, a failure on the Jellyfin side): plain words, never a crash.
                Log.w(TAG, "The Silo sign-in failed (${e.javaClass.simpleName})")
                if (!left) fail(R.string.nixie_silo_refused)
            }
        }
    }

    private companion object {
        const val TAG = "SiloSignIn"
        const val MS = 1_000L
        const val NS = 1_000_000_000L
        const val MS_NS = 1_000_000L
        const val MAX_WAIT = 60
        const val MAX_TOLD = 3_600

        /** What is left over when the viewer goes: cleanup that must outlive the view model. */
        val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
