// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.3's accent colours (with desktop 1.13): the list both apps offer, and the rules that keep each colour readable
 * from the couch. Which theme wears which pick is NixieTheme's, below; the app's tests check the themes' surfaces.
 */
class NixieAccentTest {

    @After
    fun takeOff() {
        NixieTheme.forgetAccents()
        NixieTheme.use(NixieThemeId.Glacier)
    }

    /**
     * Desktop 1.13's brand has the same eight, in this order, with these names and values: change both apps or
     * neither. Nixie (the logo's glow) took Orange's place.
     */
    @Test
    fun theListIsDesktops() {
        val list = NixieAccent.entries.map { it.name to "#%06X".format(it.main.toArgb() and 0xFFFFFF) }
        assertEquals(
            listOf(
                "Nixie" to "#FF801C",
                "Red" to "#E5484D",
                "Amber" to "#FFB224",
                "Green" to "#30A46C",
                "Teal" to "#12A594",
                "Blue" to "#3E63DD",
                "Violet" to "#8E4EC6",
                "Pink" to "#D6409F",
            ),
            list,
        )
        NixieAccent.entries.forEach { assertEquals("${it.name} is opaque", 1f, it.main.alpha) }
    }

    @Test
    fun textOnEveryAccentIsBlackOrWhiteAtFourAndAHalf() {
        for (accent in NixieAccent.entries) {
            assertTrue("${accent.name}: black or white", accent.onAccent in listOf(Color.Black, Color.White))
            val other = if (accent.onAccent == Color.Black) Color.White else Color.Black
            assertTrue(
                "${accent.name}: the better of black and white",
                NixieContrast.ratio(accent.onAccent, accent.main) >= NixieContrast.ratio(other, accent.main),
            )
            for ((what, fill) in fills(accent)) {
                val ratio = NixieContrast.ratio(accent.onAccent, fill)
                assertTrue("${accent.name}: text on $what %.2f:1".format(ratio), ratio >= NixieContrast.TEXT)
            }
        }
    }

    /** White on Blue and Violet, black on the other six: the ink follows the colour, not the theme's page. */
    @Test
    fun theInkFollowsTheColour() {
        val white = NixieAccent.entries.filter { it.onAccent == Color.White }
        assertEquals(listOf(NixieAccent.Blue, NixieAccent.Violet), white)
    }

    @Test
    fun theDeepShadeIsDarkerAndStillTheSameHue() {
        for (accent in NixieAccent.entries) {
            assertTrue("${accent.name}: deep not lighter", accent.deep.luminance() <= accent.main.luminance())
            assertTrue(
                "${accent.name}: deep stays near the accent",
                accent.deep.luminance() >= accent.main.luminance() * 0.4f,
            )
        }
    }

    @Test
    fun eachThemeKeepsItsOwnPick() {
        val tokens = NixieTokens(accentMain = Pink, void = Night)
        NixieTheme.register(NixieThemeSpec(NixieThemeId.DriveIn, tokens, NixieSlots()))
        NixieTheme.register(NixieThemeSpec(NixieThemeId.Cinematic, tokens, NixieSlots()))

        NixieTheme.use(NixieThemeId.DriveIn)
        assertEquals("Nixie by default", NixieAccent.Nixie, NixieTheme.pickedAccent)
        assertEquals(NixieAccent.Nixie.main, NixieTheme.accent(Pink))
        assertEquals(Color.Black, NixieTheme.onAccent(Night))
        NixieTheme.pickAccent(NixieThemeId.DriveIn, null)
        assertNull("the theme's own, picked", NixieTheme.pickedAccent)
        assertEquals(Pink, NixieTheme.accent(Pink))
        assertEquals(Night, NixieTheme.onAccent(Night))

        NixieTheme.pickAccent(NixieThemeId.DriveIn, NixieAccent.Blue)
        assertEquals(NixieAccent.Blue.main, NixieTheme.accent(Pink))
        assertEquals(NixieAccent.Blue.deep, NixieTheme.accentDeep(Pink))
        assertEquals(Color.White, NixieTheme.onAccent(Night))
        assertEquals(Color.Black, NixieTheme.onAccentTint(Night))

        NixieTheme.use(NixieThemeId.Cinematic)
        assertEquals("Drive-in's pick stays Drive-in's", NixieAccent.Nixie, NixieTheme.pickedAccent)

        NixieTheme.pickAccent(NixieThemeId.Cinematic, NixieAccent.Amber)
        assertEquals(NixieAccent.Amber.main, NixieTheme.accent(Pink))
        assertEquals(Color.Black, NixieTheme.onAccent(Night))
        NixieTheme.use(NixieThemeId.DriveIn)
        assertEquals(NixieAccent.Blue, NixieTheme.pickedAccent)

        NixieTheme.pickAccent(NixieThemeId.DriveIn, null)
        assertNull("Theme's own again", NixieTheme.pickedAccent)
        assertEquals(NixieAccent.Amber, NixieTheme.pickedAccent(NixieThemeId.Cinematic))
    }

    /** Text in the accent: lightened on a dark page, darkened on a light one, left alone where it already reads. */
    @Test
    fun accentTextReadsAtFourAndAHalfOnEitherGround() {
        for (accent in NixieAccent.entries) {
            for (ground in listOf(Night, Paper, Color.Black, Color.White)) {
                val text = NixieContrast.readable(accent.main, ground)
                val ratio = NixieContrast.ratio(text, ground)
                assertTrue("${accent.name} on $ground: %.2f:1".format(ratio), ratio >= NixieContrast.TEXT)
                if (NixieContrast.ratio(accent.main, ground) >= NixieContrast.TEXT) assertEquals(accent.main, text)
            }
        }
        val lifted = NixieContrast.readable(NixieAccent.Blue.main, Night)
        assertTrue("Blue is lightened on Night", lifted.luminance() > NixieAccent.Blue.main.luminance())
        val deepened = NixieContrast.readable(NixieAccent.Amber.main, Paper)
        assertTrue("Amber is darkened on paper", deepened.luminance() < NixieAccent.Amber.main.luminance())

        val tokens = NixieTokens(accentMain = Pink, void = Night)
        NixieTheme.register(NixieThemeSpec(NixieThemeId.DriveIn, tokens, NixieSlots()))
        NixieTheme.use(NixieThemeId.DriveIn)
        NixieTheme.pickAccent(NixieThemeId.DriveIn, null)
        assertEquals("the theme's own text stays", Pink, NixieTheme.accentText(Pink))
        NixieTheme.pickAccent(NixieThemeId.DriveIn, NixieAccent.Violet)
        assertEquals(NixieContrast.readable(NixieAccent.Violet.main, Night), NixieTheme.accentText(Pink))
        assertEquals("the fill keeps the swatch", NixieAccent.Violet.main, NixieTheme.accent(Pink))
    }

    /** The accent, its deep shade, and each with the badge plate Glacier lays on it (12% of the plate's tint). */
    private fun fills(accent: NixieAccent): List<Pair<String, Color>> = listOf(
        "the accent" to accent.main,
        "the deep shade" to accent.deep,
        "a plate on the accent" to accent.plateTint.copy(alpha = 0.12f).compositeOver(accent.main),
        "a plate on the deep shade" to accent.plateTint.copy(alpha = 0.12f).compositeOver(accent.deep),
    )

    private companion object {
        val Pink = Color(0xFFF96985)
        val Night = Color(0xFF1A0710)
        val Paper = Color(0xFFF3EBDD)
    }
}
