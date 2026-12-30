package io.github.glacier_jellyfin.androidtv.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.channels.HomeLaunches
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeContent
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.HomeSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.jellyfin.runSuspendCatching
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.glacier_jellyfin.androidtv.navigation.NavTarget
import io.github.glacier_jellyfin.androidtv.navigation.PlayerRoute
import io.github.glacier_jellyfin.androidtv.navigation.ProfilesRoute
import io.github.glacier_jellyfin.androidtv.navigation.ServerListRoute
import io.github.glacier_jellyfin.androidtv.navigation.navEvent
import io.github.glacier_jellyfin.androidtv.navigation.routeFor
import io.github.glacier_jellyfin.androidtv.parental.PinGate
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.channels.NixieWatchNext
import io.github.mbustos27.nixie.tv.data.ContinueWatchingRemovals
import io.github.mbustos27.nixie.tv.data.ContinueWatchingRules
import io.github.mbustos27.nixie.tv.data.ContinueWatchingServer
import io.github.mbustos27.nixie.tv.data.HideFailure
import io.github.mbustos27.nixie.tv.data.HideNotice
import io.github.mbustos27.nixie.tv.data.HideRow
import io.github.mbustos27.nixie.tv.data.HomeProgress
import io.github.mbustos27.nixie.tv.data.HomeStart
import io.github.mbustos27.nixie.tv.data.HomeViews
import io.github.mbustos27.nixie.tv.data.LiveUpdates
import io.github.mbustos27.nixie.tv.data.NixieExtrasAnswer
import io.github.mbustos27.nixie.tv.data.RemovalNotice
import io.github.mbustos27.nixie.tv.data.SavedHome
import io.github.mbustos27.nixie.tv.data.SavedHomePage
import io.github.mbustos27.nixie.tv.data.ShowHides
import io.github.mbustos27.nixie.tv.data.StartLine
import io.github.mbustos27.nixie.tv.data.UserDataChange
import io.github.mbustos27.nixie.tv.data.localNow
import io.github.mbustos27.nixie.tv.data.withExtras
import io.github.mbustos27.nixie.tv.data.withUserData
import io.github.mbustos27.nixie.tv.home.NixieHomeTimes
import io.github.mbustos27.nixie.tv.home.NixieRow
import io.github.mbustos27.nixie.tv.silo.SiloHideServer
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

