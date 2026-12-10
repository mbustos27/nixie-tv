// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.ui.graphics.Color
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.3 with desktop 1.13's brand and 1.14.2's pink: Nixie is the default accent (a saved Orange reads as Nixie),
 * a theme's own accent-hue decoration maps into a picked accent's hue keeping its luminance, a mark on a light ground
 * deepens rather than vanishing, and the brand's tube glows in the accent on a plate that holds no color of its own.
 */
class NixieBrandColorTest {

    @After
    fun takeOff() {
        NixieTheme.forgetAccents()
        NixieTheme.use(NixieThemeId.Glacier)
    }

    /** Desktop's AccentChoices.Find: the same words read the same way in both apps. */
    @Test
    fun savedWordsReadAsDesktopsDo() {
        assertEquals(NixieAccent.Nixie, NixieAccent.Default)
        assertEquals("nothing saved", NixieAccent.Nixie, NixieAccent.fromSaved(null))
        assertEquals("empty", NixieAccent.Nixie, NixieAccent.fromSaved(" "))
        assertEquals("the retired Orange", NixieAccent.Nixie, NixieAccent.fromSaved("Orange"))
        assertEquals("any case", NixieAccent.Nixie, NixieAccent.fromSaved("orange"))
        assertEquals("a newer version's", NixieAccent.Nixie, NixieAccent.fromSaved("Chartreuse"))
        assertNull("the theme's own", NixieAccent.fromSaved("ThemeOwn"))
        assertNull("the theme's own, any case", NixieAccent.fromSaved("themeown"))
        for (accent in NixieAccent.entries) {
            assertEquals(accent, NixieAccent.fromSaved(NixieAccent.savedId(accent)))
            assertEquals(accent, NixieAccent.fromSaved(accent.name.lowercase()))
        }
        assertEquals("ThemeOwn", NixieAccent.savedId(null))
        assertNull(NixieAccent.fromSaved(NixieAccent.savedId(null)))
    }

    /** A theme never given a choice wears Nixie; Glacier's look (no accent of its own) wears none. */
    @Test
    fun nixieIsTheDefaultAndGlacierWearsNone() {
        NixieTheme.register(
            NixieThemeSpec(NixieThemeId.DriveIn, NixieTokens(accentMain = Pink, void = Night), NixieSlots()),
        )
        NixieTheme.use(NixieThemeId.DriveIn)
        assertEquals(NixieAccent.Nixie, NixieTheme.pickedAccent)
        assertEquals(NixieAccent.Nixie.main, NixieTheme.tubeGlow)
        NixieTheme.pickAccent(NixieThemeId.DriveIn, null)
        assertNull("Theme's own: the tube keeps Nixie's own glow, not the theme's pink", NixieTheme.tubeGlow)
        assertEquals("Theme's own: drawn as the logo", NixieTubeInk.Own, NixieTubeInk.glowingIn(NixieTheme.tubeGlow))
        NixieTheme.pickAccent(NixieThemeId.DriveIn, NixieAccent.Green)
        assertEquals("a picked accent: the tube follows it", NixieAccent.Green.main, NixieTheme.tubeGlow)
        NixieTheme.pickAccent(NixieThemeId.DriveIn, null)
        NixieTheme.use(NixieThemeId.Glacier)
        assertNull(NixieTheme.pickedAccent)
        assertNull("Glacier keeps the tube's own glow", NixieTheme.tubeGlow)
        assertEquals(Pink, NixieTheme.accent(Pink))
    }

    /** Desktop's AccentHue.Map: the swatch's hue, the color's own luminance (so its contrast) and alpha. */
    @Test
    fun aMappedColorTakesTheHueAndKeepsItsLuminance() {
        val owns = listOf(
            Color(0xFFF96985), Color(0xFFF7AA9C), Color(0xFFEC6A79), Color(0xFFE6385F), Color(0xFFBC1E47),
            Color(0xFF500723), Color(0xFF4A1830), Color(0x38F7AA9C), Color(0xFFFFC2AE), Color(0xFFFF7A50),
        )
        for (accent in NixieAccent.entries) {
            val (_, _, want) = NixieAccentHue.lch(accent.main)
            for (own in owns) {
                val mapped = NixieHue.inHue(own, accent.main)
                assertEquals("alpha kept", own.alpha, mapped.alpha)
                val y0 = NixieAccentHue.luminance(own)
                val y1 = NixieAccentHue.luminance(mapped)
                assertTrue(
                    "$own -> $mapped under ${accent.name}: luminance $y0 -> $y1",
                    kotlin.math.abs(y1 - y0) <= 0.006 + y0 * 0.03,
                )
                val (l, c, h) = NixieAccentHue.lch(mapped)
                if (c >= 0.045) {
                    val slack = if (l < 0.3) 12.0 else 4.0
                    assertTrue(
                        "$own -> $mapped under ${accent.name}: hue $h, want $want",
                        NixieAccentHue.distance(h, want) <= slack,
                    )
                }
            }
        }
        assertEquals("white stays", Color.White, NixieHue.inHue(Color.White, NixieAccent.Green.main))
        assertEquals("grey stays", Color(0xFF808080), NixieHue.inHue(Color(0xFF808080), NixieAccent.Green.main))
    }

