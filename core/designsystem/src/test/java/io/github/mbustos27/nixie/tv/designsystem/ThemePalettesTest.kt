// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MagicNumber")

package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.3's palettes (desktop 1.14's, ported): the data pinned (desktop's ThemePalettesTests pins the same), every chip
 * and a table of colors mapped to the very bytes desktop maps them to, the tone's rules (luminance kept, neutrals
 * left alone, the lifts), and the pick kept per theme in [NixieTheme]. The themes' own colors through every palette
 * are the app's ThemeContrastTest and AccentColorTest.
 */
class ThemePalettesTest {

    @After
    fun takeOff() {
        NixieThemeId.entries.forEach { NixieTheme.pickPalette(it, null) }
        NixieTheme.use(NixieThemeId.Glacier)
    }

    // ---- the data, pinned ----

    @Test
    fun everyPaletteIsPinned() {
        // theme, id, name, then the tone (null: the theme's own)
        val rows = listOf(
            Triple("Classic", "Plum", "Plum (default)") to null,
            Triple("Classic", "Charcoal", "Charcoal") to PaletteTone(55.0, 0.30, 0.02, 0.003, 0.0, 88.0, 0.014),
            Triple("Classic", "Oled", "OLED black") to PaletteTone(0.0, 0.0, 0.0, -0.006),
            Triple("Classic", "Slate", "Slate") to PaletteTone(255.0, 0.6, 0.035, 0.004),
            Triple("DriveIn", "Sunset", "Sunset (default)") to null,
            Triple("DriveIn", "Dusk", "Dusk") to PaletteTone(305.0, 1.1, 0.08),
            Triple("DriveIn", "Diner", "Diner") to PaletteTone(40.0, 0.9, 0.08, 0.002, 0.0, 88.0, 0.03),
            Triple("DriveIn", "Midnight", "Midnight") to PaletteTone(265.0, 0.4, 0.03, -0.003),
            Triple("Cinematic", "Velvet", "Velvet (default)") to null,
            Triple("Cinematic", "Noir", "Noir") to PaletteTone(0.0, 0.0, 0.0, -0.005),
            Triple("Cinematic", "Sepia", "Sepia") to PaletteTone(70.0, 0.6, 0.04, 0.002, 0.0, 80.0, 0.028),
            Triple("Cinematic", "Steel", "Steel") to PaletteTone(235.0, 0.5, 0.03, 0.004),
            Triple("Editorial", "Rose", "Rose (default)") to null,
            Triple("Editorial", "Paper", "Paper") to PaletteTone(85.0, 0.7, 0.035, 0.001, 0.01, 92.0, 0.02),
            Triple("Editorial", "Ink", "Ink") to PaletteTone(262.0, 1.0, 0.06, -0.001),
            Triple("Editorial", "Graphite", "Graphite") to PaletteTone(250.0, 0.1, 0.006, 0.004),
        )
        assertEquals(16, ThemePalettes.all.sumOf { it.all.size })
        for ((names, tone) in rows) {
            val (theme, id, name) = names
            val set = ThemePalettes.forTheme(theme)
            val palette = set.find(id)
            assertEquals(id, palette.id)
            assertEquals(name, palette.name)
            assertTrue(palette.description.isNotBlank() && palette.description.endsWith("."))
            assertEquals("$theme $id", tone, palette.tone)
            if (tone == null) assertSame(set.default, palette)
        }
    }

    @Test
    fun everyThemeHasFourPalettesItsOwnFirstWithIdsAndNamesAllDifferent() {
        assertEquals(listOf("DriveIn", "Cinematic", "Editorial", "Classic"), ThemePalettes.all.map { it.themeId })
        for (set in ThemePalettes.all) {
            assertEquals(4, set.all.size)
            assertTrue(set.default.isThemeOwn && set.default.name.endsWith("(default)"))
            assertEquals(1, set.all.count { it.isThemeOwn })
            assertEquals(4, set.all.map { it.id.uppercase() }.distinct().size)
            assertEquals(4, set.all.map { it.name }.distinct().size)
            set.all.forEach { assertSame(it, set.find(it.id)) }
            set.all.forEach { assertSame(it, set.find(" " + it.id.lowercase() + " ")) }
        }
        assertSame(ThemePalettes.DriveIn, ThemePalettes.of(NixieThemeId.DriveIn))
        assertSame(ThemePalettes.Cinematic, ThemePalettes.of(NixieThemeId.Cinematic))
        assertSame(ThemePalettes.Editorial, ThemePalettes.of(NixieThemeId.Editorial))
        assertNull("Glacier's own look has no palettes", ThemePalettes.of(NixieThemeId.Glacier))
    }

