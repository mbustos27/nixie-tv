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
import io.mockk.coVerify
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
 * The episode trail, end to end through Glacier's real DetailViewModel with the server faked: a crumb pressed on an
 * episode's page opens its route, and the show's page that route opens is on the episode's season with the row landing
 * on the episode's card. The season is found by its id, or by its number when the id names no season of the show (a
 * Silo show), also on a show with one season; a season the show does not have leaves the page as it opens by itself.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EpisodeTrailPagesTest {

    private val scheduler = TestCoroutineScheduler()
    private val showId = UUID(9, 0)
    private val season1 = Season(UUID(9, 1), 1, "Season 1", 2)
    private val season2 = Season(UUID(9, 2), 2, "Season 2", 3)
    private val episodeId = UUID(9, 23)
    private val events = mutableListOf<UiEvent>()
    private var collecting: Job? = null
    private var seasons = listOf(season1, season2)
    private lateinit var repository: DetailRepository

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))

    @After
    fun tearDown() {
        collecting?.cancel()
        resetMainAfterWork(scheduler)
        unmockkAll()
    }

    private fun item(
        id: UUID,
        kind: ItemKind,
        title: String,
        season: Int? = null,
        number: Int? = null,
    ) = MediaItem(
        id = id, kind = kind, title = title, sortName = null, year = null,
        communityRating = null, officialRating = null, runtimeMinutes = 40, genres = emptyList(), overview = null,
        parentTitle = "Harbor Lights".takeIf { kind == ItemKind.Episode },
        seriesId = showId.takeIf { kind == ItemKind.Episode }, seasonNumber = season, episodeNumber = number,
        progress = null, remainingMinutes = null, unwatchedCount = null, isFavorite = false, played = false,
        childCount = null, quality = null, posterUrl = null, thumbUrl = null, backdropUrl = null,
    )

    private fun episode(
        id: UUID,
        season: Int,
        number: Int,
    ) = item(
        id,
        ItemKind.Episode,
        "Episode $number",
        season,
        number,
    )

    private val firstSeason = listOf(episode(UUID(9, 11), 1, 1), episode(UUID(9, 12), 1, 2))
    private val secondSeason = listOf(episode(UUID(9, 21), 2, 1), episode(UUID(9, 22), 2, 2), episode(episodeId, 2, 3))

    /** A second season numbered 2, as a server lists a show kept in two folders; it comes first in the list. */
    private val twin = Season(UUID(9, 3), 2, "Season 2", 1)
    private val twinSeason = listOf(episode(UUID(9, 31), 2, 4))

    private fun page(
        item: MediaItem,
        seriesId: UUID? = null,
        seasonId: UUID? = null,
    ) = ItemDetails(
        item = item, cast = emptyList(), tracks = null, trailers = Trailers(localCount = 0, youTube = emptyList()),
        seriesId = seriesId, seasonId = seasonId, premiereDate = null, seasonCount = null, episodeCount = null,
    )

    /** The page [route] opens: the show's, or the episode's ([episodeSeasonId]: the season id its page carries). */
    private fun model(route: DetailRoute, episodeSeasonId: UUID? = season2.id): DetailViewModel {
        repository = mockk(relaxed = true)
        coEvery { repository.details(showId) } returns page(item(showId, ItemKind.Series, "Harbor Lights"))
        val episodePage = page(secondSeason[2], seriesId = showId, seasonId = episodeSeasonId)
        coEvery { repository.details(episodeId) } returns episodePage
        coEvery { repository.similar(any()) } returns emptyList()
        coEvery { repository.episodes(showId, season1.id) } returns firstSeason
        coEvery { repository.episodes(showId, season2.id) } returns secondSeason
        coEvery { repository.episodes(showId, twin.id) } returns twinSeason
        coEvery { repository.seasons(showId) } answers { seasons }
        coEvery { repository.nextEpisode(showId) } returns firstSeason[0]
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
        val arguments = mapOf(
            "itemId" to route.itemId,
            "themeArea" to route.themeArea,
            "seasonId" to route.seasonId,
            "nixieSeason" to route.nixieSeason,
            "nixieEpisodeId" to route.nixieEpisodeId,
        )
        return DetailViewModel(
            SavedStateHandle(arguments),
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

    private fun DetailViewModel.loaded() = settle { !state.value.loading && state.value.episodes.isNotEmpty() }

    /** The trail of the episode's page, as the page builds it. */
    private fun trailOf(model: DetailViewModel) = EpisodeTrail.of(model.state.value.details!!, model.state.value.season)

    @Test
    fun `the season crumb opens the show on that season, landing on the episode's card`() {
        val episodePage = model(DetailRoute(episodeId.toString()))
        episodePage.loaded()
        val crumb = trailOf(episodePage).season!!
        episodePage.nixieOpenTrail(crumb.route)
        settle { events.isNotEmpty() }
        assertEquals("one press: the crumb's page opens", listOf<UiEvent>(UiEvent.Navigate(crumb.route)), events)

        val show = model(crumb.route)
        show.loaded()
        val state = show.state.value
        assertEquals(ItemKind.Series, state.item?.kind)
        assertEquals("the episode's season, not the first with something unwatched", season2, state.season)
        assertEquals(secondSeason, state.episodes)
        assertEquals("the row's entry is the episode's card", 2, state.focusEpisode)
        assertEquals("and that card takes the page's first focus", episodeId.toString(), show.nixieLandOn)
    }

    @Test
    fun `the show crumb opens the show on the episode's season, the focus on that season's chip`() {
        val episodePage = model(DetailRoute(episodeId.toString()))
        episodePage.loaded()
        val crumb = trailOf(episodePage).show!!

        val show = model(crumb.route)
        show.loaded()
        assertEquals(season2, show.state.value.season)
        assertEquals("the season's chip takes the first focus, no card", NIXIE_LAND_ON_SEASON, show.nixieLandOn)
        assertEquals(2, show.nixieLandSeason)
        assertEquals(
            "the row waits on the first unwatched episode, as the page does by itself",
            0,
            show.state.value.focusEpisode,
        )
    }

    @Test
    fun `a season id that names no season of the show falls back to the season's number`() {
        // A native Silo episode whose made-up season id is not the one the show's seasons carry.
        val episodePage = model(DetailRoute(episodeId.toString()), episodeSeasonId = UUID(5, 5))
        settle { episodePage.state.value.details != null }
        val crumb = trailOf(episodePage).season!!
        assertEquals(UUID(5, 5).toString(), crumb.route.seasonId)

        val show = model(crumb.route)
        show.loaded()
        assertEquals(season2, show.state.value.season)
        assertEquals(2, show.state.value.focusEpisode)
    }

    @Test
    fun `an episode's card, which has no season id, opens the show on its season by the number`() {
        val card = EpisodeTrail.of(secondSeason[2])
        assertNull(card.season!!.route.seasonId)

        val show = model(card.season!!.route)
        show.loaded()
        assertEquals(season2, show.state.value.season)
        assertEquals(2, show.state.value.focusEpisode)
        assertEquals(episodeId.toString(), show.nixieLandOn)
    }

    @Test
    fun `of two seasons with one number, the show opens on the one that holds the episode`() {
        seasons = listOf(season1, twin, season2)
        val show = model(EpisodeTrail.of(secondSeason[2]).season!!.route) // a card's: the season by its number
        show.loaded()

        assertEquals("the season with the episode, not the first numbered 2", season2, show.state.value.season)
        assertEquals(secondSeason, show.state.value.episodes)
        assertEquals("the episode's card", 2, show.state.value.focusEpisode)
    }

    @Test
    fun `of two seasons with one number and the episode in neither, the show opens on the first`() {
        seasons = listOf(season1, twin, season2)
        val gone = episode(UUID(9, 99), 2, 9)
        val show = model(EpisodeTrail.of(gone).season!!.route)
        show.loaded()

        assertEquals(twin, show.state.value.season)
        assertEquals(twinSeason, show.state.value.episodes)
    }

    @Test
    fun `a show whose seasons each have their own number asks for one season's episodes, once`() {
        val show = model(EpisodeTrail.of(secondSeason[2]).season!!.route)
        show.loaded()

        coVerify(exactly = 1) { repository.episodes(showId, season2.id) }
        coVerify(exactly = 0) { repository.episodes(showId, season1.id) }
    }

    @Test
    fun `a show with one season opens on it, landing on the episode's card`() {
        seasons = listOf(season2)
        val show = model(EpisodeTrail.of(secondSeason[2]).season!!.route)
        show.loaded()
        assertEquals(season2, show.state.value.season)
        assertEquals(2, show.state.value.focusEpisode)
    }

    @Test
    fun `a season the show does not have opens the show as it opens by itself, and nothing breaks`() {
        // The season went from the server after the card was drawn.
        seasons = listOf(season1)
        val show = model(EpisodeTrail.of(secondSeason[2]).season!!.route)
        show.loaded()
        assertEquals(season1, show.state.value.season)
        assertEquals("the episode is not in this season: the first unwatched one", 0, show.state.value.focusEpisode)
        assertEquals(false, show.state.value.failed)
    }

    @Test
    fun `the trail asks the server for nothing of its own`() {
        val episodePage = model(DetailRoute(episodeId.toString()))
        episodePage.loaded()
        settle(300)
        trailOf(episodePage)
        // The page's own requests, as before the trail: the episode, its season's episodes, the show's seasons (chips).
        coVerify(exactly = 1) { repository.details(episodeId) }
        coVerify(exactly = 1) { repository.episodes(showId, season2.id) }
        coVerify(exactly = 1) { repository.seasons(showId) }
        coVerify(exactly = 0) { repository.details(showId) }
    }
}
