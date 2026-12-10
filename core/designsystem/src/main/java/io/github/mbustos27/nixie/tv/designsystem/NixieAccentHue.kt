// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * TV 1.3: OKLCH measures for the accent's colors (desktop's OkLab, Bjorn Ottosson's matrices): a color's lightness,
 * chroma and hue, hue distance, WCAG luminance, and a color from OKLCH with its chroma lowered to fit sRGB. The tube's
 * glow ([NixieTubeInk]) is drawn with them, and the tests measure every mapped color with them. Moving a color into an
 * accent's hue is [NixieHue.inHue] (desktop's AccentHue, pinned byte for byte by ThemePalettesTest).
 */
object NixieAccentHue {
    /** OKLCH lightness, chroma and hue (degrees, 0 to 360) of an opaque sRGB color (alpha ignored). */
    fun lch(color: Color): Triple<Double, Double, Double> {
        val r = toLinear(color.red.toDouble())
        val g = toLinear(color.green.toDouble())
        val b = toLinear(color.blue.toDouble())
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val lightness = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        val h = Math.toDegrees(atan2(bb, a))
        return Triple(lightness, sqrt(a * a + bb * bb), if (h < 0) h + 360 else h)
    }

    /** The OKLCH hue distance between two hues, 0 to 180 degrees. */
    fun distance(a: Double, b: Double): Double {
        val d = abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }

    /** WCAG relative luminance (alpha ignored). */
    fun luminance(color: Color): Double =
        0.2126 * toLinear(color.red.toDouble()) + 0.7152 * toLinear(color.green.toDouble()) +
            0.0722 * toLinear(color.blue.toDouble())

    /** The sRGB color at this OKLCH lightness, chroma and hue; chroma is lowered (never lightness) to fit sRGB. */
    fun fromLch(
        lightness: Double,
        chroma: Double,
        hue: Double,
    ): Color {
        val l = lightness.coerceIn(0.0, 1.0)
        var lo = 0.0
        var hi = max(chroma, 0.0)
        if (inGamut(linear(l, hi, hue))) {
            lo = hi
        } else {
            repeat(GAMUT_BISECTIONS) {
                val mid = (lo + hi) / 2
                if (inGamut(linear(l, mid, hue))) lo = mid else hi = mid
            }
        }
        val (r, g, b) = linear(l, lo, hue)
        return Color(encode(r), encode(g), encode(b))
    }

    private fun linear(
        lightness: Double,
        chroma: Double,
        hue: Double,
    ): Triple<Double, Double, Double> {
        val a = chroma * cos(Math.toRadians(hue))
        val b = chroma * sin(Math.toRadians(hue))
        val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return Triple(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        )
    }

    private fun inGamut(c: Triple<Double, Double, Double>): Boolean =
        listOf(c.first, c.second, c.third).all { it in -GAMUT_SLACK..1 + GAMUT_SLACK }

    /** A linear channel as an 8-bit sRGB value, 0 to 255 (as desktop's, so both apps land on the same colors). */
    private fun encode(linear: Double): Int {
        val v = linear.coerceIn(0.0, 1.0)
        val s = if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055
        return Math.round(s * 255).toInt()
    }

    private fun toLinear(c: Double): Double = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private const val GAMUT_BISECTIONS = 24
    private const val GAMUT_SLACK = 0.0005
}