    @Test
    fun findReadsAnIdInAnyCaseAndAnythingElseIsTheThemesOwn() {
        assertEquals("Sunset", ThemePalettes.forTheme("DriveIn").find(null).id)
        assertEquals("Sunset", ThemePalettes.forTheme("DriveIn").find("").id)
        assertEquals("Sunset", ThemePalettes.forTheme("DriveIn").find("Noir").id) // another theme's palette
        assertEquals("Sunset", ThemePalettes.forTheme("DriveIn").find("#000000").id)
        assertEquals("Noir", ThemePalettes.forTheme("Cinematic").find("noir").id)
        assertEquals("Oled", ThemePalettes.forTheme("Classic").find("OLED").id)
        assertEquals("Slate", ThemePalettes.forTheme("Nonesuch").find("Slate").id) // Classic's, as desktop
        assertEquals("Plum", ThemePalettes.forTheme(null).find(null).id)
    }

    // ---- the same bytes as desktop ----

    /** Every chip, dark and light, as desktop 1.14 draws it (computed from desktop's ThemePalettes.cs, 2026-12-10). */
    @Test
    fun everyChipIsDesktops() {
        val seen = mutableSetOf<String>()
        for (row in DesktopSwatches) {
            val (theme, id, side) = row.split(" ")
            val set = ThemePalettes.forTheme(theme)
            val (g, s) = set.swatch(set.find(id), light = side == "L")
            assertEquals(row, "$theme $id $side ${g.hex} ${s.hex}")
            seen += "$theme $id $side"
        }
        assertEquals(32, seen.size)
    }

    /** The themes' colors through every palette, dark and light: desktop's bytes (the same computation). */
    @Test
    fun everyMapIsDesktops() {
        val byId = ThemePalettes.all.flatMap { it.all }.associateBy { it.id }
        for (row in DesktopMaps) {
            val (id, own) = row.split(" ")
            val palette = checkNotNull(byId[id])
            val c = Rgb.of(own)
            assertEquals(row, "$id $own ${palette.map(c, false).hex} ${palette.map(c, true).hex}")
        }
        assertEquals(144, DesktopMaps.size)
    }

    @Test
    fun eachPaletteOfAThemeLooksDifferentAndChangesTheGroundOnBothSides() {
        for (set in ThemePalettes.all) {
            for (light in listOf(false, true)) {
                val chips = set.all.map { set.swatch(it, light) }
                assertEquals(chips.size, chips.distinct().size)
                val own = set.swatch(set.default, light)
                val source = if (light) set.light else set.dark
                assertEquals(source.ground to source.surface, own)
                set.all.drop(1).forEach { assertNotEquals(own.first, set.swatch(it, light).first) }
            }
        }
    }

    @Test
    fun everyPaletteHasALightVersionOfItsOwnThatCanBeToldFromTheThemesOwn() {
        for (set in ThemePalettes.all) {
            val own = set.swatch(set.default, light = true)
            for (palette in set.all.drop(1)) {
                val (ground, _) = set.swatch(palette, light = true)
                val apart = distance(ground, own.first)
                assertTrue("${set.themeId} ${palette.id}: ${ground.hex} is $apart from ${own.first.hex}", apart >= 0.01)
            }
        }
    }

    // ---- the tone ----

    @Test
    fun theThemesOwnPaletteChangesNoColorAtAll() {
        for (set in ThemePalettes.all) {
            for (hex in listOf("#1A0710", "#FFF6F3", "#F96985", "#000000", "#FFFFFF", "#7F7F7F", "#2D0F16")) {
                val c = Rgb.of(hex)
                assertEquals(c, set.default.map(c, light = false))
                assertEquals(c, set.default.map(c, light = true))
                assertEquals(c.toColor(0.4f), set.default.map(c.toColor(0.4f)))
            }
        }
    }

