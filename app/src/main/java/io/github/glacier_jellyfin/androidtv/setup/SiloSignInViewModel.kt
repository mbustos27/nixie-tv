package io.github.glacier_jellyfin.androidtv.setup

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.glacier_jellyfin.androidtv.navigation.HomeRoute
import io.github.glacier_jellyfin.androidtv.navigation.SiloSignInRoute
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.jellyfin.ServerBusyException
import io.github.mbustos27.nixie.tv.silo.SiloAuth
import io.github.mbustos27.nixie.tv.silo.SiloClientFactory
import io.github.mbustos27.nixie.tv.silo.SiloContract
import io.github.mbustos27.nixie.tv.silo.SiloError
import io.github.mbustos27.nixie.tv.silo.SiloFailure
import io.github.mbustos27.nixie.tv.silo.SiloProfileInfo
import io.github.mbustos27.nixie.tv.silo.SiloSessions
import io.github.mbustos27.nixie.tv.silo.SiloTokens
import io.github.mbustos27.nixie.tv.silo.nixieSiloServerAt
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
enum class SiloStage { Code, Password, Profiles, Pin, Working }

enum class SiloField { Username, Password, Pin }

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
    val profiles: List<SiloProfileInfo> = emptyList(),
    val profileName: String = "",
    val status: Words? = null,
    val message: Words? = null,
    val field: SiloField? = null,
)

/**
 * TV 1.0.2 (Silo native, step 2a), finished natively in TV 1.1 (S0): the address typed is Silo's own. Sign in to Silo (a
 * code first, a password as the other way), pick the profile (and its PIN), and that native session **is** the sign-in:
 * the contract is checked (`system/info`), the server's own id (`system/identity`) and the account (`account/me`) are
 * read, and [SiloSessions.signIn] keeps the account's one session, encrypted with the accounts. No request goes to
 * Silo's Jellyfin layer (no `connect-info`, no `approve-handoff`, no Quick Connect).
 * The password, tokens, codes and PINs are never logged.
 */
