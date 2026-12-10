// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.theme.drivein

import androidx.compose.ui.graphics.Color
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme

/**
 * Drive-in's desert-sunset palette, the same values as Nixie for Windows (its docs\design\DESIGN.md and the
 * DriveIn.xaml theme). The colour rule: hot pink means "you can act on this", nixie orange means "a number you
 * read", and text on pink is Night.
 *
 * TV 1.3 (desktop 1.14.2): the decoration drawn in the theme's own pink and peach (the bulbs, the boards' rims and
 * hairlines, the kickers, the rating) follows a picked accent's hue at its own lightness ([hued]); "Theme's own" draws
 * them as they are. The drawn scene's colors (the sky, the sun, the horizon glow) are the scene's: it follows the
 * accent there (TV 1.3's palette work). The accent itself ([Pink], [RoseLifted]) is worn through NixieTheme.accent.
 */
object DriveInPalette {
    val Coral = Color(0xFFEC6A79)
    val Sun = Color(0xFFF5A8A5)
    val Peach: Color get() = hued(0xFFF7AA9C)
    val Pink = Color(0xFFF96985)
    val Rose = Color(0xFFE6385F)

    /** Rose, lifted so Night text on it reads at 5.1:1 (the primary buttons' fill). */
    val RoseLifted = Color(0xFFE8476A)
    val Crimson = Color(0xFFBC1E47)
    val Maroon: Color get() = hued(0xFF500723)
    val Night = Color(0xFF1A0710)
    val Night2 = Color(0xFF12040A)
    val NeonCore = Color(0xFFFFF4EE)
    val NixieOrange: Color get() = hued(0xFFFF7A50)

    /** A raised tile, the page text and its secondary line (DriveInTileBrush, DriveInPageText...). */
    val Tile = Color(0xFF2A0814)
    val Text = Color(0xFFF8EFF0)
    val TextSecondary = Color(0xFFD9C6C8)

    /** The sky bar (the top bar's glass): Night at 85% over the page, a faint lit edge. */
    val SkyBarTop = Color(0xD91C0512)
    val SkyBarBottom = Color(0xC21A050E)
    val SkyBarStroke = Color(0x1FFFFFFF)

    /** The marquee board behind row titles: near black with a maroon rim and a peach hairline. */
    val BoardTop = Color(0xFF130409)
    val BoardBottom = Color(0xFF0C0206)
    val BoardRim: Color get() = hued(0xFF4A1830)
    val BoardHairline: Color get() = hued(0x38F7AA9C)
    val Kicker: Color get() = hued(0xFFF7AA9C)

    // Nixie TV 1.3: the theme's own color, or a picked accent's hue at its lightness (NixieTheme.inAccentHue).
    private fun hued(argb: Long): Color = NixieTheme.inAccentHue(Color(argb))
}