    @Test
    fun aToneKeepsEachColorsLuminanceButWhereALiftMovesAGround() {
        for (palette in ThemePalettes.all.flatMap { it.all }.filter { it.tone != null }) {
            for (c in Samples) {
                assertToneKeeps(palette, c, light = false)
                assertToneKeeps(palette, c, light = true)
            }
        }
    }

    private fun assertToneKeeps(
        palette: ThemePalette,
        c: Rgb,
        light: Boolean,
    ) {
        val tone = checkNotNull(palette.tone)
        val mapped = palette.map(c, light)
        val y = c.luminance
        val lifts = tone.darkLift * PaletteTone.darkWeight(y) + tone.lightLift * PaletteTone.lightWeight(y)
        val expected = (y + lifts).coerceIn(0.0, 1.0)
        assertTrue(
            "${palette.id} ${c.hex} -> ${mapped.hex}: ${mapped.luminance}, asked $expected",
            OkLab.contrast(mapped.luminance, expected) < 1.02,
        )
        val (_, chroma, hue) = OkLab.lch(mapped)
        val pale = light && y >= PaletteTone.PALE_FROM
        val wanted = if (pale && tone.paleHue != null) tone.paleHue else tone.hue
        val colored = tone.chromaScale > 0 || (pale && tone.paleChroma > 0)
        if (chroma > 0.01 && colored && mapped.luminance > 0.003) {
            val off = abs(((hue - wanted + 540) % 360) - 180)
            val most = if (chroma > 0.02) 12.0 else 25.0
            assertTrue("${palette.id} ${c.hex} -> ${mapped.hex}: hue $hue for $wanted", off < most)
        }
    }

    @Test
    fun lightTextKeepsItsLuminanceInEveryPalette() {
        val lightText = listOf("#F8EFF0", "#D9C6C8", "#A88F92", "#FFF4EE").map(Rgb::of)
        for (palette in ThemePalettes.all.flatMap { it.all }.filter { it.tone != null }) {
            for (t in lightText) {
                val mapped = palette.map(t, light = false)
                val kept = OkLab.contrast(mapped.luminance, t.luminance)
                assertTrue("${palette.id} ${t.hex} -> ${mapped.hex}", kept < 1.02)
            }
        }
    }

    @Test
    fun aNeutralIsLeftAloneByEveryPalette() {
        for (hex in listOf("#FFFFFF", "#000000", "#808080", "#0F0F0F")) {
            val c = Rgb.of(hex)
            for (p in ThemePalettes.all.flatMap { it.all }) {
                assertEquals(c to c, p.map(c, false) to p.map(c, true))
                assertEquals(Color.White.copy(alpha = 0.12f), p.map(Color.White.copy(alpha = 0.12f)))
            }
        }
    }

    @Test
    fun theBlackPalettesMakeTheGroundsPureBlackAndKeepPanelsApartFromThem() {
        for ((theme, id) in listOf("Classic" to "Oled", "Cinematic" to "Noir")) {
            val set = ThemePalettes.forTheme(theme)
            val palette = set.find(id)
            assertEquals(Rgb(0, 0, 0), set.swatch(palette, light = false).first)
            assertEquals(Rgb(0, 0, 0), palette.map(Rgb.of("#170508"), false))
            assertEquals(Rgb(0, 0, 0), palette.map(Rgb.of("#1A0710"), false))
            val panel = palette.map(Rgb.of("#34181D"), false)
            assertTrue(panel.hex, panel.luminance > 0.003 && panel.r == panel.g && panel.g == panel.b)
            val pale = set.swatch(palette, light = true).first
            assertTrue(pale.hex, pale.r == pale.g && pale.g == pale.b && pale.r > 0xF0)
        }
    }