    /** Text in a mapped color keeps 4.5:1 where its own had it (WCAG contrast is luminance only). */
    @Test
    fun textInAMappedColorKeepsItsContrast() {
        for (accent in NixieAccent.entries) {
            for (own in listOf(Color(0xFFF7AA9C), Color(0xFFFFC2AE), Color(0xFFFF7A50))) {
                val mapped = accent.inHue(own)
                for (ground in listOf(Night, Color(0xFF160610), Color(0xFF2A0C18))) {
                    val before = NixieContrast.ratio(own, ground)
                    val after = NixieContrast.ratio(mapped, ground)
                    assertTrue(
                        "$own on $ground under ${accent.name}: $before -> $after",
                        after >= minOf(before, NixieContrast.TEXT) - 0.05f,
                    )
                }
            }
        }
    }

    /** inAccentHue: the color as it is for the theme's own, the accent's hue for a pick, at once on a change. */
    @Test
    fun inAccentHueFollowsThePick() {
        NixieTheme.register(
            NixieThemeSpec(NixieThemeId.DriveIn, NixieTokens(accentMain = Pink, void = Night), NixieSlots()),
        )
        NixieTheme.use(NixieThemeId.DriveIn)
        val peach = Color(0xFFF7AA9C)
        NixieTheme.pickAccent(NixieThemeId.DriveIn, null)
        assertEquals(peach, NixieTheme.inAccentHue(peach))
        NixieTheme.pickAccent(NixieThemeId.DriveIn, NixieAccent.Green)
        val green = NixieTheme.inAccentHue(peach)
        val (_, _, h) = NixieAccentHue.lch(green)
        val (_, _, want) = NixieAccentHue.lch(NixieAccent.Green.main)
        assertTrue("peach goes green: hue $h", NixieAccentHue.distance(h, want) <= 4)
        assertEquals("remembered", green, NixieAccent.Green.inHue(peach))
    }

    /** As desktop's light side: on paper a pale pick is deepened, the hue kept, until it shows at 3:1. */
    @Test
    fun aMarkOnALightGroundDeepensInsteadOfVanishing() {
        NixieTheme.register(
            NixieThemeSpec(NixieThemeId.Editorial, NixieTokens(accentMain = Pink, void = Night), NixieSlots()),
        )
        NixieTheme.use(NixieThemeId.Editorial)
        val ink = Color(0xFF160610)
        for (accent in NixieAccent.entries) {
            NixieTheme.pickAccent(NixieThemeId.Editorial, accent)
            val mark = NixieTheme.accentMark(Pink, Paper, ink)
            assertTrue("${accent.name}: 3:1 on paper", NixieContrast.ratio(mark, Paper) >= NixieContrast.NON_TEXT)
            val (_, _, want) = NixieAccentHue.lch(accent.main)
            val (_, c, h) = NixieAccentHue.lch(mark)
            assertTrue("${accent.name}: a shade of the accent, not ink ($mark)", mark != ink && c > 0.03)
            assertTrue("${accent.name}: hue $h kept ($want)", NixieAccentHue.distance(h, want) <= 6)
        }
        NixieTheme.pickAccent(NixieThemeId.Editorial, NixieAccent.Nixie)
        assertTrue("Nixie on paper is deepened", NixieTheme.accentMark(Pink, Paper, ink) != NixieAccent.Nixie.main)
    }

    /** Desktop 1.13's TubeTint: the logo's plate holds no color to tint; the tube's glow takes the accent's hue. */
    @Test
    fun theTubeGlowsInTheAccentOnANeutralPlate() {
        for (plate in listOf(NixiePlate.Top, NixiePlate.Bottom)) {
            val (_, c, _) = NixieAccentHue.lch(plate)
            assertTrue("the plate's chroma $c is under the tint's threshold", c < NixieTubeInk.TINT_FROM)
        }
        assertEquals("as drawn", NixieTubeInk.Own, NixieTubeInk.glowingIn(null))
        for (accent in NixieAccent.entries) {
            val ink = NixieTubeInk.glowingIn(accent.main)
            val (_, _, want) = NixieAccentHue.lch(accent.main)
            for ((what, color) in listOf("glow" to ink.glow, "halo" to ink.halo)) {
                val (_, _, h) = NixieAccentHue.lch(color)
                assertTrue(
                    "${accent.name}: the $what's hue $h, the accent's $want",
                    NixieAccentHue.distance(h, want) <= 6,
                )
            }
            assertEquals("${accent.name}: the glow's alpha kept", NixieTubeInk.Own.rimMiddle.alpha, ink.rimMiddle.alpha)
            assertEquals("${accent.name}: remembered", ink, NixieTubeInk.glowingIn(accent.main))
        }
        val nixie = NixieTubeInk.glowingIn(NixieAccent.Nixie.main)
        val (_, _, nixieHue) = NixieAccentHue.lch(nixie.glow)
        val (_, _, logoHue) = NixieAccentHue.lch(NixieTubeInk.SOURCE)
        assertTrue("under Nixie the tube glows the logo's orange", NixieAccentHue.distance(nixieHue, logoHue) <= 4)
    }

    private companion object {
        val Pink = Color(0xFFF96985)
        val Night = Color(0xFF1A0710)
        val Paper = Color(0xFFFFF4EE)
    }
}