@Suppress("MaxLineLength", "CyclomaticComplexMethod", "LoopWithTooManyJumpStatements", "TooGenericExceptionCaught")
@HiltViewModel
class SiloSignInViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    factory: SiloClientFactory,
    private val silo: SiloSessions,
    private val accounts: AccountRepository,
    private val sessions: SessionManager,
) : ViewModel() {

    private val siloAddress = savedStateHandle.toRoute<SiloSignInRoute>().address

    // one device id for the whole attempt: the login session Silo opens is recorded under it, and kept with the session
    private val deviceId = factory.freshDeviceId()
    private val deviceName = factory.deviceName
    private val api = SiloAuth(factory.create(siloAddress, deviceId))

    private val _state = MutableStateFlow(SiloUiState(siloAddress = siloAddress))
    val state: StateFlow<SiloUiState> = _state.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var job: Job? = null
    private var tokens: SiloTokens? = null
    private var profileId: String? = null
    private var deviceCode: String? = null
    private var viaPassword = false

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

    /** Ends the native session and the pending code (unless kept), and forgets the profile and the password. */
    private fun endSession(clearPassword: Boolean = true) {
        val t = tokens?.accessToken
        val code = deviceCode
        tokens = null
        deviceCode = null
        profileId = null
        if (clearPassword) _state.update { it.copy(password = "", pin = "", profileName = "") }
        if (t != null || code != null) {
            cleanup.launch {
                withContext(NonCancellable) {
                    code?.let { api.cancelDevice(it) }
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
            val start = api.startDevice(deviceName)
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
            tokens?.let { endSession(clearPassword = false) } // a second sign-in never keeps the first token
            try {
                tokens = api.login(s.username.trim(), s.password)
            } catch (e: SiloError) {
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
            _state.update { it.copy(password = "") } // the session is in; the password is no longer needed
            profileId = null
            chooseProfile()
        }
    }

    fun pickProfile(profile: SiloProfileInfo) {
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
            run { finish(profile, null) }
        }
    }

    fun submitPin() {
        val id = profileId ?: return
        val pin = _state.value.pin
        val token = tokens?.accessToken ?: return
        if (pin.isEmpty() || job?.isActive == true) return
        val profile = _state.value.profiles.firstOrNull { it.id == id } ?: return
        run {
            val granted = api.verifyPin(token, id, pin)
            if (granted == null) {
                _state.update { it.copy(pin = "", message = R.string.nixie_silo_wrong_pin to emptyList()) }
            } else {
                _state.update { it.copy(pin = "") }
                finish(profile, granted)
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
            } catch (e: SiloError) {
                if (e.failure != SiloFailure.Busy) throw e
                val asked = e.retryAfterMs?.let { (it / MS).toInt() } ?: interval
                pause = asked.coerceIn(interval.coerceIn(1, MAX_WAIT), MAX_WAIT)
                continue
            }
            pause = poll.pollAfter.coerceIn(1, MAX_WAIT)
            when (poll.status) {
                "denied", "canceled" -> return fail(R.string.nixie_silo_denied)

                "expired" -> return fail(R.string.nixie_silo_expired)

                else -> poll.tokens?.let { pair ->
                    deviceCode = null
                    tokens = pair
                    val chosen = poll.profileId
                    if (chosen == null) return chooseProfile()
                    // approved for one profile (its PIN, if any, already given on the other device)
                    val profiles = api.profiles(pair.accessToken)
                    val profile = profiles.firstOrNull { it.id == chosen } ?: SiloProfileInfo(chosen, "", false, false)
                    return finish(profile, poll.profileToken)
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
        val profiles = api.profiles(tokens!!.accessToken)
        val only = profiles.singleOrNull()
        when {
            only != null && !only.hasPin -> {
                _state.update {
                    it.copy(
                        profiles = profiles,
                        profileName = only.name.takeIf { _ -> !only.isPrimary }.orEmpty(),
                    )
                }
                finish(only, null)
            }

            profiles.isEmpty() -> fail(R.string.nixie_silo_refused)

            else -> _state.update { it.copy(stage = SiloStage.Profiles, profiles = profiles, status = null) }
        }
    }

    /**
     * The native session becomes the sign-in: the contract checked, the server's own id and the account read, and the
     * account's one session kept with the profile ([SiloSessions.signIn]); then the profile opens.
     */
    private suspend fun finish(profile: SiloProfileInfo, profileToken: String?) {
        val pair = tokens ?: return
        _state.update {
            it.copy(
                stage = SiloStage.Working,
                message = null,
                status = R.string.nixie_silo_status_signing to emptyList(),
            )
        }
        val info = api.systemInfo() // Nixie (TV 1.1, E): its build is the saved server's version
        refusal(SiloContract.check(info))?.let { return fail(it) }
        // Nixie (TV 1.1, E): a saved server at this Silo address (TV 1.0.2's, moved over) keeps its id and what it keyed
        val serverId = accounts.current().nixieSiloServerAt(siloAddress) ?: api.serverId()
        val account = api.account(pair.accessToken)
        if (left) return
        // Saved only now, as one step the viewer leaving cannot cut in two; from here the session is the account's
        val opened = withContext(NonCancellable) {
            // the review's Minor 4: the pair is the account's from here, so Back while it is saved never logs it out;
            // a save that fails ends it on Silo here instead
            tokens = null
            val user = try {
                val known = accounts.current().servers.firstOrNull { it.id == serverId }
                val server = ServerInfo(serverId, known?.name ?: hostOf(siloAddress), siloAddress, info.serverVersion)
                silo.signIn(server, pair, account, deviceId, profile, profileToken)
            } catch (e: Exception) {
                cleanup.launch { api.logout(pair.accessToken) }
                throw e
            }
            sessions.open(user.serverId, user.userId)
        }
        _state.update { it.copy(password = "", pin = "", status = null) }
        // kept, but it didn't open: never Home without a session (the review's Minor 6: its own words)
        if (!opened) return fail(R.string.nixie_silo_not_opened)
        if (left) return
        // TV 1.4: the note names the code only after the code (the box showed it after a password); a password sign-in
        // goes to Home with no note, as Jellyfin's password sign-in does
        if (!viaPassword) _events.send(UiEvent.Toast(R.string.quick_connect_signed_in))
        _events.send(UiEvent.Navigate(HomeRoute, clearBackStack = true))
    }

    // ---- words for what went wrong

    /** The words of a contract that stops the sign-in; null for one Nixie speaks. */
    private fun refusal(verdict: SiloContract.Verdict): Int? = when (verdict) {
        SiloContract.Verdict.UpdateNixie -> R.string.nixie_silo_update_nixie
        SiloContract.Verdict.ServerTooOld -> R.string.nixie_silo_server_too_old
        SiloContract.Verdict.Usable -> null
    }

    /** Any failure ends Silo's session and the code, forgets the profile and the password, and says it. */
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

    private fun failWith(e: SiloError) = fail(
        when (e.failure) {
            SiloFailure.Unreachable -> R.string.nixie_silo_unreachable to emptyList()

            SiloFailure.UpgradeRequired -> R.string.nixie_silo_update_nixie to emptyList()

            // the review's Minor 6: what Silo refused, what made no sense, and what failed on this TV, each in its words
            SiloFailure.Malformed -> R.string.nixie_silo_odd_answer to emptyList()

            SiloFailure.Busy -> NixieServerBusy.message(
                ServerBusyException(e.status, e.retryAfterMs?.let { (it / MS).toInt() }?.coerceAtMost(MAX_TOLD)),
            )

            else -> if (e.code == LOCAL_FAILURE) {
                R.string.nixie_silo_failed_here to emptyList()
            } else {
                R.string.nixie_silo_refused to emptyList()
            }
        },
    )

    private fun run(block: suspend () -> Unit) {
        job?.cancel()
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SiloError) {
                Log.w(TAG, "Silo answered ${e.status} (${e.failure}${e.code?.let { ", $it" }.orEmpty()})")
                if (!left) failWith(e)
            } catch (e: Exception) {
                // Anything else failed on this TV (saving, opening): plain words of its own, never a crash.
                Log.w(TAG, "The Silo sign-in failed on this TV (${e.javaClass.simpleName})")
                if (!left) fail(R.string.nixie_silo_failed_here)
            }
        }
    }

    private companion object {
        const val TAG = "SiloSignIn"

        /** SiloClient's code for a request OkHttp wouldn't make: a failure on this TV, not Silo's refusal. */
        const val LOCAL_FAILURE = "request_not_made"
        const val MS = 1_000L
        const val NS = 1_000_000_000L
        const val MS_NS = 1_000_000L
        const val MAX_WAIT = 60
        const val MAX_TOLD = 3_600

        /** What is left over when the viewer goes: cleanup that must outlive the view model. */
        val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun hostOf(address: String): String {
            val host = address.substringAfter("://").substringBefore('/').substringBefore(':')
            return host.ifEmpty { address }
        }
    }
}