    @Test
    fun charcoalIsTheLogosWarmCharcoal() {
        val charcoal = ThemePalettes.Classic.find("Charcoal")
        val (ground, surface) = ThemePalettes.Classic.swatch(charcoal, light = false)
        assertTrue(ground.hex, OkLab.contrast(ground.luminance, Rgb.of("#17110E").luminance) < 1.12)
        assertTrue(surface.hex, OkLab.contrast(surface.luminance, Rgb.of("#221B17").luminance) < 1.12)
        assertTrue(OkLab.lch(ground).third in 35.0..75.0)
    }

    /** Desktop 1.14.2's AccentHue: the accent's hue at the color's own luminance and chroma; a neutral stays. */
    @Test
    fun inHueKeepsLuminanceAndTakesTheSwatchesHue() {
        val green = Rgb.of("#30A46C")
        for (c in Samples) {
            val mapped = PaletteTone.inHue(c, green)
            assertTrue("${c.hex} -> ${mapped.hex}", OkLab.contrast(mapped.luminance, c.luminance) < 1.02)
            val (_, chroma, hue) = OkLab.lch(mapped)
            if (chroma > 0.02 && mapped.luminance > 0.003) {
                val off = abs(((hue - OkLab.lch(green).third + 540) % 360) - 180)
                assertTrue("${c.hex} -> ${mapped.hex}: $hue", off < 12)
            }
        }
        assertEquals(Rgb.of("#FFFFFF"), PaletteTone.inHue(Rgb.of("#FFFFFF"), green))
    }

    // ---- the pick, per theme ----

    @Test
    fun eachThemeWearsItsOwnPickAndAnUnknownIdIsItsOwn() {
        NixieTheme.register(NixieThemeSpec(NixieThemeId.DriveIn, DriveInLike, NixieSlots()))
        NixieTheme.register(NixieThemeSpec(NixieThemeId.Cinematic, DriveInLike, NixieSlots()))
        NixieTheme.use(NixieThemeId.DriveIn)
        assertEquals("Sunset", NixieTheme.pickedPalette?.id)
        val own = NixieTheme.tokens
        assertSame("the theme's own: the tokens as they are", DriveInLike, own)

        NixieTheme.pickPalette(NixieThemeId.DriveIn, "Midnight")
        val midnight = ThemePalettes.DriveIn.find("Midnight")
        assertEquals("Midnight", NixieTheme.pickedPalette?.id)
        assertEquals(midnight.map(DriveInLike.void), NixieTheme.tokens.void)
        assertEquals(midnight.map(DriveInLike.ice), NixieTheme.tokens.ice)
        assertEquals("glass keeps its alpha", DriveInLike.glassFill.alpha, NixieTheme.tokens.glassFill.alpha, 0.002f)
        assertEquals("the accent stays", DriveInLike.accentMain, NixieTheme.tokens.accentMain)
        assertEquals("the focus frame stays", DriveInLike.focus, NixieTheme.tokens.focus)
        assertNotEquals(DriveInLike.void, NixieTheme.tokens.void)
        assertEquals(midnight.map(Color(0xFF2A0814)), NixieTheme.paletteColor(NixieThemeId.DriveIn, Color(0xFF2A0814)))

        NixieTheme.use(NixieThemeId.Cinematic)
        assertEquals("Cinematic keeps its own", "Velvet", NixieTheme.pickedPalette?.id)
        assertSame(DriveInLike, NixieTheme.tokens)
        assertEquals(Color(0xFF2A0814), NixieTheme.paletteColor(NixieThemeId.Cinematic, Color(0xFF2A0814)))
        NixieTheme.pickPalette(NixieThemeId.Cinematic, "Midnight") // Drive-in's, not Cinematic's
        assertEquals("Velvet", NixieTheme.pickedPalette?.id)
        NixieTheme.pickPalette(NixieThemeId.Glacier, "Slate")
        assertNull(NixieTheme.pickedPalette(NixieThemeId.Glacier))

        NixieTheme.use(NixieThemeId.DriveIn)
        assertEquals("Midnight", NixieTheme.pickedPalette?.id)
        NixieTheme.pickPalette(NixieThemeId.DriveIn, null)
        assertSame(DriveInLike, NixieTheme.tokens)
    }

