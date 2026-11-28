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
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the Silo sign-in screen shows. */
enum class SiloStage { Code, Password, Profiles, Pin, Address, Working }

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

    init {
        newCode()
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
        _state.update { it.copy(stage = SiloStage.Password, message = null, status = null) }
    }

    fun newCode() {
        run {
            _state.update { it.copy(stage = SiloStage.Working, message = null, status = null) }
            val start = api.startDevice()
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

    private suspend fun pollCode(
        deviceCode: String,
        interval: Int,
        expiresIn: Int,
    ) {
        var waited = 0
        var pause = interval
        while (waited <= expiresIn) {
            delay(pause * MS)
            waited += pause
            val poll = try {
                api.pollDevice(deviceCode)
            } catch (e: SiloException) {
                if (e.failure != SiloFailure.Busy) throw e
                pause = (e.retryAfterSeconds ?: interval).coerceIn(interval, MAX_WAIT)
                continue
            }
            pause = poll.pollAfter
            when (poll.status) {
                "denied", "canceled" -> return fail(R.string.nixie_silo_denied)

                "expired" -> return fail(R.string.nixie_silo_expired)

                else -> if (poll.accessToken != null) {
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
        val hint = connect.publicUrl.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
        val found = hint?.let { checkJellyfin(it) }
        if (found != null) return signInThere(found)
        _state.update {
            it.copy(stage = SiloStage.Address, status = null, message = R.string.nixie_silo_no_address to emptyList())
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
        user?.let { finish(server, it) } ?: fail(R.string.nixie_silo_handoff_failed)
    }

    private suspend fun finish(server: ServerInfo, user: SignedInUser) {
        token?.let { api.logout(it) }
        token = null
        _state.update { it.copy(password = "", pin = "") }
        connector.adopt(server)
        accounts.rememberServer(server)
        accounts.rememberSilo(server.id, siloAddress)
        accounts.rememberSignIn(user)
        sessions.open(user.serverId, user.userId.toString())
        _events.send(UiEvent.Toast(R.string.quick_connect_signed_in))
        _events.send(UiEvent.Navigate(HomeRoute, clearBackStack = true))
    }

    // ---- words for what went wrong

    private fun fail(message: Int) {
        val back = if (token != null) SiloStage.Password else SiloStage.Code
        _state.update { it.copy(stage = back, status = null, message = message to emptyList(), password = "") }
        if (back == SiloStage.Code) _state.update { it.copy(userCode = "") }
    }

    private fun failWith(e: SiloException) {
        val words = when (e.failure) {
            SiloFailure.Unreachable -> R.string.nixie_silo_unreachable to emptyList()
            SiloFailure.Busy -> NixieServerBusy.message(ServerBusyException(e.status, e.retryAfterSeconds))
            else -> R.string.nixie_silo_refused to emptyList()
        }
        _state.update {
            it.copy(
                stage = if (token != null) SiloStage.Password else SiloStage.Code,
                status = null,
                message = words,
                userCode = "",
            )
        }
    }

    private fun run(block: suspend () -> Unit) {
        job?.cancel()
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SiloException) {
                Log.w(TAG, "Silo answered ${e.status} (${e.failure})")
                failWith(e)
            }
        }
    }

    private companion object {
        const val TAG = "SiloSignIn"
        const val MS = 1_000L
        const val MAX_WAIT = 60
    }
}
