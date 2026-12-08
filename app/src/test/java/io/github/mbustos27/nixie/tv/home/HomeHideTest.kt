// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import android.app.Application
import io.github.glacier_jellyfin.androidtv.R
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
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.channels.NixieWatchNext
import io.github.mbustos27.nixie.tv.data.HomeViews
import io.github.mbustos27.nixie.tv.data.LiveUpdates
import io.github.mbustos27.nixie.tv.data.SavedHome
import io.github.mbustos27.nixie.tv.silo.SiloError
import io.github.mbustos27.nixie.tv.silo.SiloFailure
import io.github.mbustos27.nixie.tv.silo.SiloIdKind
import io.github.mbustos27.nixie.tv.silo.SiloSession
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import io.mockk.verify
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonNull
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.2 (B8): the card menu's Hide show, through Glacier's real HomeViewModel with the server faked: offered on a Silo
 * profile's episode cards only; every card of the show leaves both rows, the card's own place shows its Undo card, the
 * words say what it does; a hide Silo refuses puts the cards back and says why; Undo puts them back and asks again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeHideTest {

    private val scheduler = TestCoroutineScheduler()
    private val server = StoredServer("s1", "Den", "https://silo.example.org", "silo", 0)
    private val user = StoredUser("s1", "u1", "Ana", null, "token", lastUsedAt = 0)
    private val requests = mutableListOf<String>()
    private var refuse: SiloError? = null
    private val silo = mockk<SiloSession>(relaxed = true) {
        val native = { id: UUID -> "episode-${id.leastSignificantBits}" }
        every { ids.toNative(any<UUID>(), any<SiloIdKind>()) } answers { native(firstArg()) }
        coEvery { send(any(), any(), any(), any()) } answers {
            requests += "${firstArg<String>()} ${secondArg<String>()}"
            refuse?.let { throw it }
            JsonNull
        }
    }
    private val session = MutableStateFlow<Session?>(
        Session(server, user, mockk(relaxed = true), "install", silo = silo),
    )
    private val watchNext = mockk<NixieWatchNext>(relaxed = true)
    private val events = mutableListOf<UiEvent>()
    private val resumeAsked = AtomicInteger()
    private var collecting: Job? = null

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))

    @After
    fun tearDown() {
        collecting?.cancel()
        Dispatchers.resetMain()
        unmockkAll()
    }

    private fun card(
        n: Long,
        show: String?,
        kind: ItemKind = ItemKind.Episode,
    ) = MediaItem(
        id = UUID(1, n),
        kind = kind,
        title = "title $n",
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = null,
        genres = emptyList(),
        overview = null,
        parentTitle = show,
        seriesId = show?.let { UUID.nameUUIDFromBytes(it.toByteArray()) },
        seasonNumber = 1,
        episodeNumber = n.toInt(),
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

    // Continue watching: a film and the Wire's 1x2; Up next: the Wire's 1x3 and Dark's 1x1 (with rewatching, say)
    private val film = card(1, null, ItemKind.Movie)
    private val wire2 = card(2, "The Wire")
    private val wire3 = card(3, "The Wire")
    private val dark1 = card(4, "Dark")
    private val cards = listOf(film, wire2, wire3, dark1).associateBy { it.id }

    /** The server's lists: plain titles to the rows' rules; [HomeRepository.items] makes them the cards above. */
    private fun dto(item: MediaItem) = BaseItemDto(id = item.id, type = BaseItemKind.MOVIE)

    private fun model(): HomeViewModel {
        val repository = mockk<HomeRepository>(relaxed = true) {
            coEvery { resume() } answers {
                resumeAsked.incrementAndGet()
                listOf(dto(film), dto(wire2))
            }
            coEvery { nextUp() } returns listOf(dto(wire3), dto(dark1))
            coEvery { items(any()) } answers { firstArg<List<BaseItemDto>>().mapNotNull { cards[it.id] } }
            coEvery { views() } returns HomeViews(emptyList())
            every { liveTv } returns MutableStateFlow(false)
        }
        val sessions = mockk<SessionManager>(relaxed = true) { every { session } returns this@HomeHideTest.session }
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
            nixieWatchNext = watchNext,
            nixieSaved = saved,
            nixieStartLine = mockk(relaxed = true),
            nixieAccounts = accounts,
        ).also { model ->
            collecting = CoroutineScope(Dispatchers.Main).launch { model.events.collect { events += it } }
        }
    }

    /** Loads Home: runs everything queued, also what comes back from Dispatchers.IO. */
    private fun HomeViewModel.loaded(): HomeViewModel = also {
        val until = System.currentTimeMillis() + 1_000
        do {
            scheduler.advanceUntilIdle()
            if (state.value.content?.upNext?.isNotEmpty() == true) return@also
            Thread.sleep(10)
        } while (System.currentTimeMillis() < until)
    }

    /** Runs what is due now, never the Undo card's time (advancing the clock would end it). */
    private fun step() = repeat(20) {
        scheduler.runCurrent()
        Thread.sleep(5)
    }

    private fun HomeViewModel.rows() = state.value.content!!.let { it.continueWatching to it.upNext }

    private fun toasts() = events.filterIsInstance<UiEvent.Toast>()

    private fun HomeViewModel.hideFromMenu(item: MediaItem, upNext: Boolean = false) {
        if (upNext) nixieAskUpNextMenu(item) else nixieAskRemove(item)
        nixieHideMenu.confirm()
        step()
    }

    @Test
    fun `Hide show is offered on a Silo profile's episode cards, not a film's, and never on Jellyfin`() {
        val model = model().loaded()
        assertTrue(model.nixieHideMenu.offered(wire2))
        assertTrue(model.nixieHideMenu.offered(wire3))
        assertFalse(model.nixieHideMenu.offered(film))
        assertFalse("an episode with no show", model.nixieHideMenu.offered(wire2.copy(seriesId = null)))
        session.value = Session(server, user, mockk(relaxed = true), "install")
        assertFalse("a Jellyfin profile", model.nixieHideMenu.offered(wire2))
        model.hideFromMenu(wire2)
        assertEquals(listOf(film, wire2) to listOf(wire3, dark1), model.rows())
        assertEquals(emptyList<String>(), requests)
    }

    @Test
    fun `a hide takes the show out of both rows, its card stands as the Undo card, and the words say what it does`() {
        val model = model().loaded()
        model.hideFromMenu(wire2)
        assertEquals(listOf(film, wire2) to listOf(dark1), model.rows())
        assertEquals(setOf(wire2.id), model.nixieHides.pending.value.values.map { it.card.id }.toSet())
        assertEquals(listOf("PUT /api/v2/home/dismissals/continue_watching/episode-2"), requests)
        assertEquals(listOf(UiEvent.Toast(R.string.nixie_hide_hidden, listOf("The Wire"))), toasts())
        verify { watchNext.removed(wire2.id) }
        verify { watchNext.removed(wire3.id) }
        assertEquals("the menu closed", null, model.nixieRemoveAsk.value)
    }

    @Test
    fun `a hide from Up next is asked of Up next`() {
        val model = model().loaded()
        model.hideFromMenu(wire3, upNext = true)
        assertEquals(listOf(film) to listOf(wire3, dark1), model.rows())
        assertEquals(listOf("PUT /api/v2/home/dismissals/next_up/episode-3"), requests)
    }

    @Test
    fun `a hide Silo refuses puts the show's cards back and says why`() {
        refuse = SiloError(SiloFailure.Refused, 403)
        val model = model().loaded()
        model.hideFromMenu(wire2)
        assertEquals(listOf(film, wire2) to listOf(wire3, dark1), model.rows())
        assertTrue(model.nixieHides.pending.value.isEmpty())
        assertEquals(
            listOf(
                UiEvent.Toast(R.string.nixie_hide_hidden, listOf("The Wire")),
                UiEvent.Toast(R.string.nixie_hide_not_hidden_refused, listOf("The Wire")),
            ),
            toasts(),
        )
        verify { watchNext.restored(wire3.id) }
    }

    @Test
    fun `Undo puts the cards back, sends the DELETE and asks for the rows again`() {
        val model = model().loaded()
        model.hideFromMenu(wire2)
        val asked = resumeAsked.get()
        model.nixieHides.undo(wire2.seriesId!!)
        step()
        assertEquals("DELETE /api/v2/home/dismissals/continue_watching/episode-2", requests.last())
        assertTrue("asked again", resumeAsked.get() > asked)
        assertEquals(listOf(film, wire2) to listOf(wire3, dark1), model.rows())
        verify { watchNext.restored(wire2.id) }
    }
}
