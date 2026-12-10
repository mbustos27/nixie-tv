// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv

import android.app.Application
import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import io.github.mbustos27.nixie.tv.designsystem.NixieAccent
import io.github.mbustos27.nixie.tv.designsystem.NixieAccentHue
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.theme.cinematic.CinematicPalette
import io.github.mbustos27.nixie.tv.theme.drivein.DriveInPalette
import io.github.mbustos27.nixie.tv.theme.editorial.EditorialPalette
import io.github.mbustos27.nixie.tv.theme.editorial.PrintTone
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.3 (with desktop 1.14.2, the owner on Editorial with Nixie: "the pink top bar is still there"): under any
 * accent but "Theme's own", no color a theme draws in its own accent hue (pink, rose, coral, peach: OKLCH hue 20
 * +/- 32 at chroma 0.045 or more, desktop's AccentXamlTests.ThemeAccentHues) is left: the rules and lines, kickers
 * and numbers, rims, bulbs, glows, the horizon and the print tone all take the accent's hue. What stays is listed
 * below with why, and may be drawn only where it is listed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemeAccentHueTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun install() = NixieThemes.install(context)

    @After
    fun takeOff() {
        NixieTheme.forgetAccents()
        NixieTheme.use(NixieThemeId.Glacier)
    }

    /** Every color each theme's palette gives, read under accents far from the theme's own hue. */
    @Test
    fun noPaletteColorKeepsTheThemesOwnHueUnderAnotherAccent() {
        val problems = mutableListOf<String>()
        var seen = 0
        for ((id, palette) in PALETTES) {
            NixieThemes.choose(context, id)
            for (accent in FAR) {
                NixieThemes.chooseAccent(context, accent)
                for ((name, color) in colors(palette)) {
                    val key = "${palette.javaClass.simpleName}.$name"
                    if (!inThemeHue(color)) continue
                    seen++
                    if (key !in LEFT) problems += "$key ${hex(color)} under ${accent.name}"
                }
            }
            // Nixie sits next to the family (its hue is 52 degrees): no pink left there, in the gate's narrower window
            NixieThemes.chooseAccent(context, NixieAccent.Nixie)
            for ((name, color) in colors(palette)) {
                val key = "${palette.javaClass.simpleName}.$name"
                if (inPink(color) && key !in LEFT) problems += "$key ${hex(color)} still pink under Nixie"
            }
        }
        assertTrue("the palettes were read (${PALETTES.size})", seen > 0)
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    /** "Theme's own" is the theme as it was: every color in its own hue, the print tone included. */
    @Test
    fun theThemesOwnLeavesEveryColor() {
        NixieThemes.choose(context, NixieThemeId.Editorial)
        NixieThemes.chooseAccent(context, null)
        assertEquals(Color(0xFFF7AA9C), EditorialPalette.Kicker)
        assertEquals(Color(0xFFD07A8E), PrintTone)
        NixieThemes.choose(context, NixieThemeId.DriveIn)
        NixieThemes.chooseAccent(context, null)
        assertEquals(Color(0xFF4A1830), DriveInPalette.BoardRim)
        NixieThemes.choose(context, NixieThemeId.Cinematic)
        NixieThemes.chooseAccent(context, null)
        assertEquals(Color(0xFFF96985), CinematicPalette.HorizonPink)
    }

    /** The print tone follows (an item page's picture printed in one ink), at the rose's lightness. */
    @Test
    fun editorialsPrintToneFollowsAtItsLightness() {
        NixieThemes.choose(context, NixieThemeId.Editorial)
        for (accent in FAR) {
            NixieThemes.chooseAccent(context, accent)
            assertTrue("${accent.name}: ${hex(PrintTone)}", !inThemeHue(PrintTone))
            val own = NixieAccentHue.luminance(Color(0xFFD07A8E))
            assertTrue(kotlin.math.abs(NixieAccentHue.luminance(PrintTone) - own) < 0.01)
        }
    }

    /**
     * Every color literal in the app's, the themes' and the design system's code in a theme's accent hue goes through
     * the accent's hue (a palette's `hued(`, `NixieTheme.inAccentHue(`) or is listed: a palette member in [LEFT], or a
     * file in [LEFT_FILES]. Each listed member is drawn only in the files listed with it.
     */
    @Test
    fun everyColorInCodeInAThemesHueFollowsOrIsListed() {
        val repo = File("").absoluteFile.let { if (File(it, "settings.gradle.kts").isFile) it else it.parentFile }
        val roots = listOf("app/src/main/java", "core/designsystem/src/main/java") +
            listOf("drivein", "cinematic", "editorial").map { "theme/$it/src/main/java" }
        val files = roots.flatMap { File(repo, it).walk().filter { f -> f.isFile && f.extension == "kt" }.toList() }
        check(files.size > 100) { "the sources were not found from ${File("").absolutePath}" }
        val problems = mutableListOf<String>()
        val listedFiles = mutableSetOf<String>()
        for (file in files) {
            val lines = file.readLines()
            val own = inOwn(lines)
            lines.forEachIndexed { i, line ->
                val inOwn = own[i]
                if (unmapped(line)) {
                    LEFT_FILES[file.name]?.let { listedFiles += file.name } ?: run {
                        val member = MEMBER.find(line)?.groupValues?.get(1)
                        val key = PALETTE_FILES[file.name]?.let { if (inOwn) "$it.Own.$member" else "$it.$member" }
                        if (key == null || key !in LEFT) problems += "${file.name}:${i + 1}: ${line.trim()}"
                    }
                }
            }
            problems += drawnOutside(file)
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
        assertEquals("every listed file still has such a color", LEFT_FILES.keys, listedFiles)
    }

    /** For each line, whether it sits in a palette's `object Own` (the theme's own values a palette reads through). */
    private fun inOwn(lines: List<String>): List<Boolean> {
        var inside = false
        return lines.map { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("object Own")) inside = true
            val here = inside
            if (inside && trimmed == "}") inside = false
            here
        }
    }

    /** A line with a color literal in a theme's hue that is not drawn through the accent's hue. */
    private fun unmapped(line: String): Boolean {
        if (MAPPED.any { line.contains(it) }) return false
        return LITERAL.findAll(line).any { inThemeHue(Color(it.groupValues[1].toLong(16))) }
    }

    /** Each listed member [file] draws outside the files listed with it. */
    private fun drawnOutside(file: File): List<String> {
        val lines = file.readLines().filterNot { line -> MAPPED.any { line.contains(it) } }
        return LEFT.filter { (key, left) ->
            val use = Regex("""\b${Regex.escape(key)}\b""")
            file.name !in left.files && lines.any { use.containsMatchIn(it) }
        }.map { (key, left) ->
            "${file.name} draws $key, kept in the theme's own hue (${left.why}) outside ${left.files}"
        }
    }

    private fun colors(palette: Any): List<Pair<String, Color>> = palette.javaClass.methods
        .filter { it.parameterCount == 0 && it.returnType == java.lang.Long.TYPE && it.name.startsWith("get") }
        .filter { !it.name.contains('$') }
        .map { it.name.removePrefix("get").substringBefore('-') to Color((it.invoke(palette) as Long).toULong()) }

    private class Left(val why: String, val files: Set<String>)

    private companion object {
        val PALETTES: List<Pair<NixieThemeId, Any>> = listOf(
            NixieThemeId.DriveIn to DriveInPalette,
            NixieThemeId.Cinematic to CinematicPalette,
            NixieThemeId.Editorial to EditorialPalette,
        )

        /** The swatches whose hue is clear of the family (and of its window's edge, 4 degrees): desktop's check. */
        val FAR = NixieAccent.entries.filter {
            NixieAccentHue.distance(NixieAccentHue.lch(it.main).third, HUE) > HALF + 4
        }

        const val HUE = 20.0
        const val HALF = 32.0
        const val CHROMA = 0.045

        /** Desktop's accent-nopink gate window, 330 to 35 degrees: pink, rose and coral, not Nixie's orange. */
        const val PINK_CENTRE = 2.5
        const val PINK_HALF = 32.5

        /** The calls that put a color in the accent's hue: a palette's `hued(`, NixieTheme's or Drive-in's. */
        val MAPPED = listOf("hued(", "inAccentHue(", "sceneGround(")

        val LITERAL = Regex("""0x([0-9A-Fa-f]{8})\b""")
        val MEMBER = Regex("""val (\w+)""")

        val PALETTE_FILES = mapOf(
            "DriveInPalette.kt" to "DriveInPalette",
            "CinematicPalette.kt" to "CinematicPalette",
            "EditorialPalette.kt" to "EditorialPalette",
        )

        /** Palette members left in the theme's own hue under any accent, why, and the only files that may draw them. */
        val LEFT: Map<String, Left> = mapOf(
            "DriveInPalette.Pink" to Left(
                "the accent itself, worn through NixieTheme.accent",
                setOf("DriveInTheme.kt"),
            ),
            "DriveInPalette.RoseLifted" to Left(
                "the accent's deep shade, through accentDeep",
                setOf("DriveInTheme.kt"),
            ),
            "DriveInPalette.Tile" to Left(
                "the boards' dark tiles: a ground",
                setOf("DriveInTheme.kt", "DriveInScreens.kt"),
            ),
            "DriveInPalette.Own.Tile" to Left(OWN_GROUND, setOf("DriveInTheme.kt", "DriveInScreens.kt")),
            "DriveInPalette.Own.BoardRim" to Left(
                "the boards' rim as the theme has it: worn as BoardRim (in the palette, then the accent's hue), and " +
                    "by the player only inside DriveInPalette.inAccentHue (the player keeps the theme's own palette)",
                emptySet(),
            ),
            "DriveInPalette.Own.BoardHairline" to Left(
                "the boards' hairline as the theme has it: worn only as BoardHairline (palette, then accent hue)",
                emptySet(),
            ),
            "DriveInPalette.Coral" to Left(SCENE, setOf("DriveInScene.kt")),
            "DriveInPalette.Sun" to Left(SCENE, setOf("DriveInScene.kt")),
            "DriveInPalette.Rose" to Left(SCENE, setOf("DriveInScene.kt")),
            "DriveInPalette.Crimson" to Left(SCENE, setOf("DriveInScene.kt")),
            "CinematicPalette.Pink" to Left(
                "the accent itself, worn through NixieTheme.accent",
                setOf("CinematicTheme.kt"),
            ),
            "CinematicPalette.DeepRose" to Left(
                "the accent's deep shade, through accentDeep",
                setOf("CinematicTheme.kt"),
            ),
            "CinematicPalette.ArtGround" to Left("the ground behind art before it loads", setOf("CinematicTheme.kt")),
            "CinematicPalette.Own.ArtGround" to Left(OWN_GROUND, setOf("CinematicTheme.kt")),
            "CinematicPalette.Sprocket" to Left(FILM, setOf("CinematicFilmstrip.kt")),
            "CinematicPalette.FrameTop" to Left(FILM, setOf("CinematicFilmstrip.kt")),
            "EditorialPalette.Pink" to Left(
                "the accent itself, worn through NixieTheme.accent",
                setOf("EditorialTheme.kt"),
            ),
            "EditorialPalette.AccentDeep" to Left(
                "the accent's deep shade, through accentDeep",
                setOf("EditorialTheme.kt"),
            ),
            "EditorialPalette.Panel" to Left(
                "the opaque panel: a ground",
                setOf("EditorialTheme.kt", "EditorialScreens.kt", "EditorialSlots.kt"),
            ),
            "EditorialPalette.Bar" to Left("the top bar's strip: the panel, a ground", setOf("EditorialSlots.kt")),
            "EditorialPalette.Own.Panel" to Left(OWN_GROUND, setOf("EditorialTheme.kt", "EditorialScreens.kt")),
            "EditorialPalette.Own.Bar" to Left(OWN_GROUND, emptySet()),
        )

        /** Files whose colors in a theme's hue stay under any accent, and why. */
        val LEFT_FILES: Map<String, String> = mapOf(
            "CinematicDusk.kt" to "the dusk still behind sign-in: a picture, as desktop's sign-in scenes",
            "NixieTubeInk.kt" to TUBE,
            "NixieAccent.kt" to "the swatches themselves (Red, Nixie)",
            "GlacierTokens.kt" to "Glacier's own accents (Alpenglow), worn only by Glacier's look",
            "LiveTvComponents.kt" to "live TV's red: \"live\" and \"recording\", a signal, not the theme's",
        )

        const val SCENE = "the scene's raw colors, drawn only in DriveInScene.kt and there only inside " +
            "DriveInPalette.inAccentHue/sceneGround (this scan and DriveInSceneColorsTest check every line)"
        const val OWN_GROUND = "a ground as the theme has it (its own palette): the tokens and the player read it, " +
            "everything else through the palette picked"
        const val FILM = "Quick Connect's filmstrip on sign-in: the film's own dark base, as desktop's sign-in scenes"
        const val TUBE = "the nixie tube's own glow: Quick Connect's readouts keep it (desktop's Drive-in readout); " +
            "the brand's tube is tinted to the accent as it is drawn (NixieTubeInk.glowingIn)"

        fun inThemeHue(color: Color): Boolean {
            val (_, c, h) = NixieAccentHue.lch(color)
            return c >= CHROMA && NixieAccentHue.distance(h, HUE) <= HALF
        }

        fun inPink(color: Color): Boolean {
            val (_, c, h) = NixieAccentHue.lch(color)
            return c >= CHROMA && NixieAccentHue.distance(h, PINK_CENTRE) <= PINK_HALF
        }

        fun hex(color: Color): String = "#%08X".format(color.value.shr(32).toLong())
    }
}
