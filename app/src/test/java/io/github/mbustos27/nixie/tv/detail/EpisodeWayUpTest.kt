// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import android.app.Application
import androidx.lifecycle.SavedStateHandle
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
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.data.WatchedServer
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.1.1 (F3, design rule 8): an episode's page has a way up to its show. It lists the show's seasons as chips (a
 * chip lists that season's episodes below, the page's episode stays) and "Go to show" opens the show's page on the
 * season being looked at. Glacier's real DetailViewModel with the server faked.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EpisodeWayUpTest {

    private val scheduler = TestCoroutineScheduler()
    private val showId = UUID(9, 0)
    private val season1 = Season(UUID(9, 1), 1, "Season 1", 0)
    private val season2 = Season(UUID(9, 2), 2, "Season 2", 3)
    private val episodeId = UUID(9, 11)
    private val events = mutableListOf<UiEvent>()
    private var collecting: Job? = null
    private var seasonsFail = false

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))

    @After
    fun tearDown() {
        collecting?.cancel()
        resetMainAfterWork(scheduler)
        unmockkAll()
    }

    private fun episode(
        id: UUID,
        season: Int,
        number: Int,
        played: Boolean = false,
    ) = MediaItem(
        id = id, kind = ItemKind.Episode, title = "Episode $number", sortName = null, year = null,
        communityRating = null, officialRating = null, runtimeMinutes = 40, genres = emptyList(), overview = null,
        parentTitle = "Harbour Lights", seriesId = showId, seasonNumber = season, episodeNumber = number,
        progress = null, remainingMinutes = null, unwatchedCount = null, isFavorite = false, played = played,
        childCount = null, quality = null, posterUrl = null, thumbUrl = null, backdropUrl = null,
    )

    private val firstSeason = listOf(episode(UUID(9, 10), 1, 1, played = true), episode(episodeId, 1, 2))
    private val secondSeason = listOf(episode(UUID(9, 21), 2, 1), episode(UUID(9, 22), 2, 2))

    private fun model(): DetailViewModel {
        val repository = mockk<DetailRepository>(relaxed = true)
        coEvery { repository.details(episodeId) } returns ItemDetails(
            item = firstSeason[1],
            cast = emptyList(),
            tracks = null,
            trailers = Trailers(localCount = 0, youTube = emptyList()),
            seriesId = showId,
            seasonId = season1.id,
            premiereDate = null,
            seasonCount = null,
            episodeCount = null,
        )
        coEvery { repository.similar(any()) } returns emptyList()
        coEvery { repository.episodes(showId, season1.id) } returns firstSeason
        coEvery { repository.episodes(showId, season2.id) } returns secondSeason
        coEvery { repository.seasons(showId) } answers {
            if (seasonsFail) error("the server did not answer") else listOf(season1, season2)
        }
        every { repository.playedChanged } returns MutableSharedFlow()
        every { repository.favoriteChanged } returns MutableSharedFlow()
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
            SavedStateHandle(mapOf("itemId" to episodeId.toString())),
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
    }

    private fun DetailViewModel.loaded() =
        settle { state.value.seasons.isNotEmpty() && state.value.episodes.isNotEmpty() }

    @Test
    fun `an episode's page lists its show's seasons, with its own season's episodes below`() {
        val model = model()
        model.loaded()
        val state = model.state.value
        assertEquals(listOf(season1, season2), state.seasons)
        assertEquals(season1.id, state.season?.id)
        assertEquals(firstSeason, state.episodes)
        assertEquals("the row lands on the page's episode", 1, state.focusEpisode)
    }

    @Test
    fun `a season chip lists that season's episodes, and the page stays on its episode`() {
        val model = model()
        model.loaded()
        model.nixieShowSeason(season2)
        settle { model.state.value.episodes == secondSeason }
        val state = model.state.value
        assertEquals(season2, state.season)
        assertEquals(secondSeason, state.episodes)
        assertEquals("the page's episode is still the one shown", episodeId, state.item?.id)
        assertEquals("no episode of season 2 watched: the first", 0, state.focusEpisode)
    }

    @Test
    fun `Go to show opens the show's page on the episode's season`() {
        val model = model()
        model.loaded()
        model.nixieGoToShow()
        settle { events.isNotEmpty() }
        // The episode trail: the season's number goes along, for a show whose seasons carry other ids.
        val show = DetailRoute(
            showId.toString(),
            themeArea = showId.toString(),
            seasonId = season1.id.toString(),
            nixieSeason = 1,
        )
        assertEquals(listOf<UiEvent>(UiEvent.Navigate(show)), events)
    }

    @Test
    fun `after a season chip, Go to show opens the show on that season`() {
        val model = model()
        model.loaded()
        model.nixieShowSeason(season2)
        settle { model.state.value.episodes == secondSeason }
        model.nixieGoToShow()
        settle { events.isNotEmpty() }
        val route = (events.single() as UiEvent.Navigate).route as DetailRoute
        assertEquals(showId.toString(), route.itemId)
        assertEquals(season2.id.toString(), route.seasonId)
    }

    @Test
    fun `when the show's seasons do not load, the page still lists its season's episodes, with no chips`() {
        seasonsFail = true
        val model = model()
        settle { model.state.value.episodes.isNotEmpty() }
        settle(300)
        val state = model.state.value
        assertEquals(firstSeason, state.episodes)
        assertTrue(state.seasons.isEmpty())
    }
}
