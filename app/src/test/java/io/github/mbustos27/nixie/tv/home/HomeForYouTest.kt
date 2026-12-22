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
import io.github.mbustos27.nixie.tv.data.NixieForYouRow
import io.github.mbustos27.nixie.tv.data.NixieWatchlistRow
import io.github.mbustos27.nixie.tv.data.SavedHome
import io.github.mbustos27.nixie.tv.data.SavedHomePage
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
import kotlinx.coroutines.test.resetMain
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
    private val pages: MutableList<SavedHomePage> = CopyOnWriteArrayList()
    private val stopped = MutableSharedFlow<UUID>(extraBufferCapacity = 1)

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))

    @After
    fun tearDown() {
        Dispatchers.resetMain()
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
        val live = mockk<LiveUpdates>(relaxed = true) { every { live.changes } returns MutableSharedFlow() }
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
        )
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
}
