// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.playback.MediaSegment
import io.github.glacier_jellyfin.androidtv.core.data.playback.SegmentKind
import io.github.glacier_jellyfin.androidtv.core.designsystem.ActionButton
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierBackground
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierIcons
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.detail.Crumb
import io.github.glacier_jellyfin.androidtv.detail.Overview
import io.github.glacier_jellyfin.androidtv.detail.SeenButton
import io.github.glacier_jellyfin.androidtv.detail.Title
import io.github.glacier_jellyfin.androidtv.player.OsdButton
import io.github.glacier_jellyfin.androidtv.player.PlayerOsd
import io.github.glacier_jellyfin.androidtv.player.PlayerProgress
import io.github.glacier_jellyfin.androidtv.player.PlayerUiState
import io.github.glacier_jellyfin.androidtv.player.SkipButton
import io.github.glacier_jellyfin.androidtv.player.UpNextCard
import io.github.glacier_jellyfin.androidtv.player.UpNextCountdown
import io.github.glacier_jellyfin.androidtv.ui.FactsRow
import io.github.glacier_jellyfin.androidtv.ui.ImagePageGround
import io.github.glacier_jellyfin.androidtv.ui.PageEdge
import io.github.mbustos27.nixie.tv.designsystem.LocalNixieHeroRoom
import io.github.mbustos27.nixie.tv.designsystem.NIXIE_SET_APART_PICTURE_TAG
import io.github.mbustos27.nixie.tv.designsystem.NIXIE_STILL_RUNTIME_TAG
import io.github.mbustos27.nixie.tv.designsystem.NixieHeroRoom
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.designsystem.ThemePalettes
import io.github.mbustos27.nixie.tv.designsystem.nixiePlayArea
import io.github.mbustos27.nixie.tv.detail.EpisodeTrail
import io.github.mbustos27.nixie.tv.detail.EpisodeTrailLine
import io.github.mbustos27.nixie.tv.detail.rememberEpisodeTrailFocus
import io.github.mbustos27.nixie.tv.home.NixieHeroInfo
import io.github.mbustos27.nixie.tv.home.NixieRemoveSheet
import io.github.mbustos27.nixie.tv.theme.cinematic.CinematicTheme
import io.github.mbustos27.nixie.tv.theme.drivein.DriveInTheme
import io.github.mbustos27.nixie.tv.theme.editorial.EditorialTheme
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TV 1.4.2, text over pictures, measured: every text of the pages that lay words over a picture is drawn over a white
 * picture and over a black one, in each theme and each of its four palettes, and its contrast is read from the drawn
 * pixels: the text's own color against the ground right around its letters. Small text holds 4.5:1, large text
 * (24 sp, or 18.66 sp bold) 3:1. No text may lie over a picture a theme sets apart (Drive-in's outdoor screen,
 * Editorial's plate), and on Home that picture ends above the first row. The pages: Home's top block, a movie's or
 * show's page, an episode's page with its trail, an episode's still with its length, the card's menu, the player's
 * controls with Skip and Up next. German and Spanish are drawn once each (the theme's own palette, the white picture)
 * with a 44-character title, for the fit. Images: `app\build\outputs\roborazzi\over-pictures\<theme>\`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TextOverPicturesTest(private val theme: NixieThemeId, private val language: String) {

    @get:Rule
    val compose = createComposeRule()

    private var picture by mutableStateOf(Color.White)
    private val problems = mutableListOf<String>()
    private val lowest = mutableMapOf<String, Float>()

    @Before
    fun wear() {
        RuntimeEnvironment.setQualifiers("+$language")
        listOf(DriveInTheme, CinematicTheme, EditorialTheme).forEach(NixieTheme::register)
        NixieTheme.use(theme)
    }

    @After
    fun takeOff() {
        NixieTheme.pickPalette(theme, null)
        NixieTheme.use(NixieThemeId.Glacier)
    }

    @Test
    fun homeTop() = sweep("home") {
        Box(Modifier.fillMaxSize().background(ImagePageGround)) {
            Box(Modifier.fillMaxWidth().height(HERO.dp).clipToBounds()) {
                CompositionLocalProvider(LocalNixieHeroRoom provides NixieHeroRoom(ROWS_TOP)) {
                    NixieTheme.slots.heroBackdrop?.invoke(this, "picture") { _, m -> Box(m.background(picture)) }
                }
                NixieTheme.slots.heroFade?.let { fade -> Canvas(Modifier.matchParentSize()) { fade() } }
            }
            Box(Modifier.fillMaxWidth().height(ROWS_TOP.dp).padding(top = TOP_BAR.dp)) {
                NixieHeroInfo(
                    episode(3).copy(title = LONG_TITLE, parentTitle = LONG_TITLE),
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = PageEdge.dp, end = PageEdge.dp, bottom = 4.dp),
                )
            }
        }
    }

    @Test
    fun moviePage() = sweep("movie") {
        val textEnd = NixieTheme.slots.item.textEnd?.invoke(BACKDROP)
        Box(Modifier.fillMaxSize().background(ImagePageGround)) {
            Backdrop(BACKDROP, episode = false)
            Column(
                Modifier
                    .padding(start = PageEdge.dp, top = 130.dp)
                    .widthIn(max = ((textEnd ?: (SCREEN_WIDTH - PageEdge)) - PageEdge).dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                val item = sample(LONG_TITLE)
                Crumb(stringResource(R.string.library_movies))
                Title(item.title, size = 84, maxWidth = textEnd?.let { it - PageEdge } ?: 1180)
                FactsRow(item, listOf("2026", "1 h 58 min", "Drama"), tech = "4K · HDR10")
                Overview(item.overview.orEmpty(), maxWidth = 900)
                Buttons()
            }
        }
    }

    @Test
    fun episodePage() = sweep("episode") {
        val item = episode(3).copy(title = LONG_TITLE, parentTitle = LONG_TITLE)
        Box(Modifier.fillMaxSize().background(ImagePageGround)) {
            Backdrop(BACKDROP_EPISODE, episode = true)
            Column(
                Modifier.padding(start = PageEdge.dp, end = PageEdge.dp, top = 126.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                EpisodeTrailLine(
                    EpisodeTrail.of(item.copy(seriesId = UUID.nameUUIDFromBytes("show".toByteArray()))),
                    onOpen = {},
                    focus = rememberEpisodeTrailFocus(),
                )
                Title(item.title, size = 64, maxWidth = 1000)
                FactsRow(item, listOf("42 min"), tech = "4K · HDR10", size = 19)
                Buttons()
            }
        }
    }

    @Test
    fun episodeStill() = sweep("still") {
        Box(Modifier.fillMaxSize().background(ImagePageGround), contentAlignment = Alignment.Center) {
            Box(Modifier.size(STILL_WIDTH.dp, STILL_HEIGHT.dp)) {
                val still = NixieTheme.slots.item.episodeStill
                checkNotNull(still) { "$theme has no episode still of its own" }
                still("picture", 3, 42, null, false, false, false) { _, m -> Box(m.background(picture)) }
            }
        }
    }

    @Test
    fun cardMenu() = sweep("card-menu") {
        Box(Modifier.fillMaxSize().background(picture)) {
            NixieRemoveSheet(
                title = LONG_TITLE,
                onRemove = {},
                onCancel = {},
                onDetails = {},
                onGoSeason = {},
                onGoShow = {},
                goSeasonNumber = 1,
            )
        }
    }

    @Test
    fun player() = sweep("player") {
        Box(Modifier.fillMaxSize().background(picture)) {
            val intro = MediaSegment(SegmentKind.Intro, INTRO_START_MS, INTRO_END_MS)
            PlayerOsd(
                state = PlayerUiState(loading = false, playing = true, segments = listOf(intro)),
                progress = PlayerProgress(positionMs = POSITION_MS, durationMs = LENGTH_MS, bufferedMs = BUFFERED_MS),
                scrubMs = null,
                seekFocus = remember { FocusRequester() },
                playFocus = remember { FocusRequester() },
                buttonFocus = remember { OsdButton.entries.associateWith { FocusRequester() } },
                onPlayFocused = {},
                onScrub = {},
                onCommitScrub = {},
                onTogglePlay = {},
                onSeekBy = {},
                onOpen = {},
                onPrevious = {},
                onNext = {},
            )
            SkipButton(
                segment = intro,
                positionMs = INTRO_START_MS + (INTRO_END_MS - INTRO_START_MS) / 2,
                playing = false,
                onClick = {},
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 80.dp, bottom = 330.dp),
            )
            UpNextCard(
                next = episode(4).copy(title = LONG_TITLE),
                countdown = UpNextCountdown(remainingMs = 12_000, leadMs = 20_000),
                playing = false,
                playFocus = remember { FocusRequester() },
                onPlay = {},
                onDismiss = {},
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 80.dp, top = 140.dp),
            )
        }
    }

    /** A theme's item backdrop as the page draws it (DetailBackdrop), its picture a flat [picture]. */
    @Composable
    private fun BoxScope.Backdrop(height: Int, episode: Boolean) {
        Box(Modifier.fillMaxWidth().height(height.dp).clipToBounds()) {
            val slot = NixieTheme.slots.item.episodeBackdrop.takeIf { episode } ?: NixieTheme.slots.item.backdrop
            checkNotNull(slot) { "$theme has no item backdrop of its own" }
            slot("picture", height) { _, m -> Box(m.background(picture)) }
        }
    }

    /** The page's buttons, none focused: Play at rest, the watched mark, a plain one. */
    @Composable
    private fun Buttons() {
        Row(
            Modifier.padding(top = 10.dp).nixiePlayArea(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ActionButton(
                onClick = {},
                label = stringResource(R.string.hero_resume_episode, 1, 3),
                icon = GlacierIcons.Play,
                primary = true,
            )
            SeenButton(played = false, onClick = {})
            ActionButton(onClick = {}, label = stringResource(R.string.nixie_go_to_show))
        }
    }

    /**
     * Draws [content] and measures it: in English over a white and a black picture in each of the theme's palettes,
     * in the other languages once (the fit).
     */
    private fun sweep(name: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme { GlacierBackground { content() } }
            }
        }
        val palettes = checkNotNull(ThemePalettes.of(theme)) { "$theme has no palettes" }.all
        val cases = if (language == "en") {
            palettes.flatMap { palette -> listOf(Color.White, Color.Black).map { palette to it } }
        } else {
            listOf(palettes.first() to Color.White)
        }
        for ((palette, color) in cases) {
            NixieTheme.pickPalette(theme, palette.id)
            picture = color
            repeat(SETTLE_FRAMES) {
                compose.mainClock.advanceTimeBy(FRAME_MS)
                compose.waitForIdle()
            }
            val case = "$name-${palette.id}-${if (color == Color.White) "light" else "dark"}" +
                if (language == "en") "" else "-$language"
            val file = File("build/outputs/roborazzi/over-pictures/${theme.name}/$case.png")
            compose.onRoot().captureRoboImage(file.path)
            val drawn = checkNotNull(BitmapFactory.decodeFile(file.path)) { "$file was not drawn" }
            measure("$theme $case", drawn)
        }
        File("build/outputs/roborazzi/over-pictures/${theme.name}").mkdirs()
        File("build/outputs/roborazzi/over-pictures/${theme.name}/$name-$language-lowest.txt")
            .writeText(lowest.entries.sortedBy { it.value }.joinToString("\n") { "%.2f  %s".format(it.value, it.key) })
        assertTrue(
            "${problems.size} under the bar or over a picture:\n" + problems.take(MAX_LISTED).joinToString("\n"),
            problems.isEmpty(),
        )
    }

    private fun measure(case: String, drawn: Bitmap) {
        val pictures = compose.onAllNodesWithTag(NIXIE_SET_APART_PICTURE_TAG, useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.boundsInRoot }
        if (case.contains(" home-")) {
            // Home's picture set apart ends above the first row, and under the top bar.
            pictures.filter { it.bottom > ROWS_TOP || it.top < TOP_BAR }
                .forEach { problems += "$case: the picture at $it reaches the rows at $ROWS_TOP or the bar" }
        }
        val hasText = SemanticsMatcher("has text") { it.config.contains(SemanticsProperties.Text) }
        compose.onAllNodes(hasText, useUnmergedTree = true).fetchSemanticsNodes()
            .forEach { measureText(case, drawn, it, pictures) }
        // A text with no words for a screen reader (Editorial's length on a still): its drawn pixels alone.
        compose.onAllNodesWithTag(NIXIE_STILL_RUNTIME_TAG, useUnmergedTree = true).fetchSemanticsNodes()
            .filter { !it.config.contains(SemanticsProperties.Text) }
            .mapNotNull { drawnContrast(drawn, it.boundsInRoot) }
            .forEach { note(case, "the still's length", it, SMALL_BAR) }
    }

    /** One text: not over a picture set apart, and read against the ground around its letters. */
    private fun measureText(
        case: String,
        drawn: Bitmap,
        node: SemanticsNode,
        pictures: List<Rect>,
    ) {
        val words = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        val layout = layouts.firstOrNull()?.takeIf { words.isNotBlank() } ?: return
        val box = glyphBox(node, layout.size.width, layout.size.height) ?: return
        pictures.firstOrNull { it.overlaps(box) }
            ?.let { problems += "$case: '${words.take(WORDS)}' at $box lies over the picture at $it" }
        val style = layout.layoutInput.style
        val ratio = style.color.takeIf { it.isSpecified }?.let { contrast(drawn, box, it) } ?: return
        val bold = (style.fontWeight ?: FontWeight.Normal) >= FontWeight.Bold
        val large = style.fontSize.value >= LARGE_SP || (bold && style.fontSize.value >= LARGE_BOLD_SP)
        note(case, words, ratio, if (large) LARGE_BAR else SMALL_BAR)
    }

    private fun note(
        case: String,
        words: String,
        ratio: Float,
        bar: Float,
    ) {
        val key = "${case.substringBefore('-')} | ${words.take(WORDS)}"
        lowest[key] = min(lowest[key] ?: Float.MAX_VALUE, ratio)
        if (ratio < bar) problems += "$case: '${words.take(WORDS)}' reads at %.2f:1, under %.1f:1".format(ratio, bar)
    }

    /** Where the letters are: the text's own box, centered in its node (a node also holds its paddings). */
    private fun glyphBox(
        node: SemanticsNode,
        width: Int,
        height: Int,
    ): Rect? {
        val at = node.positionInRoot
        val left = at.x + (node.size.width - width) / 2f
        val top = at.y + (node.size.height - height) / 2f
        val box = Rect(left, top, left + width, top + height)
        // Scrolled or clipped away: not on screen as a whole.
        val seen = node.boundsInRoot
        return box.takeIf { seen.width >= width - 1 && seen.height >= height - 1 && width > 2 && height > 4 }
    }

    /**
     * [color]'s contrast against the ground around the letters in [box]: the box's two top and two bottom pixel rows
     * (the room over capitals and under descenders), leaving out pixels the letters reach; of those the lighter
     * quarter for light text and the darker quarter for dark text (the worse end of a ground that changes).
     */
    private fun contrast(
        drawn: Bitmap,
        box: Rect,
        color: Color,
    ): Float? {
        val ground = groundOf(drawn, box) { it.near(color) } ?: return null
        val lightText = color.luminance() > ground.sortedBy { it.luminance() }[ground.size / 2].luminance()
        val sorted = ground.sortedBy { it.luminance() }
        val worst = if (lightText) sorted[(sorted.size * 3) / 4] else sorted[sorted.size / 4]
        return ratio(color.compositeOver(worst), worst)
    }

    /** With no color to go by: the pixel farthest in lightness from the ground's middle, against that middle. */
    private fun drawnContrast(drawn: Bitmap, bounds: Rect): Float? {
        val ground = groundOf(drawn, bounds) { false } ?: return null
        val middle = ground.sortedBy { it.luminance() }[ground.size / 2]
        var best = 1f
        for (y in max(0, bounds.top.toInt()) until min(drawn.height, bounds.bottom.toInt())) {
            for (x in max(0, bounds.left.toInt()) until min(drawn.width, bounds.right.toInt())) {
                best = max(best, ratio(Color(drawn.getPixel(x, y)), middle))
            }
        }
        return best
    }

    private fun groundOf(
        drawn: Bitmap,
        box: Rect,
        skip: (Color) -> Boolean,
    ): List<Color>? {
        val left = max(0, box.left.toInt())
        val right = min(drawn.width, box.right.toInt())
        val top = max(0, box.top.toInt())
        val bottom = min(drawn.height, box.bottom.toInt())
        if (right - left < 2 || bottom - top < GROUND_ROWS * 2) return null
        val rows = (top until top + GROUND_ROWS) + (bottom - GROUND_ROWS until bottom)
        return rows.flatMap { y -> (left until right).map { x -> Color(drawn.getPixel(x, y)) } }
            .filterNot(skip).takeIf { it.size >= MIN_GROUND }
    }

    private fun Color.near(other: Color): Boolean =
        abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue) < NEAR

    private fun ratio(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }

    private fun sample(title: String, kind: ItemKind = ItemKind.Movie) = MediaItem(
        id = UUID.nameUUIDFromBytes(title.toByteArray()),
        kind = kind,
        title = title,
        sortName = title.lowercase(),
        year = 2026,
        communityRating = 7.8f,
        officialRating = "PG-13",
        runtimeMinutes = 118,
        genres = listOf("Drama"),
        overview = "A night at the last drive-in on the old road, where the screen lights up the desert one more " +
            "time and the keepers of the northern shoals come down to see it.",
        parentTitle = null,
        seasonNumber = null,
        episodeNumber = null,
        progress = null,
        remainingMinutes = null,
        unwatchedCount = null,
        isFavorite = false,
        played = false,
        childCount = null,
        quality = null,
        posterUrl = null,
        thumbUrl = null,
        backdropUrl = null,
    )

    private fun episode(number: Int) = sample("Night Shift $number", kind = ItemKind.Episode).copy(
        seasonNumber = 1,
        episodeNumber = number,
        runtimeMinutes = 42,
        parentTitle = "Desert Lights",
    )

    companion object {
        /** 44 characters, as the longest title the owner's walk met. */
        private const val LONG_TITLE = "The Lighthouse Keepers of the Northern Shoals"
        private const val SCREEN_WIDTH = 1920
        private const val HERO = 680
        private const val ROWS_TOP = 345
        private const val TOP_BAR = 112
        private const val BACKDROP = 760
        private const val BACKDROP_EPISODE = 640
        private const val STILL_WIDTH = 400
        private const val STILL_HEIGHT = 225
        private const val INTRO_START_MS = 60_000L
        private const val INTRO_END_MS = 150_000L
        private const val LENGTH_MS = 5_700_000L
        private const val POSITION_MS = 1_234_000L
        private const val BUFFERED_MS = 1_800_000L
        private const val FRAME_MS = 100L
        private const val SETTLE_FRAMES = 8
        private const val SMALL_BAR = 4.5f
        private const val LARGE_BAR = 3f
        private const val LARGE_SP = 24f
        private const val LARGE_BOLD_SP = 18.66f
        private const val GROUND_ROWS = 2
        private const val MIN_GROUND = 8
        private const val NEAR = 0.24f
        private const val WORDS = 36
        private const val MAX_LISTED = 40

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} in {1}")
        fun cases(): List<Array<Any>> =
            listOf(NixieThemeId.DriveIn, NixieThemeId.Cinematic, NixieThemeId.Editorial).flatMap { theme ->
                listOf("en", "de", "es").map { arrayOf<Any>(theme, it) }
            }
    }
}
