// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.theme.cinematic

import androidx.compose.ui.graphics.Color
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId

/**
 * Cinematic's colours: the shared desert-sunset palette as Nixie for Windows' Cinematic theme uses it (its
 * Themes\Cinematic\Cards.xaml), dark only, as a TV is. The colour rule is every theme's: hot pink means "you can act
 * on this", text on pink is Night, peach is decoration. Whatever sits on artwork is near white over a dark scrim.
 *
 * TV 1.3 (desktop 1.14's palettes): the night, the grounds, the scrims over art, the plates, the island's tint and the
 * text are read through the palette picked for Cinematic (Velvet, Noir, Sepia, Steel); the accent, the decoration (the
 * horizon, peach), the film strip and the player stay. [Own] keeps the theme's own, for the tokens (NixieTheme maps
 * those) and the player (which keeps them, as desktop's).
 */
object CinematicPalette {
    /** The colors a palette recolors, as Cinematic's own palette (Velvet) has them. */
    object Own {
        val Night = Color(0xFF1A0710)
        val Ground = Color(0xFF12050B)
        val ArtGround = Color(0xFF2A0F19)
        val Text = Color(0xFFFFF6F3)
        val TextSecondary = Color(0xFFE6D5D7)
        val ChosenPlate = Color(0x29FFEDEF)
        val BadgePlate = Color(0xB3170508)
        val IslandTint = Color(0xD91E0812)
    }

    /** [own], one of Cinematic's grounds, sheets, glass or text, in the palette picked for Cinematic. */
    fun paletted(own: Color): Color = NixieTheme.paletteColor(NixieThemeId.Cinematic, own)

    /** The page ground and the text on pink. */
    val Night: Color get() = paletted(Own.Night)

    /** The darkest ground, and the scrims' colour (the hero's side scrim on Windows). */
    val Ground: Color get() = paletted(Own.Ground)

    /** A raised sheet: the ground under artwork that has not loaded. */
    val ArtGround: Color get() = paletted(Own.ArtGround)

    /** Text, warm white (on art and on the page), and its secondary line. */
    val Text: Color get() = paletted(Own.Text)
    val TextSecondary: Color get() = paletted(Own.TextSecondary)

    /**
     * "You can act on this", and its deep shade: a primary control at rest, with Night text on it (Glacier draws its
     * Void on both accents), so the deep shade is a rose light enough for 4.5:1, not the palette's crimson (3:1).
     */
    val Pink = Color(0xFFF96985)
    val DeepRose = Color(0xFFD9506A)

    /**
     * Decoration only: the kicker peach, and the coral and pink of the horizon (the shelf titles' line) and the stage's
     * spill. TV 1.3 (desktop 1.14.2): in a picked accent's hue at their own lightness ([hued]); "Theme's own" as they
     * are. The sign-in dusk keeps its own (CinematicDusk, a picture, as desktop's sign-in scenes).
     */
    val Peach: Color get() = hued(0xFFF7AA9C)
    val Coral: Color get() = hued(0xFFEC6A79)
    val HorizonPink: Color get() = hued(0xFFF96985)

    /** The focus rim: white, inside the pink glow. */
    val Rim = Color(0xFFFFFFFF)

    /** The track under a progress line on art (a still, the hero's pager, the seek bar's buffer). */
    val ProgressTrack = Color(0x47FFFFFF)

    /** The chosen chip or letter: a faint warm-white plate under white text. */
    val ChosenPlate: Color get() = paletted(Own.ChosenPlate)

    /** Plates under small text on art (badges, an episode's runtime) and their edge. */
    val BadgePlate: Color get() = paletted(Own.BadgePlate)
    val BadgeStroke = Color(0x73FFFFFF)

    /** The player: the seek bar's film band, intro and credits on it, its perforations; Skip's plate; panels. */
    val FilmBand = Color(0xCC0E0408)
    val SegmentTint: Color get() = hued(0x73F7AA9C)
    val Perforation = Color(0x42FFFFFF)
    val FilmEdgeLight = Color(0x66FFFFFF)
    val SkipPlate = Color(0xE61A0710)
    val PanelFill = Color(0xEB170508)

    /**
     * The island (the top bar): Tier B glass everywhere, a dense plum tint with a lit top edge and a faint sheen, no
     * live blur (the plan's low-memory rule). Dense enough that its secondary text stays above 4.5:1 over a white still.
     */
    val IslandTint: Color get() = paletted(Own.IslandTint)
    val IslandSheenTop = Color(0x1AFFFFFF)
    val IslandSheenMid = Color(0x05FFFFFF)
    val IslandRimTop = Color(0x61FFFFFF)
    val IslandRimMid = Color(0x1AFFFFFF)
    val IslandRimFoot = Color(0x0FFFFFFF)

    /** The film base and its sprocket holes, and a frame's lit top and dark foot (Quick Connect's filmstrip). */
    val FilmBase = Color(0xFF0E0408)
    val FilmEdge = Color(0x1FFFFFFF)
    val Sprocket = Color(0xFF3B1A26)
    val FrameTop = Color(0xFF3A1426)
    val FrameFoot = Color(0xFF200914)

    // Nixie TV 1.3: the theme's own color, or a picked accent's hue at its lightness (NixieTheme.inAccentHue).
    private fun hued(argb: Long): Color = NixieTheme.inAccentHue(Color(argb))
}
