// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import java.util.concurrent.ConcurrentHashMap

/**
 * The accent colors Settings > Appearance offers for a theme: the eight with a color of their own, names and values
 * as Nixie for Windows 1.13's brand (AccentChoices), so both apps offer one list. The picker shows [Nixie] (the
 * default), then "Theme's own" (null), then the seven swatches. A pick recolors what the theme draws in its accent
 * (the focus glow, buttons, the picked tab and chip, the player's controls and seek bar, progress bars and toggles) and,
 * since desktop 1.14.2, maps the theme's own accent-hue decoration into its hue ([NixieAccentHue], [inHue]). Pages,
 * text and pictures stay the theme's.
 *
 * TV 1.3 brand (desktop 1.13's "3 plus 4"): [Nixie], the tube's glow in the logo (#FF801C), is the default, so a theme
 * never given a choice wears it; it took the place of the Orange swatch (#F76B15), its near twin: a saved "Orange"
 * reads as Nixie ([fromSaved]).
 */
enum class NixieAccent(val main: Color) {
    Nixie(Color(0xFFFF801C)),
    Red(Color(0xFFE5484D)),
    Amber(Color(0xFFFFB224)),
    Green(Color(0xFF30A46C)),
    Teal(Color(0xFF12A594)),
    Blue(Color(0xFF3E63DD)),
    Violet(Color(0xFF8E4EC6)),
    Pink(Color(0xFFD6409F)),
    ;

    /** Text and icons on the accent: black or white, whichever reads better (at least 4.5:1 for each of the eight). */
    val onAccent: Color = NixieContrast.blackOrWhite(main)

    /** The deep shade (a primary button at rest): darker, only as far as [onAccent] still reads at 4.5:1 on it. */
    val deep: Color = NixieContrast.deepen(main, onAccent)

    /**
     * The tint of a small plate on the accent under [onAccent] text (a badge on a focused button). Glacier tints it
     * towards the text, which costs a colour with little to spare its 4.5:1; away from the text keeps it.
     */
    val plateTint: Color = if (onAccent == Color.Black) Color.White else Color.Black

    /**
     * This colour as text on [page]'s grounds ([textGrounds]): the swatch where it reads at 4.5:1 on all of them, else
     * lightened (dark grounds) or darkened (light ones) until it does ([NixieContrast.readable]).
     */
    fun textOn(page: NixieTokens): Color =
        page.textGrounds().fold(main) { text, ground -> NixieContrast.readable(text, ground) }

    /**
     * A theme's own accent-hue color [own] in this accent's hue, at its own luminance ([NixieAccentHue.map]),
     * remembered: themes read these while they draw.
     */
    fun inHue(own: Color): Color = hued.getOrPut(own.value) { NixieAccentHue.map(own, main) }

    private val hued = ConcurrentHashMap<ULong, Color>()

    companion object {
        /** What a theme never given a choice wears (desktop's AccentChoices.Default). */
        val Default: NixieAccent = Nixie

        /** What the settings keep for "Theme's own" (desktop's id, so both apps read one another's words). */
        const val THEME_OWN_ID = "ThemeOwn"

        /** The Orange swatch's id until Nixie took its place; read as [Nixie]. */
        const val RETIRED_ORANGE_ID = "Orange"

        /** What the settings keep for a choice (null: the theme's own). */
        fun savedId(accent: NixieAccent?): String = accent?.name ?: THEME_OWN_ID

        /**
         * The choice a saved id names (any case): null for "Theme's own"; [Default] for nothing saved, an id no choice
         * has (a newer version's, a hand edit) and the retired Orange.
         */
        fun fromSaved(id: String?): NixieAccent? {
            val trimmed = id?.trim().orEmpty()
            return when {
                trimmed.equals(THEME_OWN_ID, ignoreCase = true) -> null
                trimmed.equals(RETIRED_ORANGE_ID, ignoreCase = true) -> Nixie
                else -> entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) } ?: Default
            }
        }
    }
}

/** WCAG contrast, for the accent's rules and their tests. */
object NixieContrast {
    /** Text and icons that carry meaning. */
    const val TEXT = 4.5f

    /** A focus ring or another mark that is not text, against what is around it (WCAG 1.4.11). */
    const val NON_TEXT = 3f

    /** How much darker than the accent its deep shade may get, in hundredths. */
    private const val DEEPEST = 20

    /** The contrast ratio of two colours, 1 to 21; a translucent colour is laid over the other first. */
    fun ratio(a: Color, b: Color): Float {
        val under = b.copy(alpha = 1f)
        val (hi, lo) = listOf(a.compositeOver(under).luminance(), under.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    /** Black or white on [fill], whichever has more contrast. */
    fun blackOrWhite(fill: Color): Color =
        if (ratio(Color.Black, fill) >= ratio(Color.White, fill)) Color.Black else Color.White

    /** [main] darkened by up to a fifth, as far as [on] still reads on it at [TEXT]. */
    fun deepen(main: Color, on: Color): Color {
        for (step in DEEPEST downTo 1) {
            val shade = lerp(main, Color.Black, step / 100f)
            if (ratio(on, shade) >= TEXT) return shade
        }
        return main
    }

    /**
     * [color] as text on [ground]: itself where it reads there at [min], else lightened (on a dark ground) or darkened
     * (on a light one) a hundredth at a time until it does. The hue stays; only the lightness moves.
     */
    fun readable(
        color: Color,
        ground: Color,
        min: Float = TEXT,
    ): Color {
        if (ratio(color, ground) >= min) return color
        val toward = blackOrWhite(ground)
        for (step in 1..100) {
            val shade = lerp(color, toward, step / 100f)
            if (ratio(shade, ground) >= min) return shade
        }
        return toward
    }
}

/** Where text in the accent sits: the page, a raised sheet, and the glass cards on the page (Settings' sections). */
fun NixieTokens.textGrounds(): List<Color> {
    val page = void.takeOrElse { Color.Black }
    val glass = listOf(glassFill, glassFill2).filter { it.isSpecified }.map { it.compositeOver(page) }
    return listOf(page) + listOf(deep).filter { it.isSpecified } + glass
}
