package io.github.glacier_jellyfin.androidtv.profiles

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.Profile
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.StartChoice
import io.github.glacier_jellyfin.androidtv.core.data.StartMode
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.profileChoice
import io.github.glacier_jellyfin.androidtv.core.data.settings.AccentColor
import io.github.glacier_jellyfin.androidtv.core.data.settings.AppearanceSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.startChoice
import io.github.glacier_jellyfin.androidtv.core.designsystem.PinKey
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.PublicUser
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerFinder
import io.github.glacier_jellyfin.androidtv.core.jellyfin.runSuspendCatching
import io.github.glacier_jellyfin.androidtv.navigation.HomeRoute
import io.github.glacier_jellyfin.androidtv.navigation.ProfilesRoute
import io.github.glacier_jellyfin.androidtv.navigation.ServerListRoute
import io.github.glacier_jellyfin.androidtv.navigation.SignInRoute
import io.github.glacier_jellyfin.androidtv.setup.ServerConnector
import io.github.glacier_jellyfin.androidtv.setup.ServerReachability
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.silo.SiloListed
import io.github.mbustos27.nixie.tv.silo.SiloOpened
import io.github.mbustos27.nixie.tv.silo.SiloPinAsk
import io.github.mbustos27.nixie.tv.silo.SiloPinCheck
import io.github.mbustos27.nixie.tv.silo.SiloWhoIsWatching
import io.github.mbustos27.nixie.tv.silo.nixieIsSilo
import io.github.mbustos27.nixie.tv.silo.nixieProfilesFor
import io.github.mbustos27.nixie.tv.start.StartFromSaved
import io.github.mbustos27.nixie.tv.start.StartMemory
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** [accent]: the profile's own accent, the surface behind its initial when it has no picture. */
data class ProfileCard(
    val profile: Profile,
    val imageUrl: String?,
    val accent: AccentColor = AppearanceSettings().accent,
)

data class ProfilesState(
    val server: StoredServer? = null,
    val profiles: List<ProfileCard> = emptyList(),
    val loading: Boolean = true,
    val pinFor: Profile? = null,
    val pin: String = "",
    val pinWrong: Boolean = false,
    /** The start profile is being opened; the profiles stay hidden meanwhile. */
    val starting: Boolean = false,
    /** The profile to focus first; otherwise the first one. */
    val focusUserId: String? = null,
    // Nixie (TV 1.1, E): a Silo PIN profile's PIN, checked by Silo.
    val nixieSiloPin: io.github.mbustos27.nixie.tv.silo.SiloPinAsk? = null,
)

