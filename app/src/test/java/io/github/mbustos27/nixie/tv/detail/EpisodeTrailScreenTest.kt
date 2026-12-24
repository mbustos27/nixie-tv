// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import android.app.Application
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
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
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.detail.DetailScreen
import io.github.glacier_jellyfin.androidtv.detail.DetailViewModel
import io.github.glacier_jellyfin.androidtv.music.MusicController
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.mbustos27.nixie.tv.data.WatchedServer
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import java.util.UUID
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The episode trail on the real pages (Glacier's DetailScreen and DetailViewModel, the server faked), with the remote's
 * keys: the episode's page opens with the focus on Play; one Up is the season crumb, Left the show crumb, Down Play
 * again; OK on a crumb opens its page. A crumb the episode cannot point at is not drawn. The show's page a season
 * crumb opens puts the focus on the episode's card; the one a show crumb opens leaves it on Play.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class EpisodeTrailScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication()
    private val showId = UUID(9, 0)
    private val season1 = Season(UUID(9, 1), 1, "Season 1", 2)
    private val season2 = Season(UUID(9, 2), 2, "Season 2", 3)
    private val episodeId = UUID(9, 23)
    private val opened = mutableListOf<Any>()

    @After
    fun tearDown() = unmockkAll()

    private fun item(
        id: UUID,
        kind: ItemKind,
        title: String,
        season: Int? = null,
        number: Int? = null,
        show: UUID? = showId,
    ) = MediaItem(
        id = id, kind = kind, title = title, sortName = null, year = null,
        communityRating = null, officialRating = null, runtimeMinutes = 40, genres = emptyList(), overview = null,
        parentTitle = "Harbor Lights".takeIf { kind == ItemKind.Episode },
        seriesId = show.takeIf { kind == ItemKind.Episode }, seasonNumber = season, episodeNumber = number,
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
        "Chapter $number",
        season,
        number,
    )

    private val firstSeason = listOf(episode(UUID(9, 11), 1, 1), episode(UUID(9, 12), 1, 2))
    private val secondSeason = listOf(episode(UUID(9, 21), 2, 1), episode(UUID(9, 22), 2, 2), episode(episodeId, 2, 3))

    private fun page(
        item: MediaItem,
        seriesId: UUID? = null,
        seasonId: UUID? = null,
    ) = ItemDetails(
        item = item, cast = emptyList(), tracks = null, trailers = Trailers(localCount = 0, youTube = emptyList()),
        seriesId = seriesId, seasonId = seasonId, premiereDate = null, seasonCount = null, episodeCount = null,
    )

    /** The page [route] opens; [episodePage] is what the server gives for the episode. */
    private fun model(
        route: DetailRoute,
        episodePage: ItemDetails = page(secondSeason[2], seriesId = showId, seasonId = season2.id),
    ): DetailViewModel {
        val repository = mockk<DetailRepository>(relaxed = true)
        coEvery { repository.details(showId) } returns page(item(showId, ItemKind.Series, "Harbor Lights"))
        coEvery { repository.details(episodeId) } returns episodePage
        coEvery { repository.similar(any()) } returns emptyList()
        coEvery { repository.episodes(showId, season1.id) } returns firstSeason
        coEvery { repository.episodes(showId, season2.id) } returns secondSeason
        coEvery { repository.seasons(showId) } returns listOf(season1, season2)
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
        )
    }

    private fun show(model: DetailViewModel) {
        // The page's motion never rests: the clock moves by hand, as in DetailTrailerDrawTest.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    DetailScreen(onNavigate = { opened += it.route }, onBack = {}, viewModel = model)
                }
            }
        }
        settle(2_000)
    }

    private fun settle(ms: Long) {
        repeat((ms / 100).toInt().coerceAtLeast(1)) {
            compose.mainClock.advanceTimeBy(100)
            compose.waitForIdle()
            Thread.sleep(5) // what comes back from Dispatchers.IO
        }
    }

    private fun press(code: Int) {
        compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        settle(400)
    }

    private fun shown(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun spoken(tag: String): String? = compose.onNodeWithTag(tag).fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()

    /** The words of the Play button, which holds the page's first focus ("Play S2 E3"). */
    private fun focusedWords(): String = compose.onAllNodes(isFocused()).fetchSemanticsNodes().joinToString { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
    }

    @Test
    fun `the episode's page opens on Play, with its show and season one Up away, each a press to open`() {
        val model = model(DetailRoute(episodeId.toString()))
        show(model)
        val trail = EpisodeTrail.of(model.state.value.details!!, model.state.value.season)

        // The trail is drawn, and does not take the page's first focus from Play.
        compose.onNodeWithTag(EpisodeTrailTags.SHOW).assertIsNotFocused()
        compose.onNodeWithTag(EpisodeTrailTags.SEASON).assertIsNotFocused()
        assertTrue(shown(EpisodeTrailTags.EPISODE))
        val play = focusedWords()
        assertTrue("the first focus is Play's: '$play'", play.contains("S2") && play.contains("E3"))

        // One Up: the season, the nearest step up. OK opens it.
        press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithTag(EpisodeTrailTags.SEASON).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf<Any>(trail.season!!.route), opened)

        // Left: the show. OK opens it.
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithTag(EpisodeTrailTags.SHOW).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf<Any>(trail.season!!.route, trail.show!!.route), opened)

        // Left and Right move between the two crumbs only: neither end wanders off the line.
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithTag(EpisodeTrailTags.SHOW).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithTag(EpisodeTrailTags.SEASON).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithTag(EpisodeTrailTags.SEASON).assertIsFocused()

        // Down: Play again.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(play, focusedWords())
    }

    @Test
    fun `TalkBack reads where each crumb goes, the show by its name and the season by its words`() {
        show(model(DetailRoute(episodeId.toString())))
        assertEquals(app.getString(R.string.nixie_trail_go_show, "Harbor Lights"), spoken(EpisodeTrailTags.SHOW))
        assertEquals(app.getString(R.string.nixie_go_to_season_n, 2), spoken(EpisodeTrailTags.SEASON))
        assertTrue(
            compose.onAllNodesWithText(app.getString(R.string.nixie_trail_episode, 3)).fetchSemanticsNodes().size == 1,
        )
    }

    @Test
    fun `an episode in no season shows its show only, and Up lands there`() {
        val lone = item(episodeId, ItemKind.Episode, "Chapter 3", season = null, number = 3)
        show(model(DetailRoute(episodeId.toString()), page(lone, seriesId = showId, seasonId = null)))

        assertTrue(shown(EpisodeTrailTags.SHOW))
        assertTrue("no dead season crumb", !shown(EpisodeTrailTags.SEASON))
        press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithTag(EpisodeTrailTags.SHOW).assertIsFocused()
    }

    @Test
    fun `an episode that does not say its show has no crumb to press, and the page still opens on Play`() {
        val orphan = item(episodeId, ItemKind.Episode, "Chapter 3", season = 2, number = 3, show = null)
        show(model(DetailRoute(episodeId.toString()), page(orphan, seriesId = null, seasonId = null)))

        assertTrue(!shown(EpisodeTrailTags.SHOW) && !shown(EpisodeTrailTags.SEASON))
        assertTrue(focusedWords().contains("E3"))
        press(KeyEvent.KEYCODE_DPAD_UP) // nothing above: nothing breaks
        assertTrue(focusedWords().contains("E3"))
    }

    @Test
    fun `the show's page a season crumb opens puts the focus on the episode's card`() {
        val route = EpisodeTrail.of(secondSeason[2], seasonId = season2.id).season!!.route
        val model = model(route)
        show(model)

        assertEquals(season2, model.state.value.season)
        assertTrue("focus on '${focusedWords()}', not the episode's card", focusedWords().contains("Chapter 3"))
    }

    @Test
    fun `the show's page a show crumb opens leaves the focus on Play, on the episode's season`() {
        val route = EpisodeTrail.of(secondSeason[2], seasonId = season2.id).show!!.route
        val model = model(route)
        show(model)

        assertEquals(season2, model.state.value.season)
        assertTrue("focus on '${focusedWords()}'", !focusedWords().contains("Chapter"))
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }
}
