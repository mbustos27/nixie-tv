// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import android.app.Application
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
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
import io.github.mbustos27.nixie.tv.designsystem.NIXIE_SET_APART_PICTURE_MARK_TAG
import io.github.mbustos27.nixie.tv.designsystem.NIXIE_SET_APART_PICTURE_TAG
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.theme.drivein.DriveInTheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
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
import org.robolectric.annotation.GraphicsMode

/**
 * The episode trail on the real pages (Glacier's DetailScreen and DetailViewModel, the server faked), with the remote's
 * keys: the episode's page opens with the focus on Play; one Up is the season crumb, Left the show crumb, Down Play
 * again; OK on a crumb opens its page. A crumb the episode cannot point at is not drawn. The show's page a season
 * crumb opens puts the focus on the episode's card; the one a show crumb opens puts it on that season's chip.
 *
 * TV 1.4.2: a show's page keeps the focus on Play when its next episode comes after the page is drawn (the button was
 * replaced with its new words and the focus fell to Favorite); and in Drive-in no text of a show's page is laid over
 * the outdoor screen, while an episode's page has no screen to be laid over.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text widths: the page's text against a theme's picture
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

    /** The show as its episodes name it (the trail's show crumb). */
    private var showName = "Harbor Lights"

    @After
    fun tearDown() {
        unmockkAll()
        NixieTheme.use(NixieThemeId.Glacier)
    }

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
        parentTitle = showName.takeIf { kind == ItemKind.Episode },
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
        // The show's next episode, when the test lets it come (a server slower than the page).
        next: CompletableDeferred<MediaItem>? = null,
        showTitle: String = "Harbor Lights",
    ): DetailViewModel {
        val repository = mockk<DetailRepository>(relaxed = true)
        coEvery { repository.details(showId) } returns page(item(showId, ItemKind.Series, showTitle))
        coEvery { repository.details(episodeId) } returns episodePage
        coEvery { repository.similar(any()) } returns emptyList()
        coEvery { repository.episodes(showId, season1.id) } returns firstSeason
        coEvery { repository.episodes(showId, season2.id) } returns secondSeason
        coEvery { repository.seasons(showId) } returns listOf(season1, season2)
        coEvery { repository.nextEpisode(showId) } coAnswers { next?.await() ?: firstSeason[0] }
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

    /** The page shown; set again, another page takes its place ([show] puts the first one up). */
    private var shownModel by mutableStateOf<DetailViewModel?>(null)

    private fun show(model: DetailViewModel, fontScale: Float = 1f) {
        // The page's motion never rests: the clock moves by hand, as in DetailTrailerDrawTest.
        compose.mainClock.autoAdvance = false
        shownModel = model
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    // The TV's text scale (Settings' larger text), over the theme's own density.
                    val density = Density(LocalDensity.current.density, fontScale = fontScale)
                    CompositionLocalProvider(LocalDensity provides density) {
                        shownModel?.let { page ->
                            key(page) {
                                DetailScreen(onNavigate = { opened += it.route }, onBack = {}, viewModel = page)
                            }
                        }
                    }
                }
            }
        }
        settle(2_000)
    }

    /** A text as it is drawn: its font size in sp and the height in pixels of the node that holds it. */
    private fun drawnFontSp(node: SemanticsNode): Float {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single().layoutInput.style.fontSize.value
    }

    /**
     * The review of 1.4.2: "the trail is as large as the season chips" compared two constants, so it held whatever
     * was drawn. Here both are drawn on the real pages and measured: the season's crumb on the episode's page, then a
     * season's chip on the show's page.
     */
    @Test
    fun `the trail's crumbs are drawn as large as the show page's season chips`() {
        show(model(DetailRoute(episodeId.toString())))
        val crumbHeight = compose.onNodeWithTag(EpisodeTrailTags.SEASON).fetchSemanticsNode().size.height
        val crumbFont = drawnFontSp(
            compose.onAllNodesWithText(app.getString(R.string.season_number, 2), useUnmergedTree = true)
                .fetchSemanticsNodes().first(),
        )
        val episodeFont = drawnFontSp(
            compose.onNodeWithTag(EpisodeTrailTags.EPISODE, useUnmergedTree = true).fetchSemanticsNode(),
        )

        shownModel = model(DetailRoute(showId.toString()))
        settle(2_000)
        assertTrue("the show's page is up", !shown(EpisodeTrailTags.SEASON))
        val chipText = compose.onAllNodesWithText(season1.name, useUnmergedTree = true).fetchSemanticsNodes().first()
        val chipFont = drawnFontSp(chipText)
        val chipHeight = compose.onAllNodesWithText(season1.name).fetchSemanticsNodes()
            .first { SemanticsActions.OnClick in it.config }.size.height

        assertTrue("the crumb's words are $crumbFont sp, a season chip's $chipFont sp", crumbFont >= chipFont)
        assertTrue("the episode's words are $episodeFont sp, a season chip's $chipFont sp", episodeFont >= chipFont)
        assertTrue("the crumb is $crumbHeight px tall, a season chip $chipHeight px", crumbHeight >= chipHeight)
        assertTrue("nothing was measured: $crumbHeight px, $chipHeight px", chipHeight > 0 && chipFont > 0f)
    }

    /**
     * The review of 1.4.2: the trail's fit. A show name of 36 characters (the longest the crumb writes in full), in
     * German, with the TV's text at 1.3: the season's crumb stays whole on the screen and takes the focus on Up. Only
     * the show's crumb may give way, cut with an ellipsis.
     */
    @Test
    @Config(qualifiers = "de-w960dp-h540dp-land-television-xhdpi")
    fun `with a long show name, in German, at text scale 1_3, the season's crumb stays on screen and focusable`() {
        assertEquals(36, LONG_SHOW.length)
        showName = LONG_SHOW
        val episode = episode(episodeId, 2, 3)
        show(model(DetailRoute(episodeId.toString()), page(episode, seriesId = showId, seasonId = season2.id)), 1.3f)

        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val season = compose.onNodeWithTag(EpisodeTrailTags.SEASON).fetchSemanticsNode()
        val at = season.boundsInRoot
        assertTrue(
            "the season's crumb at $at (${season.size} px) is not whole on the screen $screen",
            at.left >= screen.left && at.right <= screen.right && at.width >= season.size.width - 1f,
        )
        val words = compose.onAllNodesWithText(app.getString(R.string.season_number, 2), useUnmergedTree = true)
            .fetchSemanticsNodes().first()
        val layouts = mutableListOf<TextLayoutResult>()
        words.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertTrue(
            "the season's words are cut or wrapped",
            !layouts.single().hasVisualOverflow && layouts.single().lineCount == 1,
        )
        val showCrumb = compose.onNodeWithTag(EpisodeTrailTags.SHOW).fetchSemanticsNode()
        assertTrue(
            "the show's crumb at ${showCrumb.boundsInRoot} is off the screen or over the season's",
            showCrumb.boundsInRoot.left >= screen.left && showCrumb.boundsInRoot.right <= at.left,
        )
        assertEquals("the crumb is as tall as the season's", season.size.height, showCrumb.size.height)

        press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithTag(EpisodeTrailTags.SEASON).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithTag(EpisodeTrailTags.SHOW).assertIsFocused()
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
    fun `the show's page a show crumb opens puts the focus on the episode's season's chip`() {
        val route = EpisodeTrail.of(secondSeason[2], seasonId = season2.id).show!!.route
        val model = model(route)
        show(model)

        assertEquals(season2, model.state.value.season)
        // Not Play, and never a button that changes something (it was Favorite on a TV). The chip is read aloud by its
        // hint; its words are its text.
        val chip = compose.onAllNodes(isFocused()).fetchSemanticsNodes().joinToString(transform = ::wordsOf)
        assertEquals(season2.name, chip)
    }

    @Test
    fun `a show's page keeps the focus on Play when its next episode comes after the page`() {
        val next = CompletableDeferred<MediaItem>()
        val model = model(DetailRoute(showId.toString()), next = next)
        show(model)
        assertEquals("the page opens on Play", app.getString(R.string.hero_play), focusedWords())
        val button = compose.onNode(isFocused()).fetchSemanticsNode().id

        next.complete(firstSeason[0])
        settle(1_000)
        val words = focusedWords()
        assertTrue("the focus left Play for '$words'", words.contains("S1") && words.contains("E1"))
        // The same button with new words: taken out and drawn anew, it loses the focus on a TV (to Favorite).
        assertEquals("Play was drawn anew", button, compose.onNode(isFocused()).fetchSemanticsNode().id)
    }

    @Test
    @Config(qualifiers = TV_GRID)
    fun `in Drive-in no text of a show's page is laid over the outdoor screen`() = clearOfThePicture()

    @Test
    @Config(qualifiers = "de-$TV_GRID")
    fun `in Drive-in no text of a show's page is laid over the outdoor screen, in German`() = clearOfThePicture()

    @Test
    @Config(qualifiers = "es-$TV_GRID")
    fun `in Drive-in no text of a show's page is laid over the outdoor screen, in Spanish`() = clearOfThePicture()

    @Test
    @Config(qualifiers = TV_GRID)
    fun `in Drive-in an episode's page has no outdoor screen under its text`() {
        NixieTheme.register(DriveInTheme)
        NixieTheme.use(NixieThemeId.DriveIn)
        show(model(DetailRoute(episodeId.toString())))

        assertTrue(shown(EpisodeTrailTags.EPISODE))
        val pictures = compose.onAllNodesWithTag(NIXIE_SET_APART_PICTURE_TAG, useUnmergedTree = true)
        assertTrue("the outdoor screen is drawn on the episode's page", pictures.fetchSemanticsNodes().isEmpty())
    }

    /**
     * TV 1.4.2: the gate's mark of the picture set apart (NixiePictureMark). On a device the page's list hides the
     * picture from what is reported; the mark, laid over the list, stands exactly where the picture does, so what the
     * gate measures against it is the picture's place. An episode's page, with no such picture, has no mark.
     */
    @Test
    @Config(qualifiers = TV_GRID)
    fun `the mark the gate reads stands exactly on the show page's outdoor screen`() {
        NixieTheme.register(DriveInTheme)
        NixieTheme.use(NixieThemeId.DriveIn)
        show(model(DetailRoute(showId.toString()), showTitle = LONG_TITLE))

        val picture = compose.onNodeWithTag(NIXIE_SET_APART_PICTURE_TAG, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val mark = compose.onNodeWithTag(NIXIE_SET_APART_PICTURE_MARK_TAG, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val apart = listOf(
            mark.left - picture.left,
            mark.top - picture.top,
            mark.right - picture.right,
            mark.bottom - picture.bottom,
        )
        assertTrue("the mark at $mark, the picture at $picture", apart.all { it > -1f && it < 1f })
    }

    @Test
    @Config(qualifiers = TV_GRID)
    fun `an episode's page has no mark of a picture set apart`() {
        NixieTheme.register(DriveInTheme)
        NixieTheme.use(NixieThemeId.DriveIn)
        show(model(DetailRoute(episodeId.toString())))
        assertTrue(!shown(NIXIE_SET_APART_PICTURE_MARK_TAG))
    }

    /**
     * TV 1.4.2: nothing on screen said that Up leads to the trail. While a button of the page has the focus the line
     * shows a small chevron up at its end; on a crumb it is gone (the focus is there), and it has no words.
     */
    @Test
    fun `the trail shows its way up while Play has the focus, and not while a crumb has it`() {
        show(model(DetailRoute(episodeId.toString())))
        assertTrue("no mark with the focus on Play ('${focusedWords()}')", shown(EpisodeTrailTags.HINT))
        val line = compose.onNodeWithTag(EpisodeTrailTags.EPISODE).fetchSemanticsNode().boundsInRoot

        press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithTag(EpisodeTrailTags.SEASON).assertIsFocused()
        assertTrue("the mark stays with the focus on a crumb", !shown(EpisodeTrailTags.HINT))
        // Its room is kept: the line does not move when the mark goes.
        assertEquals(line, compose.onNodeWithTag(EpisodeTrailTags.EPISODE).fetchSemanticsNode().boundsInRoot)

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue("no mark back on Play", shown(EpisodeTrailTags.HINT))
    }

    /** A show with a long title (the page's widest text) in Drive-in: every text is clear of the outdoor screen. */
    private fun clearOfThePicture() {
        NixieTheme.register(DriveInTheme)
        NixieTheme.use(NixieThemeId.DriveIn)
        show(model(DetailRoute(showId.toString()), showTitle = LONG_TITLE))

        val picture = compose.onNodeWithTag(NIXIE_SET_APART_PICTURE_TAG, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val hasText = SemanticsMatcher("has text") { SemanticsProperties.Text in it.config }
        val texts = compose.onAllNodes(hasText, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("the page's title is drawn", texts.any { LONG_TITLE in wordsOf(it) })
        val over = texts.filter { it.boundsInRoot.overlaps(picture) }
            .map { "'${wordsOf(it).take(40)}' ${it.boundsInRoot}" }
        assertTrue("laid over the outdoor screen at $picture: $over", over.isEmpty())
    }

    private fun wordsOf(node: SemanticsNode): String =
        node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()

    private companion object {
        /** The TV's 1920 dp grid, on which a theme stands its picture. */
        const val TV_GRID = "w1920dp-h1080dp-land-television-mdpi"

        /** 44 characters: wider than the page at the title's size, in any of the app's languages. */
        const val LONG_TITLE = "The Lighthouse Keepers of the Northern Shoals"

        /** 36 characters, an invented show: the longest name the trail's crumb writes in full. */
        const val LONG_SHOW = "The Lighthouse Keepers of the Shoals"
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }
}
