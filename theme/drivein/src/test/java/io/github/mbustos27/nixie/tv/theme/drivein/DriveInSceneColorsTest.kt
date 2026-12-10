// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.theme.drivein

import androidx.compose.ui.graphics.Color
import io.github.mbustos27.nixie.tv.designsystem.NixieAccent
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.designsystem.OkLab
import io.github.mbustos27.nixie.tv.designsystem.Rgb
import io.github.mbustos27.nixie.tv.designsystem.ThemePalettes
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.3 (desktop 1.14.3, the owner: "Drive-in's background should change too"): with an accent picked for Drive-in,
 * its drawn scene's sky, hills, lot, shade, sky bar and horizon glow are in the accent's hue at the lightness the
 * palette gives them; the sun and the stars stay; "Theme's own" leaves the palette's colors as they are.
 */
class DriveInSceneColorsTest {

    @After
    fun takeOff() {
        NixieTheme.pickAccent(NixieThemeId.DriveIn, null)
        NixieTheme.pickPalette(NixieThemeId.DriveIn, null)
    }

    private fun scene(): List<Color> = Dusk.skyStops.map { it.second } + Dusk.glowStops.take(2).map { it.second } +
        listOf(Dusk.ridges.first, Dusk.ridges.second, Dusk.lot, Dusk.night, Dusk.pageGlow) +
        listOf(DriveInPalette.SkyBarTop, DriveInPalette.SkyBarBottom)

    @Test
    fun theThemesOwnAccentLeavesTheSceneAsThePaletteDrawsIt() {
        val sunset = scene()
        assertEquals(Color(0xFF12040A), Dusk.lot)
        assertEquals(Color(0xFF1A0710), Dusk.night)
        assertEquals(Color(0xFFD0475E), Dusk.skyStops.last().second)
        NixieTheme.pickPalette(NixieThemeId.DriveIn, "Midnight")
        val midnight = ThemePalettes.DriveIn.find("Midnight")
        assertEquals("the lot in the palette", midnight.map(Color(0xFF12040A)), Dusk.lot)
        assertEquals("the page's night too", midnight.map(Color(0xFF1A0710)), Dusk.night)
        assertTrue(scene() != sunset)
    }

    @Test
    fun anAccentMovesTheSkyHillsLotAndGlowIntoItsHueAtThePalettesLightness() {
        for (paletteId in listOf("Sunset", "Dusk", "Diner", "Midnight")) {
            NixieTheme.pickPalette(NixieThemeId.DriveIn, paletteId)
            NixieTheme.pickAccent(NixieThemeId.DriveIn, null)
            val before = scene()
            for (accent in listOf(NixieAccent.Green, NixieAccent.Blue, NixieAccent.Amber)) {
                NixieTheme.pickAccent(NixieThemeId.DriveIn, accent)
                val after = scene()
                val hue = OkLab.lch(Rgb.of(accent.main)).third
                before.zip(after).forEach { (own, now) ->
                    val name = "$paletteId/${accent.name}: ${Rgb.of(own).hex} -> ${Rgb.of(now).hex}"
                    assertEquals("$name keeps its alpha", own.alpha, now.alpha, 0.003f)
                    val y0 = Rgb.of(own).luminance
                    val y1 = Rgb.of(now).luminance
                    assertTrue("$name keeps its lightness", OkLab.contrast(y0, y1) < 1.03)
                    val (_, chroma, h) = OkLab.lch(Rgb.of(now))
                    if (chroma > 0.02 && y1 > 0.003) {
                        val off = abs(((h - hue + 540) % 360) - 180)
                        assertTrue("$name is in the accent's hue ($h for $hue)", off < 12)
                    }
                }
                assertTrue("$paletteId/${accent.name}: the sky changed", after != before)
            }
        }
    }

    @Test
    fun theSunAndTheStarsStay() {
        NixieTheme.pickPalette(NixieThemeId.DriveIn, "Dusk")
        NixieTheme.pickAccent(NixieThemeId.DriveIn, NixieAccent.Green)
        assertEquals(listOf(DriveInPalette.Sun, DriveInPalette.Coral), Dusk.sun)
        assertEquals(Color(0xFFF5A8A5), Dusk.sun.first())
        assertEquals(Color(0xFFFFF4EE), Dusk.star)
    }
}
