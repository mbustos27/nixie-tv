// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv

import android.app.Application
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.glacier_jellyfin.androidtv.core.designsystem.Accent
import io.github.glacier_jellyfin.androidtv.core.designsystem.ActionButton
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierBackground
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierIcons
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.core.designsystem.LocalAccent
import io.github.glacier_jellyfin.androidtv.core.designsystem.PillButton
import io.github.glacier_jellyfin.androidtv.ui.FilterChip
import io.github.mbustos27.nixie.tv.designsystem.NixiePrimary
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.designsystem.ThemePalettes
import io.github.mbustos27.nixie.tv.home.NixieRemoveSheet
import io.github.mbustos27.nixie.tv.theme.cinematic.CinematicTheme
import io.github.mbustos27.nixie.tv.theme.drivein.DriveInTheme
import io.github.mbustos27.nixie.tv.theme.editorial.EditorialTheme
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TV 1.4.2: the focus is the only shape filled with the accent. Play stayed filled in the accent's deep shade while
 * the focus was on a chip or a card, so a page showed two orange shapes. A primary button at rest is now the page's
 * ground washed with the accent, ruled in the accent, its words in the page's text color (NixiePrimary): held here in
 * every theme, palette and accent a profile can pick, in numbers and in the drawn pixels.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PrimaryRestTest(private val theme: NixieThemeId) {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun wear() {
        listOf(DriveInTheme, CinematicTheme, EditorialTheme).forEach(NixieTheme::register)
        NixieTheme.use(theme)
    }

    @After
    fun takeOff() {
        NixieTheme.pickPalette(theme, null)
        NixieTheme.forgetAccents()
        NixieTheme.use(NixieThemeId.Glacier)
    }

    @Test
    fun `at rest the words read, the fill is not the accent's, and the rule is`() {
        val problems = mutableListOf<String>()
        for (palette in checkNotNull(ThemePalettes.of(theme)).all) {
            NixieTheme.pickPalette(theme, palette.id)
            for (accent in Accent.entries) {
                val look = checkNotNull(NixiePrimary.rest(accent.main)) { "$theme has no primary look at rest" }
                val where = "$theme ${palette.id} ${accent.name}"
                val words = ratio(look.content, look.fill)
                if (words < TEXT_BAR) problems += "$where: the words read at %.2f:1 on the fill".format(words)
                // Not the accent's fill: the focused shape beside it must stand out as the one filled.
                val apart = ratio(look.fill, accent.main)
                if (apart < APART_BAR) problems += "$where: the fill is %.2f:1 from the accent".format(apart)
                // Still the main choice: its rule is the accent, readable as a shape against the page and the fill.
                val rule = min(ratio(look.border, GlacierColors.Void), ratio(look.border, look.fill))
                if (rule < SHAPE_BAR) problems += "$where: the rule reads at %.2f:1".format(rule)
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /**
     * The review of 1.4.2: with a wash under a turned-on button's (0.16 and 0.22 against 0.26) and the same rule, a
     * resting Play beside Favorite and Watched, both on, was the faintest of the three and read as one more of them.
     */
    @Test
    fun `at rest it is not taken for a button that is turned on - a stronger wash and a heavier rule`() {
        val problems = mutableListOf<String>()
        for (palette in checkNotNull(ThemePalettes.of(theme)).all) {
            NixieTheme.pickPalette(theme, palette.id)
            val tokens = NixieTheme.tokens
            if (tokens.primaryRestWash < NixiePrimary.ON_WASH + WASH_OVER_ON) {
                problems += "$theme ${palette.id}: the wash is ${tokens.primaryRestWash}, a turned-on button's " +
                    "${NixiePrimary.ON_WASH}"
            }
            for (accent in Accent.entries) {
                val look = checkNotNull(NixiePrimary.rest(accent.main))
                val where = "$theme ${palette.id} ${accent.name}"
                val on = NixiePrimary.onFill(tokens, accent.main)
                val apart = ratio(look.fill, on)
                if (apart < ON_APART_BAR) problems += "$where: %.2f:1 from a turned-on button's fill".format(apart)
                if (look.rule.value < NixiePrimary.ON_RULE_DP * RULE_TIMES) {
                    problems += "$where: the rule is ${look.rule}, a turned-on button's ${NixiePrimary.ON_RULE_DP} dp"
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun `Glacier's own look keeps its filled primary button`() {
        NixieTheme.use(NixieThemeId.Glacier)
        assertNull(NixiePrimary.rest(Accent.entries.first().main))
    }

    @Test
    fun `drawn with the focus on a chip, Play is not filled with the accent, and with the focus it is`() {
        var accent = Color.Unspecified
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    GlacierBackground {
                        accent = LocalAccent.current.main
                        Row(Modifier.padding(80.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            ActionButton(
                                onClick = {},
                                label = "Play S1 E3",
                                icon = GlacierIcons.Play,
                                primary = true,
                                modifier = Modifier.testTag(PLAY),
                            )
                            PillButton("Request", onClick = {}, primary = true, modifier = Modifier.testTag(PILL))
                            // Favorite on a title marked so: a button that is turned on
                            ActionButton(
                                onClick = {},
                                icon = GlacierIcons.HeartFilled,
                                on = true,
                                contentDescription = "Favorite",
                                modifier = Modifier.testTag(ON),
                            )
                            FilterChip("Season 1", active = false, onClick = {})
                        }
                    }
                }
            }
        }
        focus("Season 1")
        val rest = checkNotNull(NixiePrimary.rest(accent))
        val atRest = draw("rest")
        assertTrue("Play at rest is drawn ${atRest(PLAY)}, the accent $accent", !atRest(PLAY).near(accent))
        assertTrue("Play at rest is drawn ${atRest(PLAY)}, not ${rest.fill}", atRest(PLAY).near(rest.fill))
        assertTrue("the pill at rest is drawn ${atRest(PILL)}", atRest(PILL).near(rest.fill))
        // Beside a button that is turned on (the review of 1.4.2): Play's fill is a clear step from it, and its rule
        // is twice as wide, measured in the drawn pixels.
        val apart = ratio(atRest(PLAY), atRest(ON))
        assertTrue(
            "Play at rest ${atRest(PLAY)} is %.2f:1 from the turned-on button ${atRest(ON)}".format(apart),
            apart >= ON_APART_BAR,
        )
        val playRule = ruleWidth("rest", PLAY, accent)
        val onRule = ruleWidth("rest", ON, accent)
        assertTrue(
            "Play's rule is $playRule px, the turned-on button's $onRule px",
            onRule > 0 && playRule >= onRule * RULE_TIMES,
        )

        focus("Play S1 E3")
        val focused = draw("focused")
        assertTrue("Play with the focus is drawn ${focused(PLAY)}, not the accent $accent", focused(PLAY).near(accent))
        assertTrue("the pill beside it is drawn ${focused(PILL)}", focused(PILL).near(rest.fill))
    }

    private fun focus(text: String) {
        compose.mainClock.advanceTimeBy(FRAME_MS)
        compose.onNodeWithText(text).requestFocus()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.waitForIdle()
    }

    /** Draws the screen; the result gives the fill of the button tagged so: a pixel just inside its left edge. */
    private fun draw(name: String): (String) -> Color {
        val file = File("build/outputs/roborazzi/${theme.name}/primary-$name.png")
        compose.onRoot().captureRoboImage(file.path)
        val drawn = checkNotNull(BitmapFactory.decodeFile(file.path)) { "$file was not drawn" }
        return { tag ->
            val at = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            Color(drawn.getPixel((at.left + INSET).toInt(), at.center.y.toInt()))
        }
    }

    /** The width in pixels of the accent rule at the left edge of the button tagged [tag], in the picture [name]. */
    private fun ruleWidth(
        name: String,
        tag: String,
        accent: Color,
    ): Int {
        val drawn = checkNotNull(BitmapFactory.decodeFile("build/outputs/roborazzi/${theme.name}/primary-$name.png"))
        val at = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val y = at.center.y.toInt()
        val from = at.left.toInt() - 2
        return (from until from + RULE_SCAN).count { x -> Color(drawn.getPixel(x, y)).near(accent) }
    }

    /**
     * The review of 1.4.2: that Remove is not filled was held only by the gate's pixel check on the emulator. Here the
     * card's menu is drawn: with the focus on Cancel, Remove is drawn as Details is, neither in the accent nor as a
     * primary button at rest, and Cancel alone has the accent's fill.
     */
    @Test
    fun `in the card's menu Remove is drawn as Details is, and only the focused Cancel has the accent's fill`() {
        var accent = Color.Unspecified
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    GlacierBackground {
                        accent = LocalAccent.current.main
                        NixieRemoveSheet("Harbor Lights", onRemove = {}, onCancel = {}, onDetails = {})
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.waitForIdle()
        compose.onNodeWithText("Cancel").assertIsFocused()
        val file = File("build/outputs/roborazzi/${theme.name}/primary-menu.png")
        compose.onRoot().captureRoboImage(file.path)
        val drawn = checkNotNull(BitmapFactory.decodeFile(file.path)) { "$file was not drawn" }
        val fill = { words: String ->
            val at = compose.onNodeWithText(words).fetchSemanticsNode().boundsInRoot
            Color(drawn.getPixel((at.left + INSET).toInt(), at.center.y.toInt()))
        }
        val rest = checkNotNull(NixiePrimary.rest(accent))
        assertTrue("Cancel, focused, is drawn ${fill("Cancel")}, the accent $accent", fill("Cancel").near(accent))
        assertTrue("Remove is drawn ${fill("Remove")}, the accent's fill", !fill("Remove").near(accent))
        assertTrue("Remove is drawn ${fill("Remove")}, a primary button's fill", !fill("Remove").near(rest.fill))
        assertTrue(
            "Remove is drawn ${fill("Remove")}, Details ${fill("Details")}",
            fill("Remove").near(fill("Details")),
        )
    }

    private fun Color.near(other: Color): Boolean =
        abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue) < NEAR

    private fun ratio(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }

    companion object {
        private const val PLAY = "play"
        private const val PILL = "pill"
        private const val ON = "on"
        private const val RULE_SCAN = 24
        private const val TEXT_BAR = 4.5f
        private const val SHAPE_BAR = 3f
        private const val APART_BAR = 3f

        /** Against a turned-on button: the wash this much over its own, the fills this far apart, the rule twice. */
        private const val WASH_OVER_ON = 0.1f
        private const val ON_APART_BAR = 1.25f
        private const val RULE_TIMES = 2

        /** Inside the rule (4 dp at this density is 8 px). */
        private const val INSET = 16
        private const val NEAR = 0.06f
        private const val FRAME_MS = 32L
        private const val SETTLE_MS = 600L

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes(): List<Array<Any>> =
            listOf(NixieThemeId.DriveIn, NixieThemeId.Cinematic, NixieThemeId.Editorial).map { arrayOf<Any>(it) }
    }
}
