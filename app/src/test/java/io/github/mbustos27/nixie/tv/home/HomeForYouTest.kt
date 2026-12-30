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
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.home.HomeViewModel
import io.github.mbustos27.nixie.tv.data.HomeViews
import io.github.mbustos27.nixie.tv.data.LiveUpdates
import io.github.mbustos27.nixie.tv.data.NixieExtrasAnswer
import io.github.mbustos27.nixie.tv.data.NixieForYouAgain
import io.github.mbustos27.nixie.tv.data.NixieForYouRow
import io.github.mbustos27.nixie.tv.data.NixieWatchlistRow
import io.github.mbustos27.nixie.tv.data.SavedHome
import io.github.mbustos27.nixie.tv.data.SavedHomePage
import io.github.mbustos27.nixie.tv.data.UserDataChange
import io.github.mbustos27.nixie.tv.endsWithTest
import io.github.mbustos27.nixie.tv.resetMainAfterWork
import io.github.mbustos27.nixie.tv.silo.SiloCard
import io.github.mbustos27.nixie.tv.silo.SiloRowTitles
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.5 (For you): Glacier's real HomeViewModel on a Silo profile whose For you rows take long: the page is saved
 * without them, and again with them; the top bar's Home pressed meanwhile asks for them again, and once every part of
 * Home is in it asks for Continue watching and Up next only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeForYouTest {

    private val scheduler = TestCoroutineScheduler()
    private val server = StoredServer("s1", "Den", "https://jf.example.org", "10.11.0", 0)
    private val user = StoredUser("s1", "u1", "Ana", null, "token", lastUsedAt = 0)
    private val session = MutableStateFlow<Session?>(Session(server, user, mockk(relaxed = true), "install"))
    private var accounts = AccountState(servers = listOf(server), users = listOf(user))

    /** What Home asked the server, each kind counted. */
    private val asked = HashMap<String, AtomicInteger>()
    private fun ask(what: String) = asked.getOrPut(what) { AtomicInteger() }.incrementAndGet()
    private fun asked(what: String) = asked[what]?.get() ?: 0

    /** Silo's For you rows come when the test says so. */
    private var forYou = CompletableDeferred<List<NixieForYouRow>?>()

    /** TV 1.5.0: the ranking is a night old, and the new one comes when the test says so. */
    private var old = false
    private var again = CompletableDeferred<NixieForYouAgain?>()
    private var kept = 0
    private val pages: MutableList<SavedHomePage> = CopyOnWriteArrayList()
    private val liveChanges = MutableSharedFlow<UserDataChange>(extraBufferCapacity = 1)
    private val stopped = MutableSharedFlow<UUID>(extraBufferCapacity = 1)

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))

    @After
    fun tearDown() {
        resetMainAfterWork(scheduler)
        unmockkAll()
    }

    private fun model(): HomeViewModel {
        val repository = mockk<HomeRepository>(relaxed = true) {
            every { nixieOnSilo } returns true
            every { nixieSiloRows() } returns mockk<SiloRowTitles>(relaxed = true) {
                coEvery { resume() } answers { emptyList<SiloCard>().also { ask("continue watching") } }
                coEvery { nextUp() } answers { emptyList<SiloCard>().also { ask("up next") } }
                coEvery { items(any()) } returns emptyList()
                coEvery { nixieMore() } returns (false to false)
            }
            coEvery { nixieExtras(any()) } coAnswers {
                ask("extras")
                NixieExtrasAnswer(NixieWatchlistRow(emptyList(), more = false), emptyList())
            }
            coEvery { nixieForYou(any()) } coAnswers {
                ask("for you")
                forYou.await()
            }
            every { nixieForYouOld() } answers { old }
            coEvery { nixieForYouAgain(any()) } coAnswers { again.also { ask("again") }.await() }
            coEvery { views() } coAnswers {
                ask("top bar")
                HomeViews(emptyList())
            }
            every { liveTv } returns MutableStateFlow(false)
        }
        val sessions = mockk<SessionManager>(relaxed = true) {
            every { session } returns this@HomeForYouTest.session
        }
        val settings = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns MutableStateFlow(ProfileSettings())
            coEvery { current() } returns ProfileSettings()
        }
        val playback = mockk<PlaybackRepository>(relaxed = true) {
            every { stopped } returns this@HomeForYouTest.stopped
        }
        val details = mockk<DetailRepository>(relaxed = true) { every { playedChanged } returns MutableSharedFlow() }
        val live = mockk<LiveUpdates>(relaxed = true) { every { live.changes } returns liveChanges }
        val saved = mockk<SavedHome>(relaxed = true) {
            every { read(any()) } returns null
            every { write(any(), any()) } answers { pages += secondArg<SavedHomePage>() }
        }
        val accountRepository = mockk<AccountRepository>(relaxed = true) { coEvery { current() } answers { accounts } }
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
            nixieAccounts = accountRepository,
        ).endsWithTest()
    }

    /** Runs what is queued, also what comes back from Dispatchers.IO, until [done] or the time is up. */
    private fun settle(ms: Long = 2_000, done: () -> Boolean = { false }) {
        val until = System.currentTimeMillis() + ms
        do {
            scheduler.advanceUntilIdle()
            if (done()) return
            Thread.sleep(10)
        } while (System.currentTimeMillis() < until)
    }

    private val row = NixieForYouRow("k", "Because you enjoy Drama", emptyList())

    @Test
    fun `the page is saved before a slow For you, and again with it`() {
        val model = model()
        settle { pages.size == 1 }
        assertEquals("saved while For you is still read", 1, pages.size)
        assertEquals(emptyList<NixieForYouRow>(), pages[0].content.nixieExtras.forYou)

        forYou.complete(listOf(row))
        settle { pages.size == 2 }
        assertEquals(listOf(row), pages.last().content.nixieExtras.forYou)
        assertEquals(listOf(row), model.state.value.content?.nixieExtras?.forYou)
    }

    @Test
    fun `the top bar's Home while For you is read asks for it again, and once all is in for the two rows only`() {
        val model = model()
        settle { pages.size == 1 && asked("for you") == 1 }

        model.nixieBackHere()
        settle { asked("for you") == 2 }
        assertEquals("the load it ended had not brought For you", 2, asked("for you"))
        forYou.complete(listOf(row))
        settle { pages.last().content.nixieExtras.forYou.isNotEmpty() }
        assertEquals(listOf(row), model.state.value.content?.nixieExtras?.forYou)
        settle(300)

        model.nixieBackHere()
        settle { asked("continue watching") == 3 }
        settle(300)
        assertEquals(3, asked("continue watching"))
        assertEquals("nothing else is asked", listOf(2, 2, 2), listOf("for you", "extras", "top bar").map(::asked))
    }

    // ---- TV 1.5.0: ranked again on a wake

    private val morning = NixieForYouRow("k", "Because you enjoy Crime", emptyList())

    private fun HomeViewModel.shown() = state.value.content?.nixieExtras?.forYou

    /** Home with For you in, its ranking a night old. */
    private fun afterANight(): HomeViewModel {
        val model = model()
        forYou.complete(listOf(row))
        settle { model.shown() == listOf(row) && pages.lastOrNull()?.content?.nixieExtras?.forYou == listOf(row) }
        settle(300)
        old = true
        return model
    }

    @Test
    fun `a wake with an old ranking ranks For you again in one step, and nothing else is asked`() {
        val model = afterANight()
        val before = asked("continue watching")
        model.nixieAwake { false }
        settle { asked("again") == 1 }
        assertEquals("the rows stay until the new ones are in", listOf(row), model.shown())

        again.complete(NixieForYouAgain(listOf(morning)) { kept++ })
        settle { model.shown() == listOf(morning) }
        assertEquals(listOf(morning), model.shown())
        assertEquals(1, kept)
        assertEquals(1, model.state.value.nixieRankedAgain)
        settle { pages.last().content.nixieExtras.forYou == listOf(morning) }
        assertEquals("saved for the next start", listOf(morning), pages.last().content.nixieExtras.forYou)
        assertEquals(before, asked("continue watching"))
    }

    /** A wake whose live updates have Home read again while Silo is still making the new rows. */
    private fun wakeThenReload(model: HomeViewModel) {
        model.nixieAwake { false }
        settle { asked("again") == 1 }
        val before = asked("continue watching")
        liveChanges.tryEmit(UserDataChange.quietReload())
        settle { asked("continue watching") > before }
        assertEquals("the live updates had Home read again", before + 1, asked("continue watching"))
    }

    @Test
    fun `a wake's own reload does not lose the new ranking when its rows come late`() {
        val model = afterANight()
        wakeThenReload(model)
        settle { asked("again") == 2 }
        again.complete(NixieForYouAgain(listOf(morning)) { kept++ })
        settle { model.shown() == listOf(morning) }
        assertEquals(listOf(morning), model.shown())
        assertEquals(1, kept)

        // once a wake: the next reload ranks nothing
        val before = asked("continue watching")
        liveChanges.tryEmit(UserDataChange.quietReload())
        settle(5_000) { asked("continue watching") > before }
        settle(300)
        assertEquals(before + 1, asked("continue watching"))
        assertEquals(2, asked("again"))
    }

    @Test
    fun `Home left during a wake's reload, the ranking is not started again`() {
        val model = afterANight()
        forYou = CompletableDeferred() // the reload is still under way
        wakeThenReload(model)
        model.nixieLeft()
        forYou.complete(listOf(row))
        settle(500)
        assertEquals(1, asked("again"))
        assertEquals(listOf(row), model.shown())
    }

    @Test
    fun `a wake leaves For you alone when its ranking is not old, or its row has the focus`() {
        val model = afterANight()
        model.nixieAwake { true }
        old = false
        model.nixieAwake { false }
        settle(300)
        assertEquals(0, asked("again"))
    }

    @Test
    fun `the new ranking is let go when the focus went into the rows, Home was left, or it could not be read`() {
        val model = afterANight()
        var inRow = false
        model.nixieAwake { inRow }
        settle { asked("again") == 1 }
        inRow = true
        again.complete(NixieForYouAgain(listOf(morning)) { kept++ })
        settle(300)

        again = CompletableDeferred()
        model.nixieAwake { false }
        settle { asked("again") == 2 }
        model.nixieLeft()
        again.complete(NixieForYouAgain(listOf(morning)) { kept++ })
        settle(300)

        again = CompletableDeferred(null as NixieForYouAgain?)
        model.nixieAwake { false }
        settle(300)
        assertEquals("asked once a wake", 3, asked("again"))
        assertEquals(listOf(row), model.shown())
        assertEquals(0, kept)
    }
}
