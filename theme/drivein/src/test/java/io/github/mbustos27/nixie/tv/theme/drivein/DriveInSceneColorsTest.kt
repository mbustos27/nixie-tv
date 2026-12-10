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
import java.io.File
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * TV 1.3 (desktop 1.14.3, the owner: "Drive-in's background should change too", and no pink left in it): with an
 * accent picked for Drive-in, its whole drawn scene (the sky, the sun, the stars, the hills, the lot, the screen's
 * frame and lit edge, the beam, the shade, the sky bar and the horizon's glow) is in the accent's hue at the lightness
 * the palette gives it, so the sun stays the brightest thing in the sky; "Theme's own" leaves the palette's colors.
 */
class DriveInSceneColorsTest {

    // TV 1.3 merge: an accent is worn only by a registered theme with an accent of its own (Glacier's look wears none)
    @Before
    fun putOn() {
        NixieTheme.register(DriveInTheme)
        NixieTheme.pickAccent(NixieThemeId.DriveIn, null) // the theme's own to start (Nixie is the default)
    }

    @After
    fun takeOff() {
        NixieTheme.forgetAccents()
        NixieTheme.pickPalette(NixieThemeId.DriveIn, null)
    }

    private fun scene(): List<Color> = Dusk.skyStops.map { it.second } + Dusk.glowStops.take(2).map { it.second } +
        listOf(Dusk.ridges.first, Dusk.ridges.second, Dusk.lot, Dusk.night, Dusk.pageGlow) +
        listOf(DriveInPalette.SkyBarTop, DriveInPalette.SkyBarBottom) + Dusk.sun + Dusk.star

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
    fun theSunAndTheStarsFollowTooAndTheSunStaysTheBrightestInTheSky() {
        assertEquals("Theme's own: the sun as it was", listOf(DriveInPalette.Sun, DriveInPalette.Coral), Dusk.sun)
        assertEquals(DriveInPalette.NeonCore, Dusk.star)
        for (accent in NixieAccent.entries) {
            NixieTheme.pickAccent(NixieThemeId.DriveIn, accent)
            val sun = Rgb.of(Dusk.sun.first()).luminance
            for ((_, band) in Dusk.skyStops + Dusk.glowStops.take(2)) {
                assertTrue("${accent.name}: the sun under the sky", sun > Rgb.of(band).luminance)
            }
            val hue = OkLab.lch(Rgb.of(accent.main)).third
            val (_, _, h) = OkLab.lch(Rgb.of(Dusk.sun.first()))
            assertTrue("${accent.name}: the sun in the accent's hue", abs(((h - hue + 540) % 360) - 180) < 12)
        }
    }

    /**
     * Nothing in the scene is drawn as it is whatever the accent: every color literal and every Drive-in color named in
     * DriveInScene.kt (the hero, the dusk, the sign-in lot) sits inside an inAccentHue(...) or sceneGround(...) call.
     * [StaysAsItIs] is the allow-list of what may stay: empty since the sun, the stars and the beam follow too.
     */
    @Test
    fun noColorInTheSceneIsDrawnAsItIs() {
        val source = File(SCENE).readText()
        val loose = unmapped(source).filterNot { found -> StaysAsItIs.any { it in found } }
        assertTrue("drawn as it is whatever the accent: ${loose.joinToString(" | ")}", loose.isEmpty())
        // the scan sees each color, not the line: a half-wrapped line is caught
        assertEquals(
            emptyList<String>(),
            unmapped("val a = DriveInPalette.inAccentHue(if (x) Color(0xFF6A1736) else DriveInPalette.Coral)"),
        )
        val halfWrapped = "val a = if (x) DriveInPalette.inAccentHue(Color(0xFF6A1736)) else Color(0xFF3A0B1E)"
        assertEquals(1, unmapped(halfWrapped).size)
        assertEquals(1, unmapped("val sun = listOf(DriveInPalette.Sun)").size)
    }

    private companion object {
        const val SCENE = "src/main/java/io/github/mbustos27/nixie/tv/theme/drivein/DriveInScene.kt"

        /** What may be drawn as it is with an accent picked: nothing (the coordinator, 2026-12-10: no pink left). */
        val StaysAsItIs = emptyList<String>()

        val Mappers = listOf("inAccentHue(", "sceneGround(")
        val Named = Regex("""Color\(0x[0-9A-Fa-f]{8}\)|DriveInPalette\.(?!inAccentHue|sceneGround)[A-Z][\w.]*""")

        /** Each color in [source] (code, not comments) outside a mapping call: "<color> in <line>". */
        fun unmapped(source: String): List<String> = source.lines().flatMap { raw ->
            val line = raw.substringBefore("//").trim()
            if (line.startsWith("*") || line.startsWith("/*")) emptyList() else unmappedIn(line)
        }

        private fun unmappedIn(line: String): List<String> {
            val found = mutableListOf<String>()
            val open = ArrayDeque<Boolean>()
            var i = 0
            while (i < line.length) {
                val mapper = Mappers.firstOrNull { line.startsWith(it, i) }
                val color = Named.find(line, i)?.takeIf { it.range.first == i }
                when {
                    mapper != null -> open.addLast(true).also { i += mapper.length - 1 }

                    color != null -> {
                        if (true !in open) found += "${color.value} in $line"
                        i += color.value.length - 1
                    }

                    line[i] == '(' -> open.addLast(false)

                    line[i] == ')' -> open.removeLastOrNull()
                }
                i++
            }
            return found
        }
    }
}
