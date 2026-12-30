// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.MusicRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.Season
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackSelections
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailers
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.detail.DetailViewModel
import io.github.glacier_jellyfin.androidtv.music.MusicController
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.data.WatchedServer
import io.github.mbustos27.nixie.tv.endsWithTest
import io.github.mbustos27.nixie.tv.jellyfin.ServerBusyException
import io.github.mbustos27.nixie.tv.resetMainAfterWork
import io.github.mbustos27.nixie.tv.silo.SiloError
import io.github.mbustos27.nixie.tv.silo.SiloFailure
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import java.io.IOException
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
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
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
 * Nixie (TV 1.2.0, parity with desktop 1.12.5): Watched or Favorite on a title's page that the server didn't take says
 * why (refused, busy, not reached) instead of going back without a word.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MarkFailedTest {

    private val scheduler = TestCoroutineScheduler()
    private val filmId = UUID(7, 1)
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

    @Test
    fun `the server's answer decides the words`() {
        assertEquals(MarkFailed.Why.Refused, MarkFailed.why(InvalidStatusException(403)))
        assertEquals("gone, not refused", MarkFailed.Why.Gone, MarkFailed.why(InvalidStatusException(404)))
        assertEquals(MarkFailed.Why.Gone, MarkFailed.why(SiloError(SiloFailure.Other, 404)))
        assertEquals(
            "TV 1.5.5: a proxy's web page",
            MarkFailed.Why.Refused,
            MarkFailed.why(SiloError(SiloFailure.Other, 404, webPage = true)),
        )
        assertEquals(
            "TV 1.5.5: a title of a collection is gone, not the collection",
            R.string.nixie_mark_refused,
            MarkFailed.message(InvalidStatusException(404), own = false),
        )
        assertEquals(
            "nothing was sent: not a server that couldn't be reached",
            MarkFailed.Why.Refused,
            MarkFailed.why(SiloError(SiloFailure.Other, 0, code = "not_named")),
        )
        assertEquals(MarkFailed.Why.Busy, MarkFailed.why(InvalidStatusException(429)))
        assertEquals(MarkFailed.Why.Busy, MarkFailed.why(InvalidStatusException(503)))
        assertEquals(MarkFailed.Why.Busy, MarkFailed.why(InvalidStatusException(500)))
        assertEquals(MarkFailed.Why.Busy, MarkFailed.why(ServerBusyException(429, null)))
        assertEquals(MarkFailed.Why.Unreachable, MarkFailed.why(IOException("no route")))
        assertEquals(MarkFailed.Why.Unreachable, MarkFailed.why(SiloError(SiloFailure.Unreachable)))
        assertEquals(MarkFailed.Why.Busy, MarkFailed.why(SiloError(SiloFailure.Busy, 503)))
        assertEquals(MarkFailed.Why.Refused, MarkFailed.why(SiloError(SiloFailure.Other, 422)))
    }

    @Test
    fun `a Favorite the server refused goes back and says so`() {
        val model = model { repository, error -> coEvery { repository.setFavorite(filmId, true) } throws error }
        model.toggleFavorite()
        settle { events.isNotEmpty() }
        assertEquals(listOf<UiEvent>(UiEvent.Toast(R.string.nixie_mark_refused)), events)
        assertFalse(model.state.value.item?.isFavorite == true)
    }

    @Test
    fun `a Watched the server was too busy for goes back and says so`() {
        val model = model(InvalidStatusException(503)) { repository, error ->
            coEvery { repository.setPlayed(filmId, true) } throws error
        }
        model.togglePlayed()
        settle { events.isNotEmpty() }
        assertEquals(listOf<UiEvent>(UiEvent.Toast(R.string.nixie_mark_busy)), events)
        assertFalse(model.state.value.item?.played == true)
    }

    @Test
    fun `TV 1_5_4 - a collection's Watched the server refused goes back, though its titles can't be read again`() {
        val part = film.copy(id = UUID(7, 2))
        var refused = false
        val model = model(item = film.copy(kind = ItemKind.Collection)) { repository, error ->
            coEvery { repository.collectionItems(filmId) } coAnswers {
                if (refused) throw IOException("away") else listOf(part)
            }
            coEvery { repository.setPlayed(filmId, true) } coAnswers {
                refused = true
                throw error
            }
        }
        settle { model.state.value.collectionItems.isNotEmpty() }
        model.togglePlayed()
        settle { events.isNotEmpty() }
        settle(ms = 200)
        assertEquals(listOf(false), model.state.value.collectionItems.map { it.played })
        assertEquals(listOf<UiEvent>(UiEvent.Toast(R.string.nixie_mark_refused)), events)
    }

    @Test
    fun `TV 1_5_5 - a season's Watched the server refused goes back and says so`() {
        val season = Season(UUID(7, 3), 1, "Season 1", 2)
        val model = model(item = film.copy(kind = ItemKind.Series)) { repository, error ->
            coEvery { repository.seasons(filmId) } returns listOf(season)
            coEvery { repository.setPlayed(season.id, true) } throws error
        }
        settle { model.state.value.seasons.isNotEmpty() }
        model.toggleSeasonPlayed(season)
        settle { events.isNotEmpty() }
        assertEquals(listOf<UiEvent>(UiEvent.Toast(R.string.nixie_mark_refused)), events)
        assertEquals(listOf(season), model.state.value.seasons)
    }

    @Test
    fun `TV 1_5_4 - a collection has a heart on Jellyfin and none on Silo`() {
        assertTrue(model { _, _ -> }.nixieCollectionHeart)
        assertFalse(model { repository, _ -> every { repository.nixieOnSilo } returns true }.nixieCollectionHeart)
    }

    private val film = MediaItem(
        id = filmId, kind = ItemKind.Movie, title = "Film", sortName = null, year = null,
        communityRating = null, officialRating = null, runtimeMinutes = 100, genres = emptyList(), overview = null,
        parentTitle = null, seriesId = null, seasonNumber = null, episodeNumber = null,
        progress = null, remainingMinutes = null, unwatchedCount = null, isFavorite = false, played = false,
        childCount = null, quality = null, posterUrl = null, thumbUrl = null, backdropUrl = null,
    )

    private fun model(
        error: Throwable = InvalidStatusException(403),
        item: MediaItem = film,
        failing: (DetailRepository, Throwable) -> Unit,
    ): DetailViewModel {
        val repository = mockk<DetailRepository>(relaxed = true)
        coEvery { repository.details(filmId) } returns ItemDetails(
            item = item,
            cast = emptyList(),
            tracks = null,
            trailers = Trailers(localCount = 0, youTube = emptyList()),
            seriesId = null,
            seasonId = null,
            premiereDate = null,
            seasonCount = null,
            episodeCount = null,
        )
        coEvery { repository.similar(any()) } returns emptyList()
        every { repository.playedChanged } returns MutableSharedFlow()
        every { repository.favoriteChanged } returns MutableSharedFlow()
        failing(repository, error)
        val playback = mockk<PlaybackRepository>(relaxed = true)
        every { playback.stopped } returns MutableSharedFlow()
        val trackSelections = mockk<TrackSelections>(relaxed = true)
        coEvery { trackSelections.get(any()) } returns null
        val versions = mockk<VersionChooser>()
        coEvery { versions.choose(any()) } returns null
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.settings } returns MutableStateFlow(ProfileSettings())
        coEvery { settings.current() } returns ProfileSettings()
        val ageFilter = mockk<AgeFilter>()
        coEvery { ageFilter.isLocked(any(), any()) } returns false
        val parental = mockk<ParentalControl>(relaxed = true)
        every { parental.unlockedItems } returns MutableStateFlow(emptySet())
        val music = mockk<MusicRepository>(relaxed = true)
        coEvery { music.themeSong(any()) } returns null
        return DetailViewModel(
            SavedStateHandle(mapOf("itemId" to filmId.toString())),
            repository,
            trackSelections,
            music,
            playback,
            settings,
            mockk<ServerPreferencesRepository>(relaxed = true),
            parental,
            ageFilter,
            mockk<MusicController>(relaxed = true),
            versions,
            mockk<WatchedServer>(relaxed = true),
        ).endsWithTest().also { model ->
            collecting = CoroutineScope(Dispatchers.Main).launch { model.events.collect { events += it } }
            settle { model.state.value.item != null }
        }
    }

    /** Runs what is queued, also what comes back from Dispatchers.IO, until [done] or the time is up. */
    private fun settle(ms: Long = 2_000, done: () -> Boolean = { false }) {
        val until = System.currentTimeMillis() + ms
        do {
            scheduler.advanceUntilIdle()
            if (done()) return
            Thread.sleep(10)
        } while (System.currentTimeMillis() < until)
        scheduler.advanceUntilIdle()
    }
}
