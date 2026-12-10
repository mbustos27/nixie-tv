// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.theme.drivein

import androidx.compose.ui.graphics.Color
import io.github.mbustos27.nixie.tv.designsystem.NixieHue
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId

/**
 * Drive-in's desert-sunset palette, the same values as Nixie for Windows (its docs\design\DESIGN.md and the
 * DriveIn.xaml theme). The colour rule: hot pink means "you can act on this", nixie orange means "a number you
 * read", and text on pink is Night.
 *
 * TV 1.3 (desktop 1.14's palettes): the grounds, tiles, glass, boards, borders and text are read through the palette
 * picked for Drive-in (Sunset, Dusk, Diner, Midnight). [Own] keeps the theme's own, for the tokens (NixieTheme maps
 * those) and the player (which keeps them, as desktop's).
 *
 * TV 1.3 (desktop 1.14.2-1.14.3): everything drawn in the theme's own pink and peach (the bulbs, the boards' rims and
 * hairlines, the kickers, the rating, and the drawn scene: sky, hills, lot, sun, stars, beam) follows a picked
 * accent's hue at its own lightness ([inAccentHue]); "Theme's own" draws them as they are. The accent itself ([Pink],
 * [RoseLifted]) is worn through NixieTheme.accent.
 */
object DriveInPalette {
    /** The colors a palette recolors, as Drive-in's own palette (Sunset) has them. */
    object Own {
        val Night = Color(0xFF1A0710)
        val Night2 = Color(0xFF12040A)
        val Tile = Color(0xFF2A0814)
        val Text = Color(0xFFF8EFF0)
        val TextSecondary = Color(0xFFD9C6C8)
        val SkyBarTop = Color(0xD91C0512)
        val SkyBarBottom = Color(0xC21A050E)
        val BoardTop = Color(0xFF130409)
        val BoardBottom = Color(0xFF0C0206)
        val BoardRim = Color(0xFF4A1830)
        val BoardHairline = Color(0x38F7AA9C)
    }

    private fun paletted(own: Color): Color = NixieTheme.paletteColor(NixieThemeId.DriveIn, own)

    /**
     * TV 1.3 (desktop 1.14.3, the owner: "Drive-in's background should change too"): a color of the drawn scene's
     * background (the sky, the hills, the horizon's glow, the screen's frame and posts) in the accent picked for
     * Drive-in, at the lightness it has: as it is for "Theme's own". The sun, the stars and the beam never come here.
     */
    internal fun inAccentHue(own: Color): Color =
        NixieTheme.pickedAccent(NixieThemeId.DriveIn)?.let { NixieHue.inHue(own, it.main) } ?: own

    /** The scene's ground (the lot, the page's night, the shade, the sky bar): in the palette, then [inAccentHue]. */
    internal fun sceneGround(own: Color): Color = inAccentHue(paletted(own))

    val Coral = Color(0xFFEC6A79)
    val Sun = Color(0xFFF5A8A5)
    val Peach: Color get() = hued(0xFFF7AA9C)
    val Pink = Color(0xFFF96985)
    val Rose = Color(0xFFE6385F)

    /** Rose, lifted so Night text on it reads at 5.1:1 (the primary buttons' fill). */
    val RoseLifted = Color(0xFFE8476A)
    val Crimson = Color(0xFFBC1E47)
    val Maroon: Color get() = hued(0xFF500723)
    val Night: Color get() = paletted(Own.Night)
    val Night2: Color get() = paletted(Own.Night2)
    val NeonCore = Color(0xFFFFF4EE)
    val NixieOrange: Color get() = hued(0xFFFF7A50)

    /** A raised tile, the page text and its secondary line (DriveInTileBrush, DriveInPageText...). */
    val Tile: Color get() = paletted(Own.Tile)
    val Text: Color get() = paletted(Own.Text)
    val TextSecondary: Color get() = paletted(Own.TextSecondary)

    /** The sky bar (the top bar's glass): Night at 85% over the page, a faint lit edge; the sky's, so in the accent. */
    val SkyBarTop: Color get() = sceneGround(Own.SkyBarTop)
    val SkyBarBottom: Color get() = sceneGround(Own.SkyBarBottom)
    val SkyBarStroke = Color(0x1FFFFFFF)

    /** The marquee board behind row titles: near black with a maroon rim and a peach hairline. */
    val BoardTop: Color get() = paletted(Own.BoardTop)
    val BoardBottom: Color get() = paletted(Own.BoardBottom)

    // TV 1.3: the rim and hairline are decoration in the theme's hue: in the palette, then in the accent's hue.
    val BoardRim: Color get() = inAccentHue(paletted(Own.BoardRim))
    val BoardHairline: Color get() = inAccentHue(paletted(Own.BoardHairline))
    val Kicker: Color get() = hued(0xFFF7AA9C)

    // Nixie TV 1.3: the theme's own color, or a picked accent's hue at its lightness ([inAccentHue]).
    private fun hued(argb: Long): Color = inAccentHue(Color(argb))
}
