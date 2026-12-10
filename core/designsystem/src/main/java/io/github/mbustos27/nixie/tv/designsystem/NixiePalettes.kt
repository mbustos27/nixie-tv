// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// The palettes are data (hues, chroma, lifts) and the color math is Björn Ottosson's published matrices.
@file:Suppress("MagicNumber")

package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isUnspecified
import androidx.compose.ui.graphics.toArgb
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/** An sRGB color, 8 bits a channel (desktop's `Rgb`): a palette maps a color to the same bytes in both apps. */
data class Rgb(
    val r: Int,
    val g: Int,
    val b: Int,
) {
    val hex: String get() = "#%02X%02X%02X".format(r, g, b)

    /** WCAG relative luminance. */
    val luminance: Double get() = OkLab.luminance(OkLab.srgbToLinear(r), OkLab.srgbToLinear(g), OkLab.srgbToLinear(b))

    /** As a Compose color at [alpha] (0 to 1). */
    fun toColor(alpha: Float = 1f): Color = Color(r, g, b).copy(alpha = alpha)

    companion object {
        /** "#RRGGBB". */
        fun of(hex: String): Rgb =
            Rgb(hex.substring(1, 3).toInt(16), hex.substring(3, 5).toInt(16), hex.substring(5, 7).toInt(16))

        /** A Compose color's red, green and blue (its alpha dropped). */
        fun of(color: Color): Rgb = color.toArgb().let { Rgb((it shr 16) and 0xFF, (it shr 8) and 0xFF, it and 0xFF) }
    }
}

