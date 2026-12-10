// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.designsystem.Accent
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierBackground
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.settings.Swatch
import io.github.glacier_jellyfin.androidtv.settings.SwatchPicker
import io.github.mbustos27.nixie.tv.designsystem.NavEntryLook
import io.github.mbustos27.nixie.tv.designsystem.NixieAccent
import io.github.mbustos27.nixie.tv.designsystem.NixieContrast
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.designsystem.ThemePalettes
import io.github.mbustos27.nixie.tv.designsystem.textGrounds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TV 1.3's palettes (with desktop 1.14): Settings > Appearance > Palette offers each theme's four (its own first), a
 * pick is kept per theme as `Palette<theme>` across a restart and worn at once, nothing kept (or anything this build
 * doesn't know) is the theme's own, the D-pad moves along the chips without picking and OK picks, and every theme is
 * readable in every palette with every accent.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PaletteTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences("nixie", Context.MODE_PRIVATE)
    private val problems = mutableListOf<String>()

    @Before
    fun install() = NixieThemes.install(context)

    @After
    fun takeOff() {
        prefs.edit().clear().commit()
        NixieThemeId.entries.forEach {
            NixieTheme.pickPalette(it, null)
            NixieTheme.pickAccent(it, null)
        }
        NixieTheme.use(NixieThemeId.Glacier)
    }

    @Test
    fun eachThemeOffersItsFourItsOwnFirstWithDesktopsNames() {
        val names = THEMES.associateWith { id ->
            checkNotNull(ThemePalettes.of(id)).all.map { NixieThemes.paletteLabel(context, it) }
        }
        assertEquals(listOf("Sunset (default)", "Dusk", "Diner", "Midnight"), names[NixieThemeId.DriveIn])
        assertEquals(listOf("Velvet (default)", "Noir", "Sepia", "Steel"), names[NixieThemeId.Cinematic])
        assertEquals(listOf("Rose (default)", "Paper", "Ink", "Graphite"), names[NixieThemeId.Editorial])
        assertNull("Glacier's own look has no palettes", ThemePalettes.of(NixieThemeId.Glacier))
        assertEquals("Palette", context.getString(R.string.nixie_settings_palette))
        assertTrue(context.getString(R.string.nixie_settings_palette_sub, "Drive-in").endsWith("this is Drive-in's."))
    }

    @Test
    fun nothingKeptIsEachThemesOwnAndReadingWritesNothing() {
        for (id in THEMES) {
            NixieThemes.choose(context, id)
            assertTrue("$id", NixieTheme.pickedPalette?.isThemeOwn == true)
        }
        assertFalse(prefs.all.keys.any { it.startsWith("Palette") })
    }

    @Test
    fun eachThemeKeepsItsPickAcrossARestartAsPaletteAndTheThemesId() {
        NixieThemes.choose(context, NixieThemeId.DriveIn)
        NixieThemes.choosePalette(context, ThemePalettes.DriveIn.find("Midnight"))
        assertEquals("worn at once", ThemePalettes.DriveIn.find("Midnight").map(Color(0xFF1A0710)), GlacierColors.Void)
        NixieThemes.choose(context, NixieThemeId.Editorial)
        assertTrue("Editorial starts on its own", NixieTheme.pickedPalette?.isThemeOwn == true)
        NixieThemes.choosePalette(context, ThemePalettes.Editorial.find("Paper"))
        NixieThemes.choose(context, NixieThemeId.Cinematic)
        NixieThemes.choosePalette(context, ThemePalettes.Cinematic.find("Steel"))
        NixieThemes.choosePalette(context, ThemePalettes.Cinematic.default)

        restart()
        assertEquals("Midnight", prefs.getString("PaletteDriveIn", null))
        assertEquals("Paper", prefs.getString("PaletteEditorial", null))
        assertEquals("Velvet", prefs.getString("PaletteCinematic", null))
        assertEquals("Midnight", NixieTheme.pickedPalette(NixieThemeId.DriveIn)?.id)
        assertEquals("Paper", NixieTheme.pickedPalette(NixieThemeId.Editorial)?.id)
        assertEquals("Velvet", NixieTheme.pickedPalette(NixieThemeId.Cinematic)?.id)
        // TV 1.3 merge: a palette pick leaves the accent alone: never chosen, it is Nixie
        assertEquals(
            "the accents are their own settings",
            NixieAccent.Default,
            NixieTheme.pickedAccent(NixieThemeId.DriveIn),
        )
    }

    @Test
    fun anIdThisBuildDoesNotKnowOrAValueThatIsNotTextIsTheThemesOwn() {
        prefs.edit()
            .putString("PaletteCinematic", "Midnight") // Drive-in's, not Cinematic's
            .putInt("PaletteDriveIn", 42)
            .putString("PaletteEditorial", " ink ")
            .commit()
        restart()
        assertEquals("Velvet", NixieTheme.pickedPalette(NixieThemeId.Cinematic)?.id)
        assertEquals("Sunset", NixieTheme.pickedPalette(NixieThemeId.DriveIn)?.id)
        assertEquals("Ink", NixieTheme.pickedPalette(NixieThemeId.Editorial)?.id)
    }

    /** The picker as Settings draws it: the D-pad moves along the chips, picking nothing; OK picks; the focus stays. */
    @Test
    fun theDpadMovesAlongTheChipsWithoutPickingAndOkPicks() {
        NixieThemes.choose(context, NixieThemeId.DriveIn)
        val set = ThemePalettes.DriveIn
        val labels = set.all.map { NixieThemes.paletteLabel(context, it) }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    GlacierBackground {
                        SwatchPicker(
                            set.all.map { p ->
                                val (ground, surface) = set.swatch(p)
                                val label = NixieThemes.paletteLabel(context, p)
                                Swatch(label, ground.toColor(), inset = surface.toColor())
                            },
                            set.all.indexOf(NixieTheme.pickedPalette),
                            onSelect = { i -> NixieThemes.choosePalette(context, set.all[i]) },
                        )
                    }
                }
            }
        }
        settle()
        val own = GlacierColors.Void
        compose.onNodeWithText(labels[0]).requestFocus()
        settle()
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        compose.onNodeWithText(labels[2]).assertIsFocused()
        assertEquals("moving picks nothing", "Sunset", NixieTheme.pickedPalette?.id)
        assertEquals(own, GlacierColors.Void)
        press(Key.DirectionCenter)
        assertEquals("OK picks", "Diner", NixieTheme.pickedPalette?.id)
        assertEquals("Diner", prefs.getString("PaletteDriveIn", null))
        assertNotEquals("worn at once", own, GlacierColors.Void)
        compose.onNodeWithText(labels[2]).assertIsFocused()
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        press(Key.DirectionCenter)
        assertEquals("back to the theme's own", "Sunset", NixieTheme.pickedPalette?.id)
        assertEquals(own, GlacierColors.Void)
    }

    /**
     * Text reads at 4.5:1 on every theme's page, sheets and glass in every palette, with the theme's own accent and
     * with every pick (accent text, ink on the accent and on its deep shade), and the slots' labels on their fills.
     */
    @Test
    fun everyThemeReadsInEveryPaletteWithEveryAccent() {
        var rows = 0
        for (id in THEMES) {
            NixieThemes.choose(context, id)
            for (palette in checkNotNull(ThemePalettes.of(id)).all) {
                NixieThemes.choosePalette(context, palette)
                for (accent in listOf(null) + NixieAccent.entries) {
                    NixieThemes.chooseAccent(context, accent)
                    val name = "$id/${palette.id}/${accent?.name ?: "own"}"
                    val void = GlacierColors.Void
                    text(name, "text on the page", GlacierColors.Ice, void)
                    text(name, "secondary text on the page", GlacierColors.Mist, void)
                    text(name, "text on a raised sheet", GlacierColors.Ice, GlacierColors.Deep)
                    text(name, "secondary text on a raised sheet", GlacierColors.Mist, GlacierColors.Deep)
                    text(name, "text on glass", GlacierColors.Ice, GlacierColors.GlassFill2.compositeOver(void))
                    text(name, "ink on the accent", GlacierColors.OnAccent, Accent.Crevasse.main)
                    text(name, "ink on the deep shade", GlacierColors.OnAccent, Accent.Crevasse.deep)
                    for (ground in NixieTheme.tokens.textGrounds()) {
                        text(name, "accent text", NixieTheme.accentText(NixieTheme.tokens.accentMain), ground)
                    }
                    looks(name)
                    rows++
                }
            }
            NixieThemes.chooseAccent(context, null)
        }
        assertEquals(3 * 4 * 9, rows)
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun aPaletteRecolorsTheGroundsAndKeepsTheAccentAndTheFocusFrame() {
        for (id in THEMES) {
            NixieThemes.choose(context, id)
            val own = NixieTheme.tokens
            for (palette in checkNotNull(ThemePalettes.of(id)).all.drop(1)) {
                NixieThemes.choosePalette(context, palette)
                val worn = NixieTheme.tokens
                assertNotEquals("$id/${palette.id}: the page", own.void, worn.void)
                assertNotEquals("$id/${palette.id}: the sheet", own.deep, worn.deep)
                assertEquals("$id/${palette.id}: the accent", own.accentMain, worn.accentMain)
                assertEquals("$id/${palette.id}: the deep accent", own.accentDeep, worn.accentDeep)
                assertEquals("$id/${palette.id}: the focus frame", own.focus, worn.focus)
                assertEquals("$id/${palette.id}: the glass's alpha", own.glassFill.alpha, worn.glassFill.alpha, 0.003f)
            }
            NixieThemes.choosePalette(context, checkNotNull(ThemePalettes.of(id)).default)
            assertEquals(own, NixieTheme.tokens)
        }
    }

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
    ) = text(name, what, look.foreground, look.background.compositeOver(GlacierColors.Void))

    private fun text(
        name: String,
        what: String,
        ink: Color,
        on: Color,
    ) {
        val ratio = NixieContrast.ratio(ink, on)
        if (ratio < NixieContrast.TEXT) problems += "$name: $what %.2f:1".format(ratio)
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.waitForIdle()
    }

    /** As at the next start: the picks forgotten in memory, then read back from the device. */
    private fun restart() {
        NixieThemeId.entries.forEach {
            NixieTheme.pickPalette(it, null)
            NixieTheme.pickAccent(it, null)
        }
        NixieTheme.use(NixieThemeId.Glacier)
        NixieThemes.install(context)
    }

    private companion object {
        val THEMES = listOf(NixieThemeId.DriveIn, NixieThemeId.Cinematic, NixieThemeId.Editorial)
        const val SETTLE_MS = 600L
    }
}