data class HomeState(
    val loading: Boolean = true,
    val failed: Boolean = false,
    val content: HomeContent? = null,
    val userName: String = "",
    val settings: HomeSettings = HomeSettings(),
    // Nixie (tv-home-start): every row is in.
    val nixieSettled: Boolean = false,
    // Nixie (tv-home-two-rows): each row's answer is known (saved or from the server), so an empty one says so.
    val nixieContinueWatchingIn: Boolean = false,
    val nixieUpNextIn: Boolean = false,
    // Nixie (TV 1.5.4): the rows whose read failed with nothing known of them: they say so, never that they are empty.
    val nixieUnread: Set<NixieRow> = emptySet(),
    // Nixie (tv-1.0-fixes): no profile is signed in (its server was removed, say): Home asks nothing and gives way.
    val nixieSignedOut: Boolean = false,
    // Nixie (TV 1.5.0): how often the For you rows were ranked again on a wake; they start at their first card then.
    val nixieRankedAgain: Int = 0,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val repository: HomeRepository,
    private val sessions: SessionManager,
    private val settings: SettingsRepository,
    private val parental: ParentalControl,
    private val ageFilter: AgeFilter,
    playback: PlaybackRepository,
    private val details: DetailRepository,
    launches: HomeLaunches,
    // Nixie: Remove from Continue watching, with an Undo (NixieHomeRows).
    continueWatchingServer: ContinueWatchingServer,
    // Nixie: rows follow the server live (LiveUserData).
    private val nixieLive: LiveUpdates,
    // Nixie (tv-watchnext): the home screen's Continue watching follows removals and Undo (NixieWatchNext).
    private val nixieWatchNext: NixieWatchNext,
    // Nixie (tv-home-start): Home from what is saved, its rows as they answer, and the start's timings.
    private val nixieSaved: SavedHome,
    private val nixieStartLine: StartLine,
    private val nixieAccounts: AccountRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(
        HomeState(userName = sessions.session.value?.user?.name.orEmpty(), settings = settings.settings.value.home),
    )
    val state: StateFlow<HomeState> = _state.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    val pin = PinGate(viewModelScope, parental) { _events.send(it) }

    // Nixie: removals from Continue watching; the row as the server last answered, and when it was asked.
    val nixieRemovals = ContinueWatchingRemovals(viewModelScope, continueWatchingServer, profile = {
        sessions.session.value?.let { "${it.server.id}/${it.user.userId}" }
    })
    private var nixieAnswer: Pair<List<MediaItem>, Long> = emptyList<MediaItem>() to 0L

    /** Nixie: the card whose menu (Details, and Remove from Continue watching) is open. */
    val nixieRemoveAsk = MutableStateFlow<MediaItem?>(null)

    /** Nixie (TV 1.1.1, F1): the row of the card whose menu is open; Up next's menu has no Remove. */
    val nixieMenuRow = MutableStateFlow(NixieRow.ContinueWatching)

    // Nixie (TV 1.2, B8): Hide show from Continue watching and Up next, on Silo, with an Undo (ShowHides); Up next as
    // the server last answered, and when each row's answer was asked for the hides (a row carried over from an earlier
    // load keeps its own). The requests outlive Home (a profile switch, Quit): an Undo shown working is sent, and the
    // home screen's rows follow it.
    val nixieHides = ShowHides(
        viewModelScope,
        SiloHideServer { sessions.session.value?.silo },
        profile = { sessions.session.value?.let { "${it.server.id}/${it.user.userId}" } },
        calls = nixieHideCalls,
        onBack = { ids -> ids.forEach(nixieWatchNext::restored) },
    )
    private var nixieUpNextAnswer: List<MediaItem> = emptyList()
    private var nixieContinueHidesAsked = 0L
    private var nixieUpNextHidesAsked = 0L

    // Nixie (tv-home-start): declared before init, which starts the first load.
    private var nixieLoaded = false
    private var nixieRun: Job? = null
    private var nixieAgain: Job? = null // Nixie (TV 1.5.0): the For you rows ranked again (nixieAwake)
    private var nixieDue: (() -> Boolean)? = null // Nixie (TV 1.5.0): that ranking is still to come; its inRow
    private var nixieAllIn = false // Nixie (TV 1.5): a load ran to its end, every part of Home asked
    private var nixieMissed = false // Nixie (TV 1.5.5): the last load didn't get both rows (nixieReturned)
    val nixieTimes = NixieHomeTimes(
        nixieStartLine,
        profile = { sessions.session.value?.let { "${it.server.id}/${it.user.userId}" } },
        // The live updates' socket, once Home is drawn: never in the way of its first rows.
        firstDrawn = { nixieLive.live.start() },
    )

    // Nixie (tv-1.0-fixes): the server of the profile Home was for, for "Who's watching?" once nobody is signed in.
    private var nixieServerId: String? = sessions.session.value?.server?.id

    init {
        // Nixie (tv-1.0-fixes): a session that ends under Home (the server removed in the server list above it) stops
        // its loads at once; refreshes after it ask nothing (nixieRows).
        viewModelScope.launch {
            sessions.session.collect { session ->
                if (session == null) nixieSignedOut() else nixieServerId = session.server.id
            }
        }
        // A title picked on the Android TV home screen opens on top of Home.
        sessions.session.value?.let { launches.take(it.server.id, it.user.userId) }?.let { launch ->
            viewModelScope.launch {
                // Nixie (tv-watchnext): an entry of the home screen's Continue watching plays from where it was left.
                if (launch.play && nixiePlayLaunch(launch.itemId)) return@launch
                _events.send(UiEvent.Navigate(DetailRoute(launch.itemId)))
            }
        }
        load()
        // Back from the player: "continue watching" and progress bars follow what was just watched.
        viewModelScope.launch { playback.stopped.collect { refresh() } }
        // Marked watched or unwatched on a detail page.
        viewModelScope.launch { details.playedChanged.collect { refresh() } }
        // Nixie (tv-home-two-rows): Home is Continue watching and Up next only; no favorites, Live TV or hero follow.
        nixieFollowRemovals() // Nixie: Undo cards come and go; notices as toasts.
    }

    /** Reloads in the background: no spinner, and what is on screen stays if it fails. */
    private fun refresh() {
        // Nixie (tv-home-start): row by row over what is on screen.
        nixieRows(retry = false)
    }

    /**
     * Nixie (tv-home-two-rows): the top bar's Home came back to this Home (nixieBackToHome): what it shows stays, with no
     * spinner, and Continue watching and Up next are asked again behind it, nothing else. A Home still loading goes on.
     * TV 1.5: a load this ends before its other parts were in (the watchlist, For you, the libraries): they are asked
     * for again.
     */
    fun nixieBackHere() {
        if (_state.value.content == null) return
        nixieRows(retry = false, topBar = !nixieAllIn)
    }

    /**
     * Nixie (TV 1.5.5): Home is on screen again (Back from a page, the app to the front). Rows whose last read failed
     * are read again, a Home that couldn't load at all as a whole; with none, or a load under way, nothing is asked.
     */
    fun nixieReturned() {
        if (!nixieMissed || nixieRun?.isActive == true) return
        if (_state.value.content == null) load() else nixieRows(retry = false, topBar = !nixieAllIn)
    }

    /**
     * Nixie (TV 1.5.0): the app came back to the front with Home on it, after a night's standby say. An old For you
     * ranking is made anew, once: the rows change together when it is in, and stay as they are when it can't be read,
     * when Home was left meanwhile ([nixieLeft]) or while [inRow] says that a row they would move has the focus. A load
     * that starts meanwhile (a wake's live updates ask for one about 2 s later) goes first, then the ranking.
     */
    fun nixieAwake(inRow: () -> Boolean) {
        if (_state.value.content == null || inRow() || !repository.nixieForYouOld()) return
        nixieDue = inRow
        nixieRankAgain(inRow)
    }

    private fun nixieRankAgain(inRow: () -> Boolean) {
        nixieAgain?.cancel()
        nixieAgain = viewModelScope.launch {
            nixieRun?.join()
            val answer = repository.nixieForYouAgain(localNow())
            nixieDue = null // once a wake, whatever came of it
            val again = answer ?: return@launch
            val content = _state.value.content ?: return@launch
            if (inRow()) return@launch
            again.shown()
            val now = content.withExtras(NixieExtrasAnswer(null, null, again.rows))
            _state.update { it.copy(content = now, nixieRankedAgain = it.nixieRankedAgain + 1) }
            val session = sessions.session.value ?: return@launch
            nixieSave(nixieSavedKey(session.server.id, session.user.userId), now)
        }
    }

    /** Nixie (TV 1.5.0): Home gives way to a page or the background: Back finds its rows as they were. */
    fun nixieLeft() {
        nixieDue = null
        nixieAgain?.cancel()
    }

    fun load() {
        // Nixie (tv-home-start): what is saved first, then each row as it answers (nixieRows); Retry shows the spinner.
        val retry = nixieLoaded
        nixieLoaded = true
        if (retry) _state.update { it.copy(loading = true, failed = false) }
        nixieRows(retry = retry)
    }

    /** Starts at once, so the age limit is checked here rather than on a detail page. */
    fun play(item: MediaItem) = pin.openTitle(
        ageFilter,
        id = item.id,
        name = item.title,
        rating = item.officialRating,
        parents = listOfNotNull(item.seriesId),
    ) {
        if (item.kind != ItemKind.Series) {
            navigate(PlayerRoute(item.id.toString()))
            return@openTitle
        }
        // A show has no file of its own: its next episode plays, as on its page. With none
        // (all watched, say), the page opens to pick one.
        viewModelScope.launch {
            val next = runSuspendCatching { details.nextEpisode(item.id) }.getOrNull()
            navigate(if (next != null) PlayerRoute(next.id.toString()) else DetailRoute(item.id.toString()))
        }
    }

    fun openDetails(item: MediaItem) = navigate(routeFor(item))

    /** Design: episodes open their episode page, movies start playing. */
    // Nixie (TV 1.1.1, F1): every Continue watching and Up next card plays on OK, episodes too (through the PIN gate);
    // the page is in the card's menu (nixieMenuDetails). The TV's home screen rows open as before (nixiePlayLaunch).
    fun openContinueWatching(item: MediaItem) = play(item)

    fun onNav(target: NavTarget) {
        val event = sessions.navEvent(target, current = NavTarget.Home) ?: return
        viewModelScope.launch { _events.send(event) }
    }

    private fun navigate(route: Any) {
        viewModelScope.launch { _events.send(UiEvent.Navigate(route)) }
    }

    // ---- Nixie (tv-home-start): Home from what is saved, then each row as it answers (HomeStart, SavedHome) ----

    /**
     * One load of Home's rows: Home as it last showed comes first (saved on the device, or in memory when Home opens
     * again), then each row replaces its part as it answers; with nothing saved, Home draws once its first row is in
     * ([HomeStart.drawable]). Nixie (tv-home-two-rows): Continue watching and Up next only, then the top bar's
     * libraries; the hero shows the focused card and asks for nothing. A newer load (a refresh, a Retry) ends this one.
     * [retry]: the user asked again after a failure, so nothing saved stands in.
     */
    private fun nixieRows(retry: Boolean, topBar: Boolean = true) {
        val session = sessions.session.value ?: run {
            nixieSignedOut() // Nixie (tv-1.0-fixes): was "failed", with a Retry that could only fail again
            return
        }
        nixieEndRun(topBar)
        nixieRun = viewModelScope.launch {
            nixieTimes.begin()
            val profileSettings = settings.current()
            val savedKey = nixieSavedKey(session.server.id, session.user.userId)
            _state.update { it.copy(settings = profileSettings.home, nixieSettled = false) }
            if (_state.value.content == null && !retry) nixieShowSaved(savedKey)
            val asked = nixieRemovals.stamp()
            val hidesAsked = nixieHides.stamp() // Nixie (TV 1.2, B8)
            val previous = _state.value.content?.copy(continueWatching = nixieAnswer.first, upNext = nixieUpNextAnswer)
            var last: HomeProgress? = null
            // Nixie (TV 1.2, B8): each row takes this load's stamps when its own answer lands, not before (an Up next
            // carried over under a newer stamp hid the cards an Undo had put back, and a removed card came back).
            val landed = NixieRowsLanded()
            HomeStart.rows(
                repository,
                previous,
                profileSettings.nixieHome,
                localNow(),
                timing = { part, ms, ok -> Log.d(TAG, "Home's $part: ${if (ok) "in" else "failed"} after $ms ms") },
                topBar = topBar,
            ).collect { p ->
                last = p
                nixieMissed = p.missed // Nixie (TV 1.5.5)
                if (landed.continueWatching(p)) {
                    nixieAnswer = p.content.continueWatching to asked
                    nixieContinueHidesAsked = hidesAsked
                }
                if (landed.upNext(p)) {
                    nixieUpNextAnswer = p.content.upNext
                    nixieUpNextHidesAsked = hidesAsked
                }
                nixieDraw(p, savedKey)
                // Both rows in: Home is settled (the top bar's libraries may still come, after them).
                if (p.settled && !p.failed && !_state.value.nixieSettled) _state.update { it.copy(nixieSettled = true) }
                // Nixie (TV 1.5): the page is saved without waiting for the For you rows, and again with them
                if (landed.rest(p)) nixieSave(savedKey, p.content)
            }
            val done = last ?: return@launch
            if (done.failed) return@launch
            nixieAllIn = true // Nixie (TV 1.5): a load of the two rows only follows one of every part
            nixieSave(savedKey, done.content)
        }
        nixieDue?.let(::nixieRankAgain) // Nixie (TV 1.5.0): the ranking this load ended, after it
    }

    /** Nixie (TV 1.5): the load under way gives way to a new one, of every part of Home ([whole]) or its two rows. */
    private fun nixieEndRun(whole: Boolean) {
        nixieRun?.cancel()
        nixieAgain?.cancel() // Nixie (TV 1.5.0): the new load starts from the rows shown now
        if (whole) nixieAllIn = false
    }

    /** Keeps Home as [content] has it, for the next start. */
    private suspend fun nixieSave(savedKey: String, content: HomeContent) {
        val page = nixieKept(content)
        withContext(nixieSaver) { nixieSaved.write(savedKey, page) }
    }

    /** Nixie (TV 1.5.4): one write after the other, in the order asked. */
    private val nixieSaver = Dispatchers.IO.limitedParallelism(1)

    private fun nixieKept(content: HomeContent): SavedHomePage {
        // Nixie (TV 1.2, B8): no card of a show hidden now, or after its row was asked (a cold start would show it).
        val rows = content.copy(
            // Nixie (TV 1.5.4): less what was removed too.
            continueWatching = nixieHides.saved(
                HideRow.ContinueWatching,
                nixieRemovals.saved(nixieAnswer.first, nixieAnswer.second),
                nixieContinueHidesAsked,
            ),
            upNext = nixieHides.saved(HideRow.UpNext, nixieUpNextAnswer, nixieUpNextHidesAsked),
        )
        // Nixie (TV 1.5.4): a row never read is not kept as an empty one.
        val now = _state.value
        return SavedHomePage(rows, repository.liveTv.value, now.nixieContinueWatchingIn, now.nixieUpNextIn)
    }

    /**
     * Nixie (TV 1.5.4): a card removed or hidden, or put back: the saved page follows at once. It was written by a load
     * only, so Home opened again (the app started anew) showed the card until the server's answer.
     */
    private fun nixieKeepShown() {
        val key = nixieRowsKey?.takeIf { sessions.session.value != null } ?: return
        val page = nixieKept(_state.value.content ?: return)
        viewModelScope.launch(nixieSaver) { nixieSaved.write(key, page) }
    }

    // Nixie (TV 1.5.4): the rows drawn are kept under [savedKey] from now
    private fun nixieDraw(p: HomeProgress, savedKey: String) {
        nixieDraw(p)
        if (!p.failed) nixieRowsKey = savedKey
    }

    /** Nixie (TV 1.5.4): the saved page's key of the rows on screen: theirs, whoever is signed in by now. */
    private var nixieRowsKey: String? = null

    /**
     * Nixie (tv-1.0-fixes): nobody is signed in. The owner's TV log: after the signed-in profile's server was removed,
     * Home asked for Continue watching, Up next and the top bar's libraries with no profile, three warnings "No profile
     * is signed in". A load under way ends, none starts, and the screen gives way ([nixieLeave]).
     */
    private fun nixieSignedOut() {
        nixieLeft() // Nixie (TV 1.5.0)
        nixieRun?.cancel()
        nixieRun = null
        _state.update { it.copy(loading = false, failed = false, nixieSignedOut = true) }
    }

    /**
     * Nixie (tv-1.0-fixes): Home shown with nobody signed in gives way to "Who's watching?" of the server it was for, or
     * to the server list when that server is no longer on the TV; the back stack goes with it.
     */
    fun nixieLeave() {
        viewModelScope.launch {
            val serverId = nixieServerId
            val route = if (serverId != null && nixieAccounts.current().servers.any { it.id == serverId }) {
                ProfilesRoute(serverId)
            } else {
                ServerListRoute
            }
            _events.send(UiEvent.Navigate(route, clearBackStack = true))
        }
    }

    /** Home's rows as far as they came: drawn once [HomeProgress.drawable], else the spinner stays. */
    private fun nixieDraw(p: HomeProgress) {
        val content = nixieShown(p.content) // Nixie (TV 1.2, B8): less what was hidden too
        _state.update { state ->
            // A row the server answered is known, as is one the saved page showed. Nixie (TV 1.5.4): not one that failed.
            val continueIn = state.nixieContinueWatchingIn || p.continueWatchingAnswered
            val upNextIn = state.nixieUpNextIn || p.upNextAnswered
            val known = state.copy(
                nixieContinueWatchingIn = continueIn,
                nixieUpNextIn = upNextIn,
                nixieUnread = setOfNotNull(
                    NixieRow.ContinueWatching.takeIf { p.continueWatchingIn && !continueIn },
                    NixieRow.UpNext.takeIf { p.upNextIn && !upNextIn },
                ),
            )
            when {
                // Something is on screen already (saved, or an earlier load): each answer replaces its row.
                state.content != null -> if (p.failed) {
                    state.copy(nixieUnread = known.nixieUnread)
                } else {
                    known.copy(content = content, loading = false)
                }

                p.failed -> state.copy(loading = false, failed = true)

                p.drawable -> known.copy(content = content, loading = false, failed = false)

                else -> state
            }
        }
    }

    /** Home as it last showed for this profile, at once; the rows' answers replace it. */
    private suspend fun nixieShowSaved(key: String) {
        val page = withContext(Dispatchers.IO) { nixieSaved.read(key) } ?: return
        if (_state.value.content != null) return
        repository.seed(HomeViews(page.content.libraries, liveTv = page.liveTv))
        // Asked before any removal of this session: those stay out.
        nixieAnswer = page.content.continueWatching to 0L
        nixieUpNextAnswer = page.content.upNext // Nixie (TV 1.2, B8): and any hide's
        nixieContinueHidesAsked = 0L
        nixieUpNextHidesAsked = 0L
        _state.update {
            it.copy(
                loading = false,
                content = nixieShown(page.content),
                // Both rows are on the saved page, empty or not. Nixie (TV 1.5.4): unless one was never read.
                nixieContinueWatchingIn = page.continueWatchingKnown,
                nixieUpNextIn = page.upNextKnown,
            )
        }
        nixieRowsKey = key // Nixie (TV 1.5.4)
        nixieStartLine.step("Home: drawn from what was saved", nixieTimes.sinceBegan())
    }

    /** The saved page's key: the profile, under its age limits (a page saved under others is not used). */
    private suspend fun nixieSavedKey(serverId: String, userId: String): String {
        val user = nixieAccounts.current().users.firstOrNull { it.serverId == serverId && it.userId == userId }
        return user?.let(SavedHome::key) ?: SavedHome.key(serverId, userId, "unknown")
    }

    // ---- Nixie: Remove from Continue watching, with an Undo (ContinueWatchingRemovals) ----

    private fun nixieFollowRemovals() {
        // tv-home-start: the socket starts once Home is drawn (NixieHomeTimes); its changes are followed from now.
        viewModelScope.launch { nixieLive.live.changes.collect { nixieApply(it) } }
        viewModelScope.launch {
            nixieRemovals.changes.collect {
                _state.update { state -> state.copy(content = state.content?.let(::nixieShown)) }
                if (it > 0) nixieKeepShown() // Nixie (TV 1.5.4)
            }
        }
        nixieFollowHides() // Nixie (TV 1.2, B8)
        viewModelScope.launch { nixieRemovals.undone.collect { refresh() } }
        // Nixie (tv-watchnext): the home screen row comes back only for an Undo the server took, unless removed again.
        viewModelScope.launch {
            nixieRemovals.putBack.collect { if (it !in nixieRemovals.pending.value) nixieWatchNext.restored(it) }
        }
        viewModelScope.launch {
            nixieRemovals.notices.collect { notice ->
                val text = when (notice) {
                    RemovalNotice.NotRemoved -> R.string.nixie_cw_not_removed
                    RemovalNotice.ChangedSince -> R.string.nixie_cw_changed_since
                    RemovalNotice.NotPutBack -> R.string.nixie_cw_not_put_back
                    RemovalNotice.Gone -> R.string.nixie_cw_gone // TV 1.5.4
                }
                _events.send(UiEvent.Toast(text))
            }
        }
    }

    /** A change the server reported: the cards follow in place; what cannot, comes with a quiet reload. */
    private fun nixieApply(change: UserDataChange) {
        if (nixieRemovals.isLateEcho(change)) return // TV 1.4.2: the removal an Undo has undone since
        nixieRemovals.onUserData(change)
        val (answer, asked) = nixieAnswer
        // Nixie (TV 1.2, B8): Up next as answered too, so a show hidden and put back keeps its cards.
        val answered = HomeContent(
            libraries = emptyList(),
            continueWatching = answer,
            upNext = nixieUpNextAnswer,
            latest = emptyList(),
        )
        val raw = answered.withUserData(change).content
        nixieAnswer = raw.continueWatching to asked
        nixieUpNextAnswer = raw.upNext
        var reload = false
        _state.update { state ->
            val content = state.content ?: return@update state
            val patch = content.withUserData(change)
            reload = patch.reload
            state.copy(content = nixieShown(patch.content))
        }
        if (reload) nixieReloadSoon()
    }

    private var nixieReload: Job? = null
    private var nixieReloadedAt = 0L

    /** One quiet reload for a burst of changes, at most one every [NIXIE_RELOAD_GAP_MS]. */
    private fun nixieReloadSoon() {
        if (nixieReload?.isActive == true) return
        nixieReload = viewModelScope.launch {
            val since = System.currentTimeMillis() - nixieReloadedAt
            delay(maxOf(NIXIE_RELOAD_DELAY_MS, NIXIE_RELOAD_GAP_MS - since))
            nixieReloadedAt = System.currentTimeMillis()
            refresh()
        }
    }

    /** Holding OK on a Continue watching card opens its Remove sheet; null closes it. */
    fun nixieAskRemove(item: MediaItem?) {
        if (item != null) nixieMenuRow.value = NixieRow.ContinueWatching
        nixieRemoveAsk.value = item
    }

    /** Nixie (TV 1.1.1, F1): holding OK (or the menu key) on an Up next card opens its menu: Details, no Remove. */
    fun nixieAskUpNextMenu(item: MediaItem) {
        nixieMenuRow.value = NixieRow.UpNext
        nixieRemoveAsk.value = item
    }

    /** Nixie (TV 1.1.1, F1): the menu's Details: the card's page, as OK opened it before 1.1.1. */
    fun nixieMenuDetails() {
        val item = nixieRemoveAsk.value ?: return
        nixieRemoveAsk.value = null
        openDetails(item)
    }

    /** Nixie (episode trail): the menu's "Go to season" or "Go to show": the show's page as that entry opens it. */
    fun nixieMenuGo(route: DetailRoute) {
        nixieRemoveAsk.value = null
        navigate(route)
    }

    /**
     * Whether the open menu offers Remove: a Continue watching card under way. TV 1.2.1 (desktop 1.12.3): not a next
     * episode in Silo's combined row, which has no resume point to clear, even one marked watched (a show watched
     * again).
     */
    fun nixieRemovable(item: MediaItem): Boolean =
        nixieMenuRow.value == NixieRow.ContinueWatching && ContinueWatchingRules.isUnderWay(item)

    fun nixieConfirmRemove() {
        val item = nixieRemoveAsk.value ?: return
        nixieRemoveAsk.value = null
        if (!nixieRemovable(item)) return
        val index = _state.value.content?.continueWatching?.indexOfFirst { it.id == item.id } ?: return
        if (index >= 0) {
            nixieRemovals.remove(item, index)
            nixieWatchNext.removed(item.id) // Nixie (tv-watchnext): its home screen row goes too
        }
    }

    // ---- Nixie (TV 1.2, B8): Hide show from Continue watching and Up next, on Silo (ShowHides) ----

    /**
     * Home's two rows as shown: the answers (Continue watching's and Up next's) less what was removed or hidden, each
     * Undo card in its place. Hides go last, so a hidden show's removed card leaves with the rest of the show.
     */
    private fun nixieShown(content: HomeContent): HomeContent {
        val (answer, asked) = nixieAnswer
        return content.copy(
            continueWatching = nixieHides.visible(
                HideRow.ContinueWatching,
                nixieRemovals.visible(answer, asked),
                nixieContinueHidesAsked,
            ),
            upNext = nixieHides.visible(HideRow.UpNext, nixieUpNextAnswer, nixieUpNextHidesAsked),
        )
    }

    private fun nixieFollowHides() {
        viewModelScope.launch {
            nixieHides.changes.collect {
                _state.update { state -> state.copy(content = state.content?.let(::nixieShown)) }
                if (it > 0) nixieKeepShown() // Nixie (TV 1.5.4)
            }
        }
        // An Undo Silo took: the rows are asked again (the show's cards where Silo puts them now).
        viewModelScope.launch { nixieHides.undone.collect { refresh() } }
        viewModelScope.launch {
            nixieHides.notices.collect { notice ->
                _events.send(UiEvent.Toast(nixieHideWords(notice), listOf(notice.show)))
            }
        }
    }

    /** The card menu's Hide show (HomeScreen: `hideable`, `onHide`). */
    val nixieHideMenu = NixieHideMenu()

    inner class NixieHideMenu {
        /**
         * Whether the card's menu offers Hide show: an episode's card (in Continue watching or Up next), on a Silo
         * profile. A Jellyfin server has no such hide: no entry, nothing sent.
         */
        fun offered(item: MediaItem): Boolean =
            sessions.session.value?.silo != null && item.kind == ItemKind.Episode && item.seriesId != null

        /** The menu's Hide show: every card of the show leaves both rows, the card's place shows its Undo card. */
        fun confirm() {
            val item = nixieRemoveAsk.value ?: return
            nixieRemoveAsk.value = null
            val content = _state.value.content ?: return
            if (!offered(item)) return
            val row = if (nixieMenuRow.value == NixieRow.UpNext) HideRow.UpNext else HideRow.ContinueWatching
            val inRow = if (row == HideRow.UpNext) content.upNext else content.continueWatching
            if (inRow.none { it.id == item.id }) return // gone from its row while the menu was open
            nixieHides.hide(item, row, content.continueWatching, content.upNext)
            // Nixie (tv-watchnext): the show's rows on the home screen go too, until Silo has it back.
            (content.continueWatching + content.upNext).filter { it.seriesId == item.seriesId }.forEach {
                nixieWatchNext.removed(it.id)
            }
        }
    }

    /** Nixie (tv-watchnext): plays a title picked in the home screen's Continue watching, through the PIN gate; false when it cannot be found. */
    private suspend fun nixiePlayLaunch(itemId: String): Boolean {
        val id = runCatching { UUID.fromString(itemId) }.getOrNull() ?: return false
        val item = runSuspendCatching { details.details(id).item }
            .onFailure { Log.w(TAG, "Opening a home screen title failed", it) }
            .getOrNull() ?: return false
        play(item)
        return true
    }

    private companion object {
        const val TAG = "Home"

        /**
         * Nixie (TV 1.2, B8): the hides' requests, for as long as the app runs: a profile switch or Quit clears Home's
         * view model, and an Undo it showed as done is still sent (on the main thread, as Home's own work).
         */
        val nixieHideCalls = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        /** Nixie (TV 1.2, B8): a hide's toast, its show's name its one argument. */
        fun nixieHideWords(notice: HideNotice): Int = when (notice) {
            is HideNotice.Hidden -> R.string.nixie_hide_hidden

            is HideNotice.NotHidden -> when (notice.why) {
                HideFailure.Refused -> R.string.nixie_hide_not_hidden_refused
                HideFailure.Busy -> R.string.nixie_hide_not_hidden_busy
                HideFailure.Unreachable -> R.string.nixie_hide_not_hidden_unreachable
                HideFailure.Problem -> R.string.nixie_hide_not_hidden_problem
                HideFailure.NotSent -> R.string.nixie_hide_not_hidden_not_sent
                HideFailure.Gone -> R.string.nixie_hide_not_hidden_gone // TV 1.5.4
            }

            is HideNotice.NotShownAgain -> nixieNotBackWords(notice.why)
        }

        private fun nixieNotBackWords(why: HideFailure): Int = when (why) {
            HideFailure.Refused, HideFailure.Gone -> R.string.nixie_hide_not_back_refused
            HideFailure.Busy -> R.string.nixie_hide_not_back_busy
            HideFailure.Unreachable -> R.string.nixie_hide_not_back_unreachable
            HideFailure.Problem -> R.string.nixie_hide_not_back_problem
            HideFailure.NotSent -> R.string.nixie_hide_not_back_not_sent
        }
        const val NIXIE_RELOAD_DELAY_MS = 2_000L // Nixie
        const val NIXIE_RELOAD_GAP_MS = 10_000L // Nixie
    }
}

/**
 * Nixie (TV 1.2, B8): within one load, whether a row's own answer has just landed (true once, at the first progress
 * that has it). Later progress keeps that answer, but a server change may have moved Home's copy of it since.
 */
private class NixieRowsLanded {
    private var continueWatching = false
    private var upNext = false
    private var rest = false

    fun continueWatching(p: HomeProgress): Boolean = (p.continueWatchingAnswered && !continueWatching).also {
        if (it) continueWatching = true
    }

    fun upNext(p: HomeProgress): Boolean = (p.upNextAnswered && !upNext).also { if (it) upNext = true }

    /** Nixie (TV 1.5): all but the For you rows is in, of a load that did not fail. */
    fun rest(p: HomeProgress): Boolean = (p.nixieRestIn && !p.failed && !rest).also { if (it) rest = true }
}