/** OKLab / OKLCH and WCAG luminance, as desktop's `OkLab` (https://bottosson.github.io/posts/oklab/). */
object OkLab {
    fun srgbToLinear(value: Int): Double {
        val v = value / 255.0
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    fun luminance(
        r: Double,
        g: Double,
        b: Double,
    ): Double = 0.2126 * r + 0.7152 * g + 0.0722 * b

    /** WCAG contrast ratio of two relative luminances. */
    fun contrast(y1: Double, y2: Double): Double = (maxOf(y1, y2) + 0.05) / (minOf(y1, y2) + 0.05)

    /** OKLCH of an sRGB color: lightness, chroma, hue in degrees. */
    fun lch(c: Rgb): Triple<Double, Double, Double> =
        fromLinear(srgbToLinear(c.r), srgbToLinear(c.g), srgbToLinear(c.b))

    fun fromLinear(
        r: Double,
        g: Double,
        b: Double,
    ): Triple<Double, Double, Double> {
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val lightness = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        val h = atan2(bb, a) * 180 / Math.PI
        return Triple(lightness, sqrt(a * a + bb * bb), if (h < 0) h + 360 else h)
    }

    private fun toLinear(
        lightness: Double,
        chroma: Double,
        hue: Double,
    ): DoubleArray {
        val a = chroma * cos(hue * Math.PI / 180)
        val b = chroma * sin(hue * Math.PI / 180)
        val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return doubleArrayOf(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        )
    }

    private fun inGamut(c: DoubleArray): Boolean = c.all { it >= -0.0005 && it <= 1.0005 }

    /** The sRGB color at this lightness, chroma and hue; chroma is lowered (never the lightness) to fit the gamut. */
    fun toRgb(
        lightness: Double,
        chroma: Double,
        hue: Double,
    ): Rgb {
        val l = lightness.coerceIn(0.0, 1.0)
        var lo = 0.0
        var hi = maxOf(chroma, 0.0)
        if (inGamut(toLinear(l, hi, hue))) {
            lo = hi
        } else {
            repeat(24) {
                val mid = (lo + hi) / 2
                if (inGamut(toLinear(l, mid, hue))) lo = mid else hi = mid
            }
        }
        val c = toLinear(l, lo, hue)
        return Rgb(encode(c[0]), encode(c[1]), encode(c[2]))
    }

    // .NET's Math.Round rounds a half to even, as kotlin.math.round does.
    private fun encode(linear: Double): Int {
        var v = linear.coerceIn(0.0, 1.0)
        v = if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055
        return round(v * 255).toInt()
    }
}

/**
 * TV 1.3 (desktop 1.14's `PaletteTone`, ported as it is): how a palette recolors a theme. A theme's own colors (its
 * grounds, surfaces, glass, borders, scrims and the neutral text on them) each go to [hue], their chroma scaled by
 * [chromaScale] (at most [chromaMax]), at the SAME relative luminance they had: so every contrast between two of them,
 * and between one of them and anything a palette leaves alone (the accent, the decoration, pictures), is what it was.
 * Only then do the lifts move the luminance: [darkLift] for the dark colors (negative is darker, down to pure black),
 * [lightLift] for the light ones. A neutral (white, black, a gray) is left alone. [paleHue] and [paleChroma] are the
 * light side's pale colors' own (TV is dark only; kept so both apps map every color alike).
 */
data class PaletteTone(
    val hue: Double,
    val chromaScale: Double,
    val chromaMax: Double,
    val darkLift: Double = 0.0,
    val lightLift: Double = 0.0,
    val paleHue: Double? = null,
    val paleChroma: Double = 0.0,
) {
    /** [color] in this tone on a side (a neutral as it is). */
    fun map(color: Rgb, light: Boolean = false): Rgb {
        val chroma = OkLab.lch(color).second
        if (chroma < NEUTRAL_CHROMA) return color
        val y = color.luminance
        val target = (y + darkLift * darkWeight(y) + lightLift * lightWeight(y)).coerceIn(0.0, 1.0)
        var c = minOf(chroma * chromaScale, chromaMax)
        var h = hue
        if (light && y >= PALE_FROM) {
            c = maxOf(c, paleChroma)
            h = paleHue ?: hue
        }
        return atLuminance(target, c, h)
    }

    companion object {
        /** Below this OKLCH chroma a color is a neutral (white, black, a gray): no palette recolors it. */
        const val NEUTRAL_CHROMA = 0.004

        /** A dark color up to this luminance takes the whole dark lift (grounds, panels and tiles are under 0.03). */
        const val DARK_FULL = 0.03

        /** From this luminance on, a color takes none of the dark lift (the dimmest text is about 0.3). */
        const val DARK_NONE = 0.12

        /** A light color from this luminance on takes the whole light lift. */
        const val LIGHT_FULL = 0.80

        /** Up to this luminance a color takes none of the light lift. */
        const val LIGHT_NONE = 0.60

        /** From this luminance on, a color of the light side takes the pale hue and chroma. */
        const val PALE_FROM = 0.70

        fun darkWeight(y: Double): Double = when {
            y <= DARK_FULL -> 1.0
            y >= DARK_NONE -> 0.0
            else -> (DARK_NONE - y) / (DARK_NONE - DARK_FULL)
        }

        fun lightWeight(y: Double): Double = when {
            y >= LIGHT_FULL -> 1.0
            y <= LIGHT_NONE -> 0.0
            else -> (y - LIGHT_NONE) / (LIGHT_FULL - LIGHT_NONE)
        }

        /**
         * The sRGB color of OKLCH [chroma] and [hue] (chroma lowered to fit the gamut) whose relative luminance is
         * nearest [target]: black at 0, white at 1.
         */
        fun atLuminance(
            target: Double,
            chroma: Double,
            hue: Double,
        ): Rgb {
            if (target <= 0) return Rgb(0, 0, 0)
            if (target >= 1) return Rgb(0xFF, 0xFF, 0xFF)
            var lo = 0.0
            var hi = 1.0
            repeat(40) {
                val mid = (lo + hi) / 2
                if (OkLab.toRgb(mid, chroma, hue).luminance < target) lo = mid else hi = mid
            }
            val below = OkLab.toRgb(lo, chroma, hue)
            val above = OkLab.toRgb(hi, chroma, hue)
            return if (abs(below.luminance - target) <= abs(above.luminance - target)) below else above
        }

        /**
         * Desktop 1.14.2's `AccentHue.Map`: [own] in [swatch]'s OKLCH hue, at its own luminance and chroma
         * (lowered only to fit sRGB); a neutral as it is. TV 1.3: Drive-in's drawn scene in the accent's hue.
         */
        fun inHue(own: Rgb, swatch: Rgb): Rgb {
            val chroma = OkLab.lch(own).second
            if (chroma < NEUTRAL_CHROMA) return own
            return atLuminance(own.luminance, chroma, OkLab.lch(swatch).third)
        }
    }
}

/**
 * TV 1.3 (desktop 1.14): one palette of a theme (Settings > Appearance > Palette): its [id] (what the device keeps;
 * never rename one), its [name] (under its chip), a sentence saying what it looks like, and its [tone]. The theme's
 * first palette is the theme as it has always been: [tone] null, nothing recolored.
 */
class ThemePalette(
    val id: String,
    val name: String,
    val description: String,
    val tone: PaletteTone?,
) {
    /** The theme as it is (its first palette, the default). */
    val isThemeOwn: Boolean get() = tone == null

    private val cache = ConcurrentHashMap<Int, Int>()

    /** [color] of a side in this palette (as it is in the theme's own). */
    fun map(color: Rgb, light: Boolean = false): Rgb = tone?.map(color, light) ?: color

    /**
     * A Compose color (the dark side, as TV is) in this palette, its alpha kept; [Color.Unspecified] stays. Remembered
     * per color, so drawing a frame costs a lookup.
     */
    fun map(color: Color): Color {
        if (tone == null || color.isUnspecified) return color
        val argb = color.toArgb()
        val rgb = argb and 0xFFFFFF
        val mapped = cache.getOrPut(rgb) {
            val c = map(Rgb((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF))
            (c.r shl 16) or (c.g shl 8) or c.b
        }
        return if (mapped == rgb) color else Color(mapped or (argb and 0xFF000000.toInt()))
    }

    override fun toString(): String = name
}

/**
 * TV 1.3 (desktop 1.14.3): a color moved into an accent's hue at its own luminance and chroma ([PaletteTone.inHue]),
 * its alpha kept, remembered per color and accent so a frame costs a lookup. Drive-in's drawn scene uses it.
 */
object NixieHue {
    private val cache = ConcurrentHashMap<Long, Int>()

    fun inHue(own: Color, swatch: Color): Color {
        if (own.isUnspecified) return own
        val argb = own.toArgb()
        val rgb = argb and 0xFFFFFF
        val key = (rgb.toLong() shl 24) or (swatch.toArgb() and 0xFFFFFF).toLong()
        val mapped = cache.getOrPut(key) {
            val c = PaletteTone.inHue(Rgb((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF), Rgb.of(swatch))
            (c.r shl 16) or (c.g shl 8) or c.b
        }
        return if (mapped == rgb) own else Color(mapped or (argb and 0xFF000000.toInt()))
    }
}

/** The two colors a palette's chip shows for a side, as the theme has them: its page's ground and a surface on it. */
data class PaletteSwatchSource(val ground: Rgb, val surface: Rgb)

/** A theme's palettes, its first the default, and what its chips are drawn from on each side. */
class ThemePaletteSet(
    /** The theme's id, as desktop's `LayoutThemeId` names it ("DriveIn"), the key the pick is saved under. */
    val themeId: String,
    /** The theme's name as Settings shows it ("Drive-in"). */
    val themeName: String,
    val dark: PaletteSwatchSource,
    val light: PaletteSwatchSource,
    /** Every palette, in the picker's order: the theme's own (the default) first. */
    val all: List<ThemePalette>,
) {
    /** The theme's own palette, what a theme never given a pick shows. */
    val default: ThemePalette get() = all[0]

    /** The palette with this id (any case); null, blank or an id this theme has no palette for is [default]. */
    fun find(id: String?): ThemePalette {
        if (id.isNullOrBlank()) return default
        val trimmed = id.trim()
        return all.firstOrNull { it.id.equals(trimmed, ignoreCase = true) } ?: default
    }

    /** The chip's two colors for [palette] on a side. */
    fun swatch(palette: ThemePalette, light: Boolean = false): Pair<Rgb, Rgb> {
        val source = if (light) this.light else dark
        return palette.map(source.ground, light) to palette.map(source.surface, light)
    }
}

/**
 * TV 1.3 (desktop 1.14, the owner, 2026-12-09: "we should have different theme color variations"): the palettes of each
 * theme, the same ids, names, sentences and tones as Nixie for Windows (ThemePalettes.cs; ThemePalettesTest pins
 * them, and desktop's ThemePalettesTests the same). Each theme has four: its own look first (the default), then three
 * that change its backgrounds, surfaces, glass, borders and scrims, never the accent, the decoration, pictures or the
 * player. Classic's are desktop's (TV has no Classic; kept so the data is one list in both apps).
 */
object ThemePalettes {
    val Classic = ThemePaletteSet(
        "Classic",
        "Classic",
        // desktop's NixiePalette.Build(DefaultHue) Background and GlassTint, dark and light
        PaletteSwatchSource(Rgb.of("#170508"), Rgb.of("#2A1217")),
        PaletteSwatchSource(Rgb.of("#FDF2F1"), Rgb.of("#FCEAE7")),
        listOf(
            ThemePalette("Plum", "Plum (default)", "Deep plum glass, as Classic has always been.", null),
            ThemePalette(
                "Charcoal",
                "Charcoal",
                "Warm charcoal, the color behind Nixie's logo; warm stone in the light theme.",
                PaletteTone(55.0, 0.30, 0.02, darkLift = 0.003, paleHue = 88.0, paleChroma = 0.014),
            ),
            ThemePalette(
                "Oled",
                "OLED black",
                "Pure black behind everything, for OLED screens; neutral white in the light theme.",
                PaletteTone(0.0, 0.0, 0.0, darkLift = -0.006),
            ),
            ThemePalette("Slate", "Slate", "Cool blue-gray.", PaletteTone(255.0, 0.6, 0.035, darkLift = 0.004)),
        ),
    )

    val DriveIn = ThemePaletteSet(
        "DriveIn",
        "Drive-in",
        PaletteSwatchSource(Rgb.of("#1A0710"), Rgb.of("#2A0814")),
        PaletteSwatchSource(Rgb.of("#FBEFEA"), Rgb.of("#2A0814")),
        listOf(
            ThemePalette("Sunset", "Sunset (default)", "Maroon dusk, as Drive-in has always been.", null),
            ThemePalette("Dusk", "Dusk", "Deep purple, the sky after the sun is gone.", PaletteTone(305.0, 1.1, 0.08)),
            ThemePalette(
                "Diner",
                "Diner",
                "Warm red-brown, like a roadside diner's booths; cream in the light theme.",
                PaletteTone(40.0, 0.9, 0.08, darkLift = 0.002, paleHue = 88.0, paleChroma = 0.03),
            ),
            ThemePalette(
                "Midnight",
                "Midnight",
                "Near black with a little blue.",
                PaletteTone(265.0, 0.4, 0.03, darkLift = -0.003),
            ),
        ),
    )

    val Cinematic = ThemePaletteSet(
        "Cinematic",
        "Cinematic",
        PaletteSwatchSource(Rgb.of("#1A0710"), Rgb.of("#2A0F19")),
        PaletteSwatchSource(Rgb.of("#FFF6F3"), Rgb.of("#3A1A22")),
        listOf(
            ThemePalette("Velvet", "Velvet (default)", "Theater velvet, as Cinematic has always been.", null),
            ThemePalette(
                "Noir",
                "Noir",
                "Pure black, like a dark theater.",
                PaletteTone(0.0, 0.0, 0.0, darkLift = -0.005),
            ),
            ThemePalette(
                "Sepia",
                "Sepia",
                "Warm brown, like an old print.",
                PaletteTone(70.0, 0.6, 0.04, darkLift = 0.002, paleHue = 80.0, paleChroma = 0.028),
            ),
            ThemePalette("Steel", "Steel", "Cool gray-blue.", PaletteTone(235.0, 0.5, 0.03, darkLift = 0.004)),
        ),
    )

    val Editorial = ThemePaletteSet(
        "Editorial",
        "Editorial",
        PaletteSwatchSource(Rgb.of("#160610"), Rgb.of("#2A0C18")),
        PaletteSwatchSource(Rgb.of("#FFF6F3"), Rgb.of("#FCE8E4")),
        listOf(
            ThemePalette("Rose", "Rose (default)", "Dusky rose, as Editorial has always been.", null),
            ThemePalette(
                "Paper",
                "Paper",
                "Warm off-white paper in the light theme, warm brown in the dark one.",
                PaletteTone(85.0, 0.7, 0.035, darkLift = 0.001, lightLift = 0.01, paleHue = 92.0, paleChroma = 0.02),
            ),
            ThemePalette("Ink", "Ink", "Deep blue-black.", PaletteTone(262.0, 1.0, 0.06, darkLift = -0.001)),
            ThemePalette("Graphite", "Graphite", "Neutral gray.", PaletteTone(250.0, 0.1, 0.006, darkLift = 0.004)),
        ),
    )

    /** Every theme's palettes, in desktop's order (Drive-in, Cinematic, Editorial, Classic). */
    val all: List<ThemePaletteSet> = listOf(DriveIn, Cinematic, Editorial, Classic)

    /** The palettes of the theme with this id (any case); Classic's for any other, as desktop. */
    fun forTheme(themeId: String?): ThemePaletteSet =
        all.firstOrNull { it.themeId.equals(themeId?.trim(), ignoreCase = true) } ?: Classic

    /** A TV theme's palettes; null for Glacier's own look, which has none. */
    fun of(id: NixieThemeId): ThemePaletteSet? = when (id) {
        NixieThemeId.DriveIn -> DriveIn
        NixieThemeId.Cinematic -> Cinematic
        NixieThemeId.Editorial -> Editorial
        NixieThemeId.Glacier -> null
    }
}
