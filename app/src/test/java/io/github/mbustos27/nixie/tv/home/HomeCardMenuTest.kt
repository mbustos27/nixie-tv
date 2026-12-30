// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import android.app.Application
import io.github.glacier_jellyfin.androidtv.channels.HomeLaunches
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.Session
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.home.HomeViewModel
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.glacier_jellyfin.androidtv.navigation.PlayerRoute
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.data.HomeViews
import io.github.mbustos27.nixie.tv.data.LiveUpdates
import io.github.mbustos27.nixie.tv.data.SavedHome
import io.github.mbustos27.nixie.tv.detail.EpisodeTrail
import io.github.mbustos27.nixie.tv.endsWithTest
import io.github.mbustos27.nixie.tv.resetMainAfterWork
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.1.1 (F1, "Nixie browsing with fewer clicks"): OK on a Continue watching or Up next card plays it, episodes too;
 * the card's page moved into the card's menu (holding OK). Continue watching's menu also removes; Up next's does not.
 * Glacier's real HomeViewModel with the server faked.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeCardMenuTest {

    private val scheduler = TestCoroutineScheduler()
    private val server = StoredServer("s1", "Den", "https://jf.example.org", "10.11.0", 0)
    private val user = StoredUser("s1", "u1", "Ana", null, "token", lastUsedAt = 0)
    private val session = MutableStateFlow<Session?>(Session(server, user, mockk(relaxed = true), "install"))
    private val events = mutableListOf<UiEvent>()
    private var collecting: Job? = null

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))

    @After
    fun tearDown() {
        collecting?.cancel()
        resetMainAfterWork(scheduler)
        unmockkAll()
    }

    private fun model(): HomeViewModel {
        val repository = mockk<HomeRepository>(relaxed = true) {
            coEvery { resume() } returns emptyList()
            coEvery { nextUp() } returns emptyList()
            coEvery { items(any()) } returns emptyList()
            coEvery { views() } returns HomeViews(emptyList())
            every { liveTv } returns MutableStateFlow(false)
        }
        val sessions = mockk<SessionManager>(relaxed = true) { every { session } returns this@HomeCardMenuTest.session }
        val settings = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns MutableStateFlow(ProfileSettings())
            coEvery { current() } returns ProfileSettings()
        }
        val playback = mockk<PlaybackRepository>(relaxed = true) { every { stopped } returns MutableSharedFlow() }
        val details = mockk<DetailRepository>(relaxed = true) { every { playedChanged } returns MutableSharedFlow() }
        val live = mockk<LiveUpdates>(relaxed = true) { every { live.changes } returns MutableSharedFlow() }
        val saved = mockk<SavedHome>(relaxed = true) { every { read(any()) } returns null }
        val accounts = mockk<AccountRepository>(relaxed = true) {
            coEvery { current() } returns AccountState(servers = listOf(server), users = listOf(user))
        }
        return HomeViewModel(
            repository = repository,
            sessions = sessions,
            settings = settings,
            parental = mockk(relaxed = true),
            ageFilter = mockk(relaxed = true),
            playback = playback,
            details = details,
            launches = HomeLaunches(),
            continueWatchingServer = mockk(relaxed = true),
            nixieLive = live,
            nixieWatchNext = mockk(relaxed = true),
            nixieSaved = saved,
            nixieStartLine = mockk(relaxed = true),
            nixieAccounts = accounts,
        ).endsWithTest().also { model ->
            collecting = CoroutineScope(Dispatchers.Main).launch { model.events.collect { events += it } }
        }
    }

    /** Runs what is queued, also what comes back from Dispatchers.IO, until [done] or the time is up. */
    private fun settle(ms: Long = 1_000, done: () -> Boolean = { false }) {
        val until = System.currentTimeMillis() + ms
        do {
            scheduler.advanceUntilIdle()
            if (done()) return
            Thread.sleep(10)
        } while (System.currentTimeMillis() < until)
    }

    private fun item(kind: ItemKind, id: UUID) = MediaItem(
        id = id,
        kind = kind,
        title = "Harbour Lights",
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = null,
        genres = emptyList(),
        overview = null,
        parentTitle = null,
        seasonNumber = 1,
        episodeNumber = 2,
        progress = 0.4f,
        remainingMinutes = 30,
        unwatchedCount = null,
        isFavorite = false,
        played = false,
        childCount = null,
        quality = null,
        posterUrl = null,
        thumbUrl = null,
        backdropUrl = null,
    )

    private val episode = item(ItemKind.Episode, UUID(7, 1))

    private fun navigations() = events.filterIsInstance<UiEvent.Navigate>().map { it.route }

    @Test
    fun `OK on an episode's card plays it, where it was left, without its page first`() {
        val model = model()
        settle(300)
        model.openContinueWatching(episode)
        settle { navigations().isNotEmpty() }
        assertEquals(listOf<Any>(PlayerRoute(episode.id.toString())), navigations())
    }

    @Test
    fun `OK on a movie's card plays it as before`() {
        val model = model()
        settle(300)
        val movie = item(ItemKind.Movie, UUID(7, 2))
        model.openContinueWatching(movie)
        settle { navigations().isNotEmpty() }
        assertEquals(listOf<Any>(PlayerRoute(movie.id.toString())), navigations())
    }

    @Test
    fun `the card menu's Details opens the episode's page and closes the menu`() {
        val model = model()
        settle(300)
        model.nixieAskRemove(episode)
        model.nixieMenuDetails()
        settle { navigations().isNotEmpty() }
        assertEquals(listOf<Any>(DetailRoute(episode.id.toString())), navigations())
        assertNull("the menu closed", model.nixieRemoveAsk.value)
    }

    @Test
    fun `Up next's menu is its own (no Remove), and Continue watching's after it is Continue watching's again`() {
        val model = model()
        settle(300)
        model.nixieAskUpNextMenu(episode)
        assertEquals(NixieRow.UpNext, model.nixieMenuRow.value)
        assertEquals(episode, model.nixieRemoveAsk.value)
        model.nixieMenuDetails()
        settle { navigations().isNotEmpty() }
        assertEquals(listOf<Any>(DetailRoute(episode.id.toString())), navigations())

        model.nixieAskRemove(episode)
        assertEquals(NixieRow.ContinueWatching, model.nixieMenuRow.value)
    }

    @Test
    fun `the card menu's Go to season and Go to show open the show's page that way and close the menu`() {
        // The episode trail: an episode's card says its show and its season's number; the menu's entries are its trail.
        val card = episode.copy(seriesId = UUID(7, 0), parentTitle = "Harbor Lights")
        val trail = EpisodeTrail.of(card)
        val model = model()
        settle(300)

        model.nixieAskUpNextMenu(card)
        model.nixieMenuGo(trail.season!!.route)
        settle { navigations().isNotEmpty() }
        assertNull("the menu closed", model.nixieRemoveAsk.value)

        model.nixieAskRemove(card)
        model.nixieMenuGo(trail.show!!.route)
        settle { navigations().size == 2 }
        assertNull("the menu closed", model.nixieRemoveAsk.value)

        val show = UUID(7, 0).toString()
        assertEquals(
            listOf<Any>(
                DetailRoute(show, themeArea = show, nixieSeason = 1, nixieEpisodeId = card.id.toString()),
                DetailRoute(show, themeArea = show, nixieSeason = 1),
            ),
            navigations(),
        )
    }

    @Test
    fun `Details with no menu open does nothing`() {
        val model = model()
        settle(300)
        model.nixieMenuDetails()
        settle(200)
        assertEquals(emptyList<Any>(), navigations())
    }
}