    private fun distance(a: Rgb, b: Rgb): Double {
        val (la, ca, ha) = OkLab.lch(a)
        val (lb, cb, hb) = OkLab.lch(b)
        fun r(h: Double) = h * Math.PI / 180
        val da = ca * cos(r(ha)) - cb * cos(r(hb))
        val db = ca * sin(r(ha)) - cb * sin(r(hb))
        return sqrt((la - lb) * (la - lb) + da * da + db * db)
    }

    private companion object {
        val DriveInLike = NixieTokens(
            void = Color(0xFF1A0710),
            deep = Color(0xFF2A0814),
            glassFill = Color(0x17FFDCD2),
            ice = Color(0xFFF8EFF0),
            mist = Color(0xFFD9C6C8),
            accentMain = Color(0xFFF96985),
            focus = FocusLook(Color(0xFFFFF4EE), Color(0xFFF96985), innerWidth = 2.dp, glowWidth = 12.dp),
            ground = Color(0xFF12040A),
        )

        /** Desktop's samples: the themes' own colors, dark and light, that palettes recolor. */
        val Samples = listOf(
            "#170508", "#1A0710", "#2A1217", "#34181D", "#2A0814", "#130409", "#4A1830", "#160610", "#2A0C18",
            "#F8EFF0", "#D9C6C8", "#A88F92", "#F7AA9C", "#FFF6F3", "#FCEAE8", "#FBEFEA", "#2D0F16", "#633A41",
            "#FCE8E4", "#500723",
        ).map(Rgb::of)

        /** theme, palette, side, ground, surface: desktop 1.14's chips. */
        val DesktopSwatches = listOf(
            "DriveIn Sunset D #1A0710 #2A0814",
            "DriveIn Sunset L #FBEFEA #2A0814",
            "DriveIn Dusk D #12091C #1D0C2D",
            "DriveIn Dusk L #F4EFFB #1D0C2D",
            "DriveIn Diner D #200D07 #2D0F05",
            "DriveIn Diner L #FAF1DB #2D0F05",
            "DriveIn Midnight D #020408 #090D18",
            "DriveIn Midnight L #F0F1F6 #090D18",
            "Cinematic Velvet D #1A0710 #2A0F19",
            "Cinematic Velvet L #FFF6F3 #3A1A22",
            "Cinematic Noir D #000000 #0D0D0D",
            "Cinematic Noir L #F8F8F8 #1D1D1D",
            "Cinematic Sepia D #191107 #24190D",
            "Cinematic Sepia L #FFF7E9 #302416",
            "Cinematic Steel D #0E171D #122027",
            "Cinematic Steel L #F5F8FB #1C2A33",
            "Editorial Rose D #160610 #2A0C18",
            "Editorial Rose L #FFF6F3 #FCE8E4",
            "Editorial Paper D #130D03 #201704",
            "Editorial Paper L #FDF9EA #F2EDDF",
            "Editorial Ink D #030716 #07142C",
            "Editorial Ink L #F4F8FF #E4EDFC",
            "Editorial Graphite D #141516 #1B1D20",
            "Editorial Graphite L #F7F8F8 #EBECEE",
            "Classic Plum D #170508 #2A1217",
            "Classic Plum L #FDF2F1 #FCEAE7",
            "Classic Charcoal D #16110E #231D19",
            "Classic Charcoal L #F9F4EA #F2EDE4",
            "Classic Oled D #000000 #0D0D0D",
            "Classic Oled L #F4F4F4 #EEEEEE",
            "Classic Slate D #0E151D #17202B",
            "Classic Slate L #F1F5F9 #E9EEF6",
        )

        /** palette, the theme's color, on the dark side, on the light side: desktop 1.14's maps. */
        val DesktopMaps = listOf(
            "Dusk #1A0710 #12091C #12091C",
            "Dusk #12040A #0C0514 #0C0514",
            "Dusk #2A0814 #1D0C2D #1D0C2D",
            "Dusk #F8EFF0 #F3F0F7 #F3F0F7",
            "Dusk #D9C6C8 #CEC8D8 #CEC8D8",
            "Dusk #2E0A1C #210F32 #210F32",
            "Dusk #6A1736 #442E5B #442E5B",
            "Dusk #D0475E #856EA1 #856EA1",
            "Dusk #3A0B1E #29123D #29123D",
            "Dusk #FFDCD2 #EBDEFE #EBDEFE",
            "Dusk #160610 #100719 #100719",
            "Dusk #2A0C18 #1E0F2D #1E0F2D",
            "Diner #1A0710 #200D07 #200D07",
            "Diner #12040A #190A06 #190A06",
            "Diner #2A0814 #2D0F05 #2D0F05",
            "Diner #F8EFF0 #F7F0ED #FAF0DB",
            "Diner #D9C6C8 #D7C7C2 #D7C7C2",
            "Diner #2E0A1C #321106 #321106",
            "Diner #6A1736 #5D2B18 #5D2B18",
            "Diner #D0475E #A36A55 #A36A55",
            "Diner #3A0B1E #3C1305 #3C1305",
            "Diner #FFDCD2 #FCDDD3 #EEE3C8",
            "Diner #160610 #1D0C06 #1D0C06",
            "Diner #2A0C18 #2D1209 #2D1209",
            "Midnight #1A0710 #020408 #020408",
            "Midnight #12040A #000000 #000000",
            "Midnight #2A0814 #090D18 #090D18",
            "Midnight #F8EFF0 #F0F1F4 #F0F1F4",
            "Midnight #D9C6C8 #C8CBD0 #C8CBD0",
            "Midnight #2E0A1C #0C111D #0C111D",
            "Midnight #6A1736 #2F3646 #2F3646",
            "Midnight #D0475E #70788A #70788A",
            "Midnight #3A0B1E #121827 #121827",
            "Midnight #FFDCD2 #DEE4EF #DEE4EF",
            "Midnight #160610 #010104 #010104",
            "Midnight #2A0C18 #0C101A #0C101A",
            "Noir #1A0710 #000000 #000000",
            "Noir #12040A #000000 #000000",
            "Noir #2A0814 #070707 #070707",
            "Noir #F8EFF0 #F1F1F1 #F1F1F1",
            "Noir #D9C6C8 #CACACA #CACACA",
            "Noir #2E0A1C #0C0C0C #0C0C0C",
            "Noir #6A1736 #343434 #343434",
            "Noir #D0475E #787878 #787878",
            "Noir #3A0B1E #151515 #151515",
            "Noir #FFDCD2 #E3E3E3 #E3E3E3",
            "Noir #160610 #000000 #000000",
            "Noir #2A0C18 #0B0B0B #0B0B0B",
            "Sepia #1A0710 #191107 #191107",
            "Sepia #12040A #130D06 #130D06",
            "Sepia #2A0814 #231506 #231506",
            "Sepia #F8EFF0 #F4F1ED #FBF0DD",
            "Sepia #D9C6C8 #D0C9C2 #D0C9C2",
            "Sepia #2E0A1C #261806 #261806",
            "Sepia #6A1736 #483623 #483623",
            "Sepia #D0475E #88755F #88755F",
            "Sepia #3A0B1E #2C1D09 #2C1D09",
            "Sepia #FFDCD2 #EFE1D3 #EEE2D0",
            "Sepia #160610 #170F07 #170F07",
            "Sepia #2A0C18 #241709 #241709",
            "Steel #1A0710 #0E171D #0E171D",
            "Steel #12040A #0B1418 #0B1418",
            "Steel #2A0814 #0D1D27 #0D1D27",
            "Steel #F8EFF0 #EEF2F4 #EEF2F4",
            "Steel #D9C6C8 #C4CCD0 #C4CCD0",
            "Steel #2E0A1C #0E2029 #0E2029",
            "Steel #6A1736 #2B3D47 #2B3D47",
            "Steel #D0475E #677B87 #677B87",
            "Steel #3A0B1E #13242F #13242F",
            "Steel #FFDCD2 #D6E6EF #D6E6EF",
            "Steel #160610 #0D161B #0D161B",
            "Steel #2A0C18 #101F27 #101F27",
            "Paper #1A0710 #150F04 #150F04",
            "Paper #12040A #100A02 #100A02",
            "Paper #2A0814 #1E1503 #1E1503",
            "Paper #F8EFF0 #F5F2ED #F7F2E4",
            "Paper #D9C6C8 #CFCAC0 #CFCAC0",
            "Paper #2E0A1C #211805 #211805",
            "Paper #6A1736 #413823 #413823",
            "Paper #D0475E #817761 #817761",
            "Paper #3A0B1E #261D0A #261D0A",
            "Paper #FFDCD2 #EDE4CF #EBE5CF",
            "Paper #160610 #130D03 #130D03",
            "Paper #2A0C18 #201704 #201704",
            "Ink #1A0710 #030A1A #030A1A",
            "Ink #12040A #010410 #010410",
            "Ink #2A0814 #05112C #05112C",
            "Ink #F8EFF0 #EEF1F8 #EEF1F8",
            "Ink #D9C6C8 #C3CBD9 #C3CBD9",
            "Ink #2E0A1C #061531 #061531",
            "Ink #6A1736 #263757 #263757",
            "Ink #D0475E #65799C #65799C",
            "Ink #3A0B1E #0B1B37 #0B1B37",
            "Ink #FFDCD2 #D6E4FF #D6E4FF",
            "Ink #160610 #030716 #030716",
            "Ink #2A0C18 #07142C #07142C",
            "Graphite #1A0710 #151618 #151618",
            "Graphite #12040A #111314 #111314",
            "Graphite #2A0814 #191C1E #191C1E",
            "Graphite #F8EFF0 #F1F1F2 #F1F1F2",
            "Graphite #D9C6C8 #C9CBCC #C9CBCC",
            "Graphite #2E0A1C #1C1E20 #1C1E20",
            "Graphite #6A1736 #383B3D #383B3D",
            "Graphite #D0475E #76787C #76787C",
            "Graphite #3A0B1E #202325 #202325",
            "Graphite #FFDCD2 #E1E4E6 #E1E4E6",
            "Graphite #160610 #141516 #141516",
            "Graphite #2A0C18 #1B1D20 #1B1D20",
            "Charcoal #1A0710 #191310 #191310",
            "Charcoal #12040A #14100D #14100D",
            "Charcoal #2A0814 #211812 #211812",
            "Charcoal #F8EFF0 #F3F1EF #F5F1E7",
            "Charcoal #D9C6C8 #CECAC7 #CECAC7",
            "Charcoal #2E0A1C #241A14 #241A14",
            "Charcoal #6A1736 #433830 #433830",
            "Charcoal #D0475E #82766D #82766D",
            "Charcoal #3A0B1E #2A1F19 #2A1F19",
            "Charcoal #FFDCD2 #EAE2DC #E8E3D9",
            "Charcoal #160610 #16120E #16120E",
            "Charcoal #2A0C18 #211A15 #211A15",
            "Oled #1A0710 #000000 #000000",
            "Oled #12040A #000000 #000000",
            "Oled #2A0814 #040404 #040404",
            "Oled #F8EFF0 #F1F1F1 #F1F1F1",
            "Oled #D9C6C8 #CACACA #CACACA",
            "Oled #2E0A1C #090909 #090909",
            "Oled #6A1736 #343434 #343434",
            "Oled #D0475E #787878 #787878",
            "Oled #3A0B1E #131313 #131313",
            "Oled #FFDCD2 #E3E3E3 #E3E3E3",
            "Oled #160610 #000000 #000000",
            "Oled #2A0C18 #070707 #070707",
            "Slate #1A0710 #0F1720 #0F1720",
            "Slate #12040A #0D131B #0D131B",
            "Slate #2A0814 #101C2B #101C2B",
            "Slate #F8EFF0 #EFF1F5 #EFF1F5",
            "Slate #D9C6C8 #C5CBD3 #C5CBD3",
            "Slate #2E0A1C #121F2E #121F2E",
            "Slate #6A1736 #2E3C4D #2E3C4D",
            "Slate #D0475E #6A798D #6A798D",
            "Slate #3A0B1E #172333 #172333",
            "Slate #FFDCD2 #D9E5F4 #D9E5F4",
            "Slate #160610 #0F151E #0F151E",
            "Slate #2A0C18 #131E2B #131E2B",
        )
    }
}
