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
import io.github.mbustos27.nixie.tv.data.ContinueWatchingServer
import io.github.mbustos27.nixie.tv.data.HomeViews
import io.github.mbustos27.nixie.tv.data.LiveUpdates
import io.github.mbustos27.nixie.tv.data.ResumeSnapshot
import io.github.mbustos27.nixie.tv.data.SavedHome
import io.github.mbustos27.nixie.tv.data.SavedHomePage
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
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
 * TV 1.5.4 (parity with desktop 1.23.11): what Home keeps for its next start. A row that couldn't be read is never shown
 * or kept as an empty one, and a card removed from Continue watching is not on the page the next start draws. The real
 * HomeViewModel over a saved page in memory.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeKeptRowsTest {
    private val scheduler = TestCoroutineScheduler()
    private val server = StoredServer("s1", "Den", "https://jf.example.org", "10.11.0", 0)
    private val user = StoredUser("s1", "u1", "Ana", null, "token", lastUsedAt = 0)
    private val other = StoredUser("s1", "u2", "Ben", null, "token-2", lastUsedAt = 0)
    private val session = MutableStateFlow<Session?>(Session(server, user, mockk(relaxed = true), "install"))
    private val writes = CopyOnWriteArrayList<String>()
    private val films = (1..3).map(::film)
    private val positions = films.associate { it.id to 6_000L }.toMutableMap()
    private val played = MutableSharedFlow<UUID>(extraBufferCapacity = 8)

    private var nextUp: () -> List<BaseItemDto> = { emptyList() }
    private var resume: () -> List<BaseItemDto> = { films.filter { positions.getValue(it.id) > 0 }.map(::dto) }
    private var kept: SavedHomePage? = null

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
    }

    @Test
    fun `a failed Up next says it couldn't be read, and is not kept as an empty row`() {
        nextUp = { throw IOException("away") }
        val model = home()
        assertEquals(setOf(NixieRow.UpNext), model.state.value.nixieUnread)
        assertFalse("not told as empty", model.state.value.nixieUpNextIn)
        assertTrue(model.state.value.nixieContinueWatchingIn)
        assertFalse(kept!!.upNextKnown)

        // The next start draws the page kept: still not an empty row, until the server answers.
        val again = model()
        settle { again.state.value.nixieSettled }
        assertFalse(again.state.value.nixieUpNextIn)
        nextUp = { listOf(dto(films[2])) }
        positions[films[2].id] = 0
        played.tryEmit(films[2].id)
        settle { again.state.value.content?.upNext?.isNotEmpty() == true }
        assertEquals(emptySet<NixieRow>(), again.state.value.nixieUnread)
        assertTrue(again.state.value.nixieUpNextIn)
    }

    @Test
    fun `TV 1_5_5 - back on Home, a row that couldn't be read is read again and its message goes`() {
        nextUp = { throw IOException("away") }
        val model = home()
        settle { !model.state.value.loading && model.state.value.nixieUnread.isNotEmpty() }
        var asked = 0
        nextUp = {
            asked++
            listOf(dto(films[2]))
        }
        positions[films[2].id] = 0
        model.settleRun()
        model.nixieReturned()
        settle { model.state.value.content?.upNext?.isNotEmpty() == true }
        assertEquals(emptySet<NixieRow>(), model.state.value.nixieUnread)
        model.settleRun()
        model.nixieReturned()
        model.settleRun()
        assertEquals("nothing failed: nothing is asked again", 1, asked)
    }

    @Test
    fun `TV 1_5_5 - back on a Home that couldn't load at all, it loads`() {
        val answers = resume
        nextUp = { throw IOException("away") }
        resume = { throw IOException("away") }
        val model = model()
        settle { model.state.value.failed }
        model.settleRun()
        resume = answers
        nextUp = { emptyList() }
        model.nixieReturned()
        settle { model.state.value.nixieSettled }
        assertFalse(model.state.value.failed)
        assertEquals(listOf("Film 1", "Film 2", "Film 3"), model.row())
    }

    /** A moment for the load to run to its end (its last parts change nothing on the page). */
    private fun HomeViewModel.settleRun() {
        val until = System.currentTimeMillis() + 300
        settle { System.currentTimeMillis() > until && !state.value.loading }
    }

    @Test
    fun `a failed Continue watching keeps the titles it had, on screen and for the next start`() {
        val model = home()
        resume = { throw IOException("away") }
        val before = kept
        played.tryEmit(films[0].id)
        settle { kept !== before && model.state.value.nixieSettled }
        assertEquals(listOf("Film 1", "Film 2", "Film 3"), model.row())
        assertEquals(listOf("Film 1", "Film 2", "Film 3"), kept!!.content.continueWatching.map { it.title })
        assertEquals(emptySet<NixieRow>(), model.state.value.nixieUnread)
    }

    @Test
    fun `a card removed is not on the page the next start draws, and is again after its Undo`() {
        val model = home()
        model.nixieAskRemove(films[0])
        model.nixieConfirmRemove()
        settle { kept!!.content.continueWatching.size == 2 }
        assertEquals(listOf("Film 2", "Film 3"), kept!!.content.continueWatching.map { it.title })
        model.nixieRemovals.undo(films[0].id)
        settle { kept!!.content.continueWatching.size == 3 }
        assertEquals(listOf("Film 1", "Film 2", "Film 3"), kept!!.content.continueWatching.map { it.title })
    }

    @Test
    fun `a removal settled after another profile signed in is kept for the profile whose row it is`() {
        val model = home()
        writes.clear()
        model.nixieAskRemove(films[0])
        model.nixieConfirmRemove()
        session.value = Session(server, other, mockk(relaxed = true), "install")
        settle { writes.isNotEmpty() }
        assertEquals(setOf(SavedHome.key(user)), writes.toSet())
    }

    @Test
    fun `marked watched on a title's page, the next episode comes in and the title goes`() {
        val model = home()
        positions[films[0].id] = 0
        nextUp = { listOf(dto(films[0])) }
        played.tryEmit(films[0].id)
        settle { model.state.value.content?.upNext?.isNotEmpty() == true }
        assertEquals(listOf("Film 2", "Film 3"), model.row())
        assertEquals(listOf("Film 1"), model.state.value.content?.upNext?.map { it.title })
    }

    private fun HomeViewModel.row() = state.value.content?.continueWatching?.map { it.title }

    /** Home, loaded and kept. */
    private fun home() = model().also { model -> settle { model.state.value.nixieSettled && kept != null } }

    private fun model(): HomeViewModel {
        val repository = mockk<HomeRepository>(relaxed = true) {
            coEvery { resume() } answers { this@HomeKeptRowsTest.resume() }
            coEvery { nextUp() } answers { this@HomeKeptRowsTest.nextUp() }
            coEvery { items(any()) } answers {
                firstArg<List<BaseItemDto>>().map { dto -> films.first { it.id == dto.id } }
            }
            coEvery { views() } returns HomeViews(emptyList())
            every { liveTv } returns MutableStateFlow(false)
        }
        val profile = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns MutableStateFlow(ProfileSettings())
            coEvery { current() } returns ProfileSettings()
        }
        return HomeViewModel(
            repository = repository,
            sessions = mockk<SessionManager>(relaxed = true).also { every { it.session } returns session },
            settings = profile,
            parental = mockk(relaxed = true),
            ageFilter = mockk(relaxed = true),
            playback = mockk<PlaybackRepository>(relaxed = true) { every { stopped } returns MutableSharedFlow() },
            details = mockk<DetailRepository>(relaxed = true) { every { playedChanged } returns played },
            launches = HomeLaunches(),
            continueWatchingServer = mockk<ContinueWatchingServer> {
                coEvery { snapshot(any()) } answers { ResumeSnapshot(positions.getValue(firstArg()), false, 0, null) }
                coEvery { setPosition(any(), any()) } answers { positions[firstArg()] = secondArg() }
            },
            nixieLive = mockk<LiveUpdates>(relaxed = true) { every { live.changes } returns MutableSharedFlow() },
            nixieWatchNext = mockk(relaxed = true),
            nixieSaved = mockk<SavedHome>(relaxed = true) {
                every { read(any()) } answers { kept }
                every { write(any(), any()) } answers {
                    writes += firstArg<String>()
                    kept = secondArg()
                }
            },
            nixieStartLine = mockk(relaxed = true),
            nixieAccounts = mockk<AccountRepository>(relaxed = true) {
                coEvery { current() } returns AccountState(servers = listOf(server), users = listOf(user, other))
            },
        )
    }

    /** Runs what is due now, also what comes back from Dispatchers.IO. */
    private fun settle(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        do {
            scheduler.runCurrent()
            if (done()) return
            Thread.sleep(5)
        } while (System.currentTimeMillis() < until)
        assertTrue("not reached", done())
    }

    private fun dto(film: MediaItem) = BaseItemDto(
        id = film.id,
        type = BaseItemKind.MOVIE,
        name = film.title,
        userData = UserItemDataDto(
            playbackPositionTicks = positions.getValue(film.id),
            playCount = 0,
            isFavorite = false,
            played = false,
            key = film.title,
            itemId = film.id,
        ),
    )

    private fun film(n: Int) = MediaItem(
        id = UUID(9, n.toLong()), kind = ItemKind.Movie, title = "Film $n", sortName = null, year = null,
        communityRating = null, officialRating = null, runtimeMinutes = null, genres = emptyList(), overview = null,
        parentTitle = null, seasonNumber = null, episodeNumber = null, progress = 0.4f, remainingMinutes = 30,
        unwatchedCount = null, isFavorite = false, played = false, childCount = null, quality = null,
        posterUrl = null, thumbUrl = null, backdropUrl = null,
    )
}
