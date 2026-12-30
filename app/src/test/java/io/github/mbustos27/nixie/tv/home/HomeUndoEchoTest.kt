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
import io.github.mbustos27.nixie.tv.data.ContinueWatchingRemovals
import io.github.mbustos27.nixie.tv.data.ContinueWatchingServer
import io.github.mbustos27.nixie.tv.data.HomeViews
import io.github.mbustos27.nixie.tv.data.LiveUpdates
import io.github.mbustos27.nixie.tv.data.ResumeSnapshot
import io.github.mbustos27.nixie.tv.data.SavedHome
import io.github.mbustos27.nixie.tv.data.UserDataChange
import io.github.mbustos27.nixie.tv.endsWithTest
import io.github.mbustos27.nixie.tv.resetMainAfterWork
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.setMain
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.4.2: Undo pressed within a second of Remove. Jellyfin tells of each change about 0.75 s late, so the removal's
 * "position 0" comes once the Undo is through and the row asked again; the card then left the row for about 3 s and the
 * focus went to the next one (the gate's continueWatchingMenu, 2026-12-19 and 12-22). The real HomeViewModel.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeUndoEchoTest {

    private val scheduler = TestCoroutineScheduler()
    private val server = StoredServer("s1", "Den", "https://jf.example.org", "10.11.0", 0)
    private val user = StoredUser("s1", "u1", "Ana", null, "token", lastUsedAt = 0)
    private val session = MutableStateFlow<Session?>(Session(server, user, mockk(relaxed = true), "install"))

    private val films = (1..3).map(::film)
    private val positions = films.associate { it.id to 6_000L }.toMutableMap()
    private val changes = MutableSharedFlow<UserDataChange>(extraBufferCapacity = 8)

    /** How often Home asked for the row. */
    private var asked = 0

    private val cwServer = mockk<ContinueWatchingServer> {
        coEvery { snapshot(any()) } answers { ResumeSnapshot(positions.getValue(firstArg()), false, 0, null) }
        coEvery { setPosition(any(), any()) } answers { positions[firstArg()] = secondArg() }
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

    private fun change(position: Long) = UserDataChange(
        itemId = films[0].id,
        played = false,
        positionTicks = position,
        playedPercentage = 40.0.takeIf { position > 0 },
        isFavorite = false,
        unplayedItemCount = null,
        lastPlayed = null,
    )

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))

    @After
    fun tearDown() {
        resetMainAfterWork(scheduler)
        unmockkAll()
    }

    private fun model(): HomeViewModel {
        val repository = mockk<HomeRepository>(relaxed = true) {
            coEvery { resume() } answers {
                asked++
                films.filter { positions.getValue(it.id) > 0 }.map(::dto)
            }
            coEvery { nextUp() } returns emptyList()
            coEvery { items(any()) } answers {
                firstArg<List<BaseItemDto>>().map { dto -> films.first { it.id == dto.id } }
            }
            coEvery { views() } returns HomeViews(emptyList())
            every { liveTv } returns MutableStateFlow(false)
        }
        val sessions = mockk<SessionManager>(relaxed = true) { every { session } returns this@HomeUndoEchoTest.session }
        val settings = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns MutableStateFlow(ProfileSettings())
            coEvery { current() } returns ProfileSettings()
        }
        val playback = mockk<PlaybackRepository>(relaxed = true) { every { stopped } returns MutableSharedFlow() }
        val details = mockk<DetailRepository>(relaxed = true) { every { playedChanged } returns MutableSharedFlow() }
        val live = mockk<LiveUpdates>(relaxed = true) { every { live.changes } returns changes }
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
            continueWatchingServer = cwServer,
            nixieLive = live,
            nixieWatchNext = mockk(relaxed = true),
            nixieSaved = saved,
            nixieStartLine = mockk(relaxed = true),
            nixieAccounts = accounts,
        ).endsWithTest()
    }

    /** Runs what is due now, also what comes back from Dispatchers.IO; the clock stands still (ECHO_MS). */
    private fun settle(done: () -> Boolean = { false }) {
        val until = System.currentTimeMillis() + 2_000
        do {
            scheduler.runCurrent()
            if (done()) return
            Thread.sleep(5)
        } while (System.currentTimeMillis() < until)
    }

    private fun film(n: Int) = MediaItem(
        id = UUID(9, n.toLong()),
        kind = ItemKind.Movie,
        title = "Film $n",
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = null,
        genres = emptyList(),
        overview = null,
        parentTitle = null,
        seasonNumber = null,
        episodeNumber = null,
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

    private fun HomeViewModel.row() = state.value.content?.continueWatching?.map { it.title }

    /** Home with Film 1 removed, put back and the row asked again. */
    private fun undone(): HomeViewModel {
        val model = model()
        settle { model.row()?.size == 3 && model.state.value.nixieSettled }
        remove(model)
        val before = asked
        model.nixieRemovals.undo(films[0].id)
        settle { asked > before && model.state.value.nixieSettled }
        assertEquals(6_000L, positions[films[0].id])
        assertEquals(listOf("Film 1", "Film 2", "Film 3"), model.row())
        return model
    }

    private fun remove(model: HomeViewModel) {
        model.nixieAskRemove(films[0])
        model.nixieConfirmRemove()
        settle { positions[films[0].id] == 0L }
    }

    @Test
    fun `a late echo after the title is removed again counts - it stays out`() {
        val model = undone()
        remove(model)
        changes.tryEmit(change(0))
        scheduler.runCurrent()
        assertEquals("its Undo card stands in its place", listOf("Film 1", "Film 2", "Film 3"), model.row())
        scheduler.advanceTimeBy(ContinueWatchingRemovals.UNDO_MS + 1)
        scheduler.runCurrent()
        assertEquals(listOf("Film 2", "Film 3"), model.row())
    }

    @Test
    fun `the removal's late echo leaves the card its Undo put back in the row`() {
        val model = undone()

        changes.tryEmit(change(0))
        scheduler.runCurrent()
        assertEquals("the removal's echo", listOf("Film 1", "Film 2", "Film 3"), model.row())

        changes.tryEmit(change(6_000))
        changes.tryEmit(change(0))
        scheduler.runCurrent()
        assertEquals("cleared elsewhere since", listOf("Film 2", "Film 3"), model.row())
    }
}
