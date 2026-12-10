// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import java.util.concurrent.ConcurrentHashMap

/**
 * TV 1.3 brand (desktop 1.13's "3 plus 4", its TubeTint): the colors one tube is drawn in. [Own] is the tube as
 * drawn (Quick Connect's readouts keep it, as desktop's Drive-in readout does); [glowingIn] recolors it so the brand's
 * tube (the in-app logo, the loading tube) glows in the accent worn (NixieTheme.tubeGlow).
 *
 * As desktop's: a color whose OKLCH chroma is under [TINT_FROM] (the dark glass, a white rim) stays; from [TINT_FULL]
 * up it is wholly the glow's, mixed in OKLab between the two so a soft edge stays soft. A glow color takes the
 * target's hue, its chroma scaled by the target's over the source's ([SOURCE], Nixie's own orange: the logo's glow),
 * and its lightness moved by half the difference of the two.
 */
@Immutable
class NixieTubeInk private constructor(
    val core: Color,
    val glow: Color,
    val halo: Color,
    val rest: Color,
    val ghost: Color,
    /** The glass: its warm centre, its middle and its dark edge (a radial gradient). */
    val glassCentre: Color,
    val glassMiddle: Color,
    val glass: Color,
    /** The rim, a vertical gradient from its lit top. */
    val rimTop: Color,
    val rimMiddle: Color,
    val rimFoot: Color,
    /** The anode's mesh lines. */
    val mesh: Color,
) {
    private fun map(f: (Color) -> Color) = NixieTubeInk(
        f(core), f(glow), f(halo), f(rest), f(ghost), f(glassCentre), f(glassMiddle), f(glass), f(rimTop), f(rimMiddle),
        f(rimFoot), f(mesh),
    )

    companion object {
        /** The glow the tube's colors are measured against: Nixie's default accent, the logo's N (desktop's Source). */
        val SOURCE = Color(0xFFFF801C)

        /** Under this OKLCH chroma a color keeps its own (the glass, the white rim). */
        const val TINT_FROM = 0.014

        /** From this chroma up a color is wholly the glow's. */
        const val TINT_FULL = 0.045

        /** The share of the lightness difference between the target and the source a glow color takes. */
        const val LIGHTNESS_SHARE = 0.5

        /** The tube as drawn: lit #FFC9A8 over a #FF7A50 glow, the core near white (the desktop's concept kit). */
        val Own = NixieTubeInk(
            core = Color(0xFFFFE6D2),
            glow = Color(0xFFFF7A50),
            halo = Color(0xFFFF5A28),
            rest = Color(0xFFB39890),
            ghost = Color(0x1CFFC8AA),
            glassCentre = Color(0xFF4A1A14),
            glassMiddle = Color(0xFF1E0808),
            glass = Color(0xFF14050A),
            rimTop = Color(0x5AFFDCC8),
            rimMiddle = Color(0x28FFA078),
            rimFoot = Color(0x18FFA078),
            mesh = Color(0x0FFFBE96),
        )

        private val tinted = ConcurrentHashMap<ULong, NixieTubeInk>()

        /** The tube glowing in [target] (null: as drawn), worked out once per color. */
        fun glowingIn(target: Color?): NixieTubeInk =
            if (target == null) Own else tinted.getOrPut(target.value) { Own.map { tint(it, target) } }

        /** One color of the tube moved from [SOURCE]'s glow to [target]'s; its alpha kept. */
        fun tint(color: Color, target: Color): Color {
            val (l, c, _) = NixieAccentHue.lch(color)
            if (c <= TINT_FROM) return color
            val (sl, sc, _) = NixieAccentHue.lch(SOURCE)
            val (tl, tc, th) = NixieAccentHue.lch(target)
            val w = smooth((c - TINT_FROM) / (TINT_FULL - TINT_FROM))
            val lightness = (l + (tl - sl) * LIGHTNESS_SHARE * w).coerceIn(0.0, MAX_LIGHTNESS)
            val glow = NixieAccentHue.fromLch(lightness, c * tc / sc, th).copy(alpha = color.alpha)
            return if (w >= 1) glow else lerp(color, glow, w.toFloat())
        }

        private fun smooth(t: Double): Double {
            val x = t.coerceIn(0.0, 1.0)
            return x * x * (3 - 2 * x)
        }

        private const val MAX_LIGHTNESS = 0.99
    }
}
