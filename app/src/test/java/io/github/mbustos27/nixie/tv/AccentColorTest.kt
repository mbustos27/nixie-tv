// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv

import android.app.Application
import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.test.core.app.ApplicationProvider
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.designsystem.Accent
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.mbustos27.nixie.tv.designsystem.NavEntryLook
import io.github.mbustos27.nixie.tv.designsystem.NixieAccent
import io.github.mbustos27.nixie.tv.designsystem.NixieContrast
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.designsystem.asAccentText
import io.github.mbustos27.nixie.tv.designsystem.textGrounds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.3's accent colour (with desktop 1.13): Settings > Appearance's choices, a pick kept per theme across a
 * restart and worn at once, and every TV theme readable with every pick: text on the accent at 4.5:1, the focus frame
 * and the chosen marks at 3:1 against what is around them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AccentColorTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val problems = mutableListOf<String>()

    @Before
    fun install() = NixieThemes.install(context)

    @After
    fun takeOff() {
        NixieTheme.forgetAccents()
        NixieTheme.use(NixieThemeId.Glacier)
    }

    /** Desktop 1.13's brand order: Nixie (the default), the theme's own, then the seven swatches. */
    @Test
    fun thePickerOffersNixieFirstThenTheThemesOwnThenDesktopsSeven() {
        assertEquals(
            listOf(
                NixieAccent.Nixie, null, NixieAccent.Red, NixieAccent.Amber, NixieAccent.Green, NixieAccent.Teal,
                NixieAccent.Blue, NixieAccent.Violet, NixieAccent.Pink,
            ),
            NixieThemes.accentChoices,
        )
        val names = NixieThemes.accentChoices.map { context.getString(NixieThemes.accentLabelOf(it)) }
        assertEquals(
            listOf("Nixie (default)", "Theme's own", "Red", "Amber", "Green", "Teal", "Blue", "Violet", "Pink"),
            names,
        )
        assertEquals("Accent color", context.getString(R.string.settings_accent))
    }

    /** Nothing saved: every theme wears Nixie, the picker shows it chosen; Glacier's look keeps its own nine. */
    @Test
    fun aFirstStartWearsNixieInEveryTheme() {
        for (id in THEMES) {
            NixieThemes.choose(context, id)
            assertEquals("$id", NixieAccent.Nixie, NixieTheme.pickedAccent)
            assertEquals("$id: the fill", NixieAccent.Nixie.main, Accent.Crevasse.main)
            assertEquals("$id: black on Nixie", Color.Black, GlacierColors.OnAccent)
            assertEquals("$id: the picker's choice", 0, NixieThemes.accentChoices.indexOf(NixieTheme.pickedAccent))
        }
        NixieThemes.choose(context, NixieThemeId.Glacier)
        assertNull(NixieTheme.pickedAccent)
        assertEquals(Accent.Crevasse.swatchMain, Accent.Crevasse.main)
    }

    /** A test build's "Orange" (TV 1.3 before the brand) reads as Nixie; other picks and the theme's own are kept. */
    @Test
    fun aSavedOrangeBecomesNixieAndOtherPicksStay() {
        context.getSharedPreferences("nixie", Context.MODE_PRIVATE).edit()
            .putString("accent.DriveIn", "Orange")
            .putString("accent.Cinematic", "Teal")
            .putString("accent.Editorial", "ThemeOwn")
            .apply()
        restart()
        assertEquals(NixieAccent.Nixie, NixieTheme.pickedAccent(NixieThemeId.DriveIn))
        assertEquals(NixieAccent.Teal, NixieTheme.pickedAccent(NixieThemeId.Cinematic))
        assertNull(NixieTheme.pickedAccent(NixieThemeId.Editorial))
    }

    /** TV 1.3 review: a kept accent that is not text (a damaged or hand-edited file) never stops the start. */
    @Test
    fun aSavedAccentThatIsNotTextStartsOnNixie() {
        context.getSharedPreferences("nixie", Context.MODE_PRIVATE).edit()
            .putInt("accent.DriveIn", 3)
            .putBoolean("accent.Cinematic", true)
            .putString("accent.Editorial", "Teal")
            .apply()
        restart()
        assertEquals(NixieAccent.Nixie, NixieTheme.pickedAccent(NixieThemeId.DriveIn))
        assertEquals(NixieAccent.Nixie, NixieTheme.pickedAccent(NixieThemeId.Cinematic))
        assertEquals("the others are read", NixieAccent.Teal, NixieTheme.pickedAccent(NixieThemeId.Editorial))
        val kept = context.getSharedPreferences("nixie", Context.MODE_PRIVATE).getInt("accent.DriveIn", 0)
        assertEquals("reading never writes", 3, kept)
    }

    @Test
    fun eachThemeKeepsItsPickAcrossARestart() {
        NixieThemes.choose(context, NixieThemeId.DriveIn)
        NixieThemes.chooseAccent(context, NixieAccent.Red)
        assertEquals("worn at once", NixieAccent.Red.main, Accent.Crevasse.main)
        NixieThemes.choose(context, NixieThemeId.Cinematic)
        assertEquals("Cinematic starts on Nixie", NixieAccent.Nixie, NixieTheme.pickedAccent)
        NixieThemes.chooseAccent(context, NixieAccent.Blue)
        NixieThemes.choose(context, NixieThemeId.Editorial)
        NixieThemes.chooseAccent(context, null)
        assertEquals("Editorial's own pink", NixieTheme.tokens.accentMain, Accent.Crevasse.main)

        restart()
        assertEquals(NixieThemeId.Editorial, NixieTheme.current.id)
        assertNull("the theme's own is kept, not the default", NixieTheme.pickedAccent)
        assertEquals(NixieAccent.Red, NixieTheme.pickedAccent(NixieThemeId.DriveIn))
        assertEquals(NixieAccent.Blue, NixieTheme.pickedAccent(NixieThemeId.Cinematic))
        NixieThemes.choose(context, NixieThemeId.Cinematic)
        assertEquals(NixieAccent.Blue.main, Accent.Crevasse.main)
        assertEquals("white on Blue", Color.White, GlacierColors.OnAccent)

        NixieThemes.chooseAccent(context, null)
        assertEquals("Theme's own again", NixieTheme.tokens.accentMain, Accent.Crevasse.main)
        NixieThemes.choose(context, NixieThemeId.DriveIn)
        NixieThemes.chooseAccent(context, NixieAccent.Nixie)
        restart()
        assertNull(NixieTheme.pickedAccent(NixieThemeId.Cinematic))
        assertEquals(NixieAccent.Nixie, NixieTheme.pickedAccent(NixieThemeId.DriveIn))
    }

    /** "Theme's own" looks as every theme did before TV 1.3: Glacier's ink on the theme's own accent. */
    @Test
    fun theThemesOwnChangesNothing() {
        for (id in THEMES) {
            NixieThemes.choose(context, id)
            NixieThemes.chooseAccent(context, null)
            assertEquals(GlacierColors.Void, GlacierColors.OnAccent)
            assertEquals(GlacierColors.Void, GlacierColors.OnAccentTint)
            assertEquals(NixieTheme.tokens.accentMain, Accent.Crevasse.main)
            assertEquals(NixieTheme.tokens.accentDeep, Accent.Crevasse.deep)
        }
    }

    @Test
    fun everyThemeReadsWithEveryPick() {
        for (id in THEMES) {
            NixieThemes.choose(context, id)
            for (accent in NixieThemes.accentChoices) {
                NixieThemes.chooseAccent(context, accent)
                val name = "$id/${accent?.name ?: "own"}"
                val main = Accent.Crevasse.main
                val deep = Accent.Crevasse.deep
                text(name, "button text on the accent", GlacierColors.OnAccent, main)
                text(name, "primary button text on the deep shade", GlacierColors.OnAccent, deep)
                // A badge's plate on a picked accent leans away from the ink. The themes' own keep Glacier's plate,
                // which leans towards it (about 4.0 to 4.2:1 on their deep shades, as before TV 1.3).
                if (accent != null) {
                    text(name, "a badge on a focused button", GlacierColors.OnAccent, plate(main))
                    text(name, "a badge on a primary button", GlacierColors.OnAccent, plate(deep))
                }
                looks(name)
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /**
     * The focus frame shows on the theme's page with every pick: the theme's inner rule, and its glow in the accent;
     * the accent's marks (the chosen underline, progress, the seek bar) on the page too.
     */
    @Test
    fun theFocusFrameShowsOnEveryThemesPageWithEveryPick() {
        for (id in THEMES) {
            NixieThemes.choose(context, id)
            for (accent in NixieThemes.accentChoices) {
                NixieThemes.chooseAccent(context, accent)
                val name = "$id/${accent?.name ?: "own"}"
                val look = checkNotNull(NixieTheme.tokens.focus) { "$id has a focus frame" }
                val pages = listOf(GlacierColors.Void, NixieTheme.tokens.ground.takeOrElse { GlacierColors.Void })
                for (page in pages) {
                    mark(name, "the focus frame's inner rule", look.inner, page)
                    mark(name, "the focus glow", NixieTheme.accent(look.outer), page)
                    mark(name, "the accent on the page", Accent.Crevasse.main, page)
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /**
     * Text in a picked accent (a focused card's title, the chosen swatch's name) reads at 4.5:1 on each theme's page,
     * raised sheets and glass cards, Blue and Violet included (as swatches 3.6 to 3.8:1 there), while fills, rings and
     * bars keep the exact swatch. With no pick the theme's own text colour stays.
     */
    @Test
    fun accentTextReadsOnEveryThemesPageAndFillsKeepTheSwatch() {
        for (id in THEMES) {
            NixieThemes.choose(context, id)
            NixieThemes.chooseAccent(context, null)
            val own = NixieTheme.tokens.accentMain
            assertEquals("$id's own text colour stays", own, own.asAccentText())
            for (accent in NixieAccent.entries) {
                NixieThemes.chooseAccent(context, accent)
                val name = "$id/${accent.name}"
                val words = Accent.Crevasse.main.asAccentText()
                for (page in NixieTheme.tokens.textGrounds()) {
                    text(name, "accent text on the page", words, page)
                }
                assertEquals("$name: the fill keeps the swatch", accent.main, Accent.Crevasse.main)
                assertEquals("$name: the glow keeps the swatch", accent.main, NixieTheme.accent(own))
            }
            for (accent in listOf(NixieAccent.Blue, NixieAccent.Violet)) {
                NixieThemes.chooseAccent(context, accent)
                val words = NixieTheme.accentText(own)
                assertTrue(
                    "$id/${accent.name} was below 4.5:1 and is lightened, not swapped",
                    words != accent.main && words.luminance() > accent.main.luminance(),
                )
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /** The theme's own labels for the top bar, chips and the A–Z rail: text on fill, and the chosen mark. */
    private fun looks(name: String) {
        val slots = NixieTheme.slots
        for (focused in listOf(false, true)) {
            for (on in listOf(false, true)) {
                slots.topBarEntry?.let { look(name, "top-bar entry ($focused, $on)", it(focused, on)) }
                slots.browse.chip?.let { look(name, "chip ($focused, $on)", it(focused, on)) }
                slots.browse.letterRail?.let { look(name, "letter ($focused, $on)", it(focused, on, true)) }
            }
        }
    }

    private fun look(
        name: String,
        what: String,
        look: NavEntryLook,
    ) {
        val fill = look.background.compositeOver(GlacierColors.Void)
        text(name, what, look.foreground, fill)
        if (look.underline != Color.Unspecified) mark(name, "$what's underline", look.underline, fill)
    }

    private fun plate(fill: Color) = GlacierColors.OnAccentTint.copy(alpha = 0.12f).compositeOver(fill)

    private fun text(
        name: String,
        what: String,
        ink: Color,
        on: Color,
    ) = check(name, what, ink, on, NixieContrast.TEXT)

    private fun mark(
        name: String,
        what: String,
        mark: Color,
        on: Color,
    ) = check(name, what, mark, on, NixieContrast.NON_TEXT)

    private fun check(
        name: String,
        what: String,
        a: Color,
        b: Color,
        floor: Float,
    ) {
        val ratio = NixieContrast.ratio(a, b)
        if (ratio < floor) problems += "$name: $what %.2f:1".format(ratio)
    }

    /** As at the next start: the picks forgotten in memory, then read back from the device. */
    private fun restart() {
        NixieThemeId.entries.forEach { NixieTheme.pickAccent(it, NixieAccent.Pink) }
        NixieTheme.use(NixieThemeId.Glacier)
        NixieThemes.install(context)
    }

    private companion object {
        val THEMES = listOf(NixieThemeId.DriveIn, NixieThemeId.Cinematic, NixieThemeId.Editorial)
    }
}