@HiltViewModel
class ProfilesViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val accounts: AccountRepository,
    private val authenticator: Authenticator,
    private val sessions: SessionManager,
    private val settings: SettingsRepository,
    private val reachability: ServerReachability,
    private val finder: ServerFinder,
    private val connector: ServerConnector,
    // Nixie (tv-home-start): an app start opens the start profile from what is saved; the server is asked after.
    private val nixieStart: StartFromSaved,
    private val nixieMemory: StartMemory,
    // Nixie (TV 1.1, E): "Who's watching" on a Silo server: its accounts' profiles, Silo's PINs; never a Jellyfin request.
    private val nixieSilo: SiloWhoIsWatching,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<ProfilesRoute>()
    private val serverId = route.serverId

    private val _state = MutableStateFlow(ProfilesState(starting = route.appStart))
    val state: StateFlow<ProfilesState> = _state.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val publicUsers = MutableStateFlow<List<PublicUser>?>(null)
    private val nixieListed = MutableStateFlow<List<SiloListed>?>(null) // Nixie (TV 1.1, E): Silo's profiles

    init {
        viewModelScope.launch {
            val server = accounts.current().servers.firstOrNull { it.id == serverId }
            if (server == null) {
                _events.send(UiEvent.Navigate(ServerListRoute, clearBackStack = true))
                return@launch
            }
            // Nixie (tv-home-start): from what is saved, with no request (StartFromSaved).
            if (route.appStart && nixieStart.open(serverId, route.userId)) {
                _events.send(UiEvent.Navigate(HomeRoute, clearBackStack = true))
                return@launch
            }
            // Another server answering here was set up again: its profiles continue under its new id.
            val answering = if (server.nixieIsSilo) null else finder.identify(server.address) // Nixie (TV 1.1, E)
            if (answering != null && answering.id != serverId) {
                val moved = connector.adopt(answering)
                val next = ProfilesRoute(
                    answering.id,
                    appStart = route.appStart,
                    userId = route.userId?.let(moved::get),
                )
                _events.send(UiEvent.Navigate(next, replace = true))
                return@launch
            }
            _state.update { it.copy(server = server) }
            // Only "the single profile" needs the server's list; the other start modes decide right away.
            if (route.appStart && (route.userId != null || accounts.current().startProfile.mode != StartMode.Single) &&
                start(
                    publicUsers = null,
                )
            ) {
                return@launch
            }
            if (server.nixieIsSilo) return@launch nixieSiloStart(server) // Nixie (TV 1.1, E): Silo lists the profiles
            val users = runSuspendCatching { authenticator.publicUsers(server.address) }
            if (users.isFailure) {
                leaveUnreachable()
                return@launch
            }
            publicUsers.value = users.getOrNull()
            // Nobody to pick (no public users, nobody signed in here before): go straight to sign-in.
            if (users.getOrNull()?.isEmpty() == true && accounts.current().users.none { it.serverId == serverId }) {
                _events.send(UiEvent.Navigate(SignInRoute(serverId), replace = true))
                return@launch
            }
            if (_state.value.starting) start(users.getOrNull())
            _state.update { it.copy(loading = false) }
        }
        viewModelScope.launch {
            combine(
                accounts.state,
                publicUsers,
                settings.accents(serverId),
                nixieListed,
            ) { state, public, accents, silo ->
                state.nixieProfilesFor(serverId, public, silo) to accents // Nixie (TV 1.1, E)
            }.collect { (profiles, accents) ->
                val address = _state.value.server?.address
                _state.update { state ->
                    state.copy(
                        profiles = profiles.map { profile ->
                            val card = ProfileCard(profile, address?.let { imageUrl(it, profile) })
                            accents[profile.userId]?.let { card.copy(accent = it) } ?: card
                        },
                    )
                }
            }
        }
    }

    /** Opens the start profile, or focuses it when it needs its PIN (see [startChoice]). Returns true when this screen is left (see [open]). */
    private suspend fun start(publicUsers: List<PublicUser>?): Boolean {
        val state = accounts.current()
        val profiles = state.nixieProfilesFor(serverId, publicUsers, nixieListed.value) // Nixie (TV 1.1, E)
        val choice = route.userId?.let { profileChoice(it, profiles) } ?: state.startChoice(serverId, profiles)
        // Nixie (tv-home-start): what "the single profile" decided with the server's list, for the next start.
        if (route.userId == null && publicUsers != null && state.startProfile.mode == StartMode.Single) {
            nixieMemory.rememberSingle(serverId, (choice as? StartChoice.Open)?.userId)
        }
        when (choice) {
            StartChoice.Pick -> Unit

            is StartChoice.Focus -> _state.update { it.copy(focusUserId = choice.userId) }

            // Stays hidden on the way to Home; a revoked token lands on sign-in, and Back shows the profiles.
            is StartChoice.Open -> if (open(profiles.first { it.userId == choice.userId })) return true
        }
        _state.update { it.copy(starting = false) }
        return false
    }

    fun select(profile: Profile) {
        if (!profile.isSignedIn) {
            navigate(SiloWhoIsWatching.signInRoute(_state.value.server, serverId, profile.name)) // Nixie (TV 1.1, E)
            return
        }
        // Nixie (TV 1.1, E): a Silo PIN profile's PIN is Silo's to check
        if (profile.nixieSiloPin) return _state.update { it.copy(nixieSiloPin = SiloPinAsk(profile)) }
        if (profile.pinLocked) {
            _state.update { it.copy(pinFor = profile, pin = "", pinWrong = false) }
            return
        }
        viewModelScope.launch { open(profile) }
    }

    fun otherUser() = navigate(SiloWhoIsWatching.signInRoute(_state.value.server, serverId)) // Nixie (TV 1.1, E)

    fun changeServer() = navigate(ServerListRoute)

    fun dismissPin() = _state.update { it.copy(pinFor = null, pin = "", pinWrong = false) }

    fun pinKey(key: PinKey) {
        val current = _state.value
        val profile = current.pinFor ?: return
        val pin = when (key) {
            is PinKey.Digit -> (current.pin + key.value).take(4)
            PinKey.Delete -> current.pin.dropLast(1)
        }
        _state.update { it.copy(pin = pin, pinWrong = false) }
        if (pin.length < 4) return
        viewModelScope.launch {
            // Short pause so the fourth dot is visible before the result.
            delay(260)
            if (accounts.verifyPin(serverId, profile.userId, pin)) {
                dismissPin()
                open(profile)
            } else {
                _state.update { it.copy(pin = "", pinWrong = true) }
            }
        }
    }

    /** Returns true when this screen is left: the profile opened (and Home is on its way), or the server did not answer. */
    private suspend fun open(profile: Profile): Boolean {
        val server = _state.value.server ?: return false
        if (server.nixieIsSilo) return nixieSiloOpen(profile, proof = null) // Nixie (TV 1.1, E): no token to check
        val stored = accounts.current().users.firstOrNull {
            it.serverId == serverId && it.userId == profile.userId
        }
        val token = stored?.accessToken
        // A revoked token sends the user to sign-in, an unreachable server to the server list.
        // Nixie: asked as the profile's own device id (DeviceIds).
        val check = token?.let {
            runSuspendCatching { authenticator.isTokenValid(server.address, it, stored.deviceId) }
        }
        if (check?.isFailure == true) {
            leaveUnreachable()
            return true
        }
        if (check?.getOrNull() != true) {
            accounts.forgetToken(serverId, profile.userId)
            navigate(SignInRoute(serverId, profile.name))
            return false
        }
        if (!sessions.open(serverId, profile.userId)) return false
        _events.send(UiEvent.Navigate(HomeRoute, clearBackStack = true))
        return true
    }

    /** The server did not answer: the server list shows it as not reachable, and another server can be picked. */
    private suspend fun leaveUnreachable() {
        reachability.report(serverId, reachable = false)
        _events.send(UiEvent.Navigate(ServerListRoute, clearBackStack = true))
    }

    // ---- Nixie (TV 1.1, E): "Who's watching" on a Silo server (SiloWhoIsWatching)

    /** The accounts' profiles from Silo (no request without a session); nobody to pick opens Silo's sign-in. */
    private suspend fun nixieSiloStart(server: StoredServer) {
        val listed = nixieSilo.listed(serverId)
        if (listed == null) return leaveUnreachable()
        nixieListed.value = listed
        if (accounts.current().nixieProfilesFor(serverId, null, listed).isEmpty()) {
            _events.send(UiEvent.Navigate(SiloWhoIsWatching.signInRoute(server, serverId), replace = true))
            return
        }
        if (_state.value.starting) start(null)
        _state.update { it.copy(loading = false) }
    }

    private suspend fun nixieSiloOpen(profile: Profile, proof: String?): Boolean {
        val opened = nixieSilo.open(serverId, profile, nixieListed.value, proof)
        if (opened == SiloOpened.SignIn) {
            navigate(SiloWhoIsWatching.signInRoute(_state.value.server, serverId, profile.name))
            return false
        }
        _events.send(UiEvent.Navigate(HomeRoute, clearBackStack = true))
        return true
    }

    fun nixieSiloPinTyping(typing: Boolean) = _state.update { s ->
        s.copy(nixieSiloPin = s.nixieSiloPin?.copy(typing = typing))
    }

    fun nixieSiloPinText(pin: String) = _state.update { s -> s.copy(nixieSiloPin = s.nixieSiloPin?.copy(pin = pin)) }

    fun nixieSiloPinDismiss() = _state.update { it.copy(nixieSiloPin = null) }

    /** Continue: the PIN goes to Silo once (never again by itself: five wrong ones lock the profile). */
    fun nixieSiloPinContinue() {
        val ask = _state.value.nixieSiloPin ?: return
        if (ask.busy || ask.pin.isEmpty()) return
        _state.update { it.copy(nixieSiloPin = ask.copy(busy = true, words = null)) }
        viewModelScope.launch {
            val check = nixieSilo.checkPin(serverId, ask.profile, nixieListed.value, ask.pin)
            val words = SiloWhoIsWatching.wordsOf(check)
            _state.update { s -> s.copy(nixieSiloPin = s.nixieSiloPin?.copy(pin = "", busy = false, words = words)) }
            if (words != null) return@launch
            nixieSiloPinDismiss()
            if (check is SiloPinCheck.Granted) {
                nixieSiloOpen(ask.profile, check.proof)
            } else {
                navigate(SiloWhoIsWatching.signInRoute(_state.value.server, serverId, ask.profile.name))
            }
        }
    }

    private fun navigate(route: Any) {
        viewModelScope.launch { _events.send(UiEvent.Navigate(route)) }
    }

    private fun imageUrl(address: String, profile: Profile): String? = profile.nixieImageUrl // Nixie (TV 1.1.1): Silo's
        ?: runCatching { UUID.fromString(profile.userId) }.getOrNull()
            ?.let { authenticator.userImageUrl(address, it, profile.primaryImageTag) }
}
