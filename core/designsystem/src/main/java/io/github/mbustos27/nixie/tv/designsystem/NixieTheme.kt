// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Nixie's looks. Nixie for TV is Glacier's app with Nixie's themes laid over it: a theme is a set of tokens (colours,
 * shapes, focus) that Glacier's design system reads, and a set of layout slots that Glacier's screens call through
 * small hooks marked `// Nixie:`. Anything a theme leaves null stays Glacier's own, so upstream screens keep working
 * and keep merging.
 *
 * Drive-in is the default. Cinematic and Editorial join in phase 3 as two more [NixieThemeSpec]s on the same tokens
 * and slots; [Glacier] is upstream's own look, kept for comparison and as the fallback.
 */
enum class NixieThemeId { DriveIn, Cinematic, Editorial, Glacier }

/** One theme: its tokens and its slots. */
@Immutable
class NixieThemeSpec(
    val id: NixieThemeId,
    val tokens: NixieTokens,
    val slots: NixieSlots,
)

/** Upstream's own look: no token and no slot replaced. */
val GlacierLook = NixieThemeSpec(NixieThemeId.Glacier, NixieTokens(), NixieSlots())

/**
 * The theme in use. [current] is snapshot state, so every composable and drawing that read a token while it was
 * shown is redrawn when it changes: switching themes at run time needs no restart (Settings gets the picker in
 * phase 3). The theme modules register themselves from the app; nothing here knows them.
 */
// Nixie TV 1.3: the accent's helpers (pick, wear, hue, ink, marks) stay together with the theme they belong to.
@Suppress("TooManyFunctions")
object NixieTheme {
    private val themes = mutableMapOf(NixieThemeId.Glacier to GlacierLook)

    var current: NixieThemeSpec by mutableStateOf(GlacierLook)
        private set

    val tokens: NixieTokens get() = current.tokens
    val slots: NixieSlots get() = current.slots

    /** Makes [spec] available under its id. */
    fun register(spec: NixieThemeSpec) {
        themes[spec.id] = spec
    }

    /** Wears [id]; a theme that was never registered falls back to Glacier's look. */
    fun use(id: NixieThemeId) {
        current = themes[id] ?: GlacierLook
    }

    /** The registered themes, in the picker's order. */
    val available: List<NixieThemeId> get() = NixieThemeId.entries.filter { it in themes }

    /**
     * The accent chosen for each theme in Settings (desktop 1.13's list): a value, or null for "Theme's own". A theme
     * missing here was never given a choice and wears [NixieAccent.Default] (Nixie, since TV 1.3's brand).
     */
    private var accentPicks: Map<NixieThemeId, NixieAccent?> by mutableStateOf(emptyMap())

    /** The accent worn by the theme in use, null for the theme's own. Snapshot state, as [current]. */
    val pickedAccent: NixieAccent? get() = pickedAccent(current.id)

    /**
     * The accent worn by [id], null for its own: its choice, or Nixie when it was never given one. A theme without an
     * accent of its own (Glacier's look, which keeps Glacier's nine) wears none.
     */
    fun pickedAccent(id: NixieThemeId): NixieAccent? {
        if (themes[id]?.tokens?.ownAccent != true) return null
        val picks = accentPicks
        return if (id in picks) picks[id] else NixieAccent.Default
    }

    /** Picks [accent] for [id] (null: the theme's own). Everything drawn in the accent follows at once. */
    fun pickAccent(id: NixieThemeId, accent: NixieAccent?) {
        accentPicks = accentPicks + (id to accent)
    }

    /** Forgets every theme's choice: each wears [NixieAccent.Default] again (a first start; the tests' reset). */
    fun forgetAccents() {
        accentPicks = emptyMap()
    }

    /** For an accent use: [own] (the theme's accent), or the accent picked for the theme in use. */
    fun accent(own: Color): Color = pickedAccent?.main ?: own

    /**
     * TV 1.3 (desktop 1.14.2): a color the theme draws in its own accent hue as decoration (a rule, a kicker, a number,
     * a rim, a bulb, a glow): [own], or [own] in the picked accent's hue at its own luminance ([NixieAccent.inHue]),
     * so text drawn in it keeps its contrast. Snapshot state, as [current]: what drew it draws again on a change.
     */
    fun inAccentHue(own: Color): Color = pickedAccent?.inHue(own) ?: own

    /**
     * The color the brand's tube glows in (the in-app logo and the loading tube, desktop 1.13's TubeTint.GlowFor):
     * the accent worn, or for "Theme's own" the theme's own accent; Glacier's look keeps the tube's own glow (null).
     */
    val tubeGlow: Color?
        get() = pickedAccent?.main ?: tokens.accentMain.takeIf { tokens.ownAccent }

    /**
     * Text in the accent (a focused card's title, the chosen swatch's name): [own], or the picked accent made to read
     * at 4.5:1 on the theme's page, its raised sheets and its glass cards ([NixieAccent.textOn]), lightened on a dark
     * page or darkened on a light one. Fills, rings and bars keep [accent]'s swatch.
     */
    fun accentText(own: Color): Color = pickedAccent?.textOn(tokens) ?: own

    /** The accent's deep shade (a primary control at rest): [own], or the picked accent's. */
    fun accentDeep(own: Color): Color = pickedAccent?.deep ?: own

    /** Text and icons on an accent fill: [own] (the theme's), or black or white for the picked accent. */
    fun onAccent(own: Color): Color = pickedAccent?.onAccent ?: own

    /** A small plate's tint on an accent fill ([NixieAccent.plateTint]): [own], or the picked accent's. */
    fun onAccentTint(own: Color): Color = pickedAccent?.plateTint ?: own

    /**
     * A mark in the accent on a light [ground] (the chosen underline on a plate or on paper): [own], or the picked
     * accent where it shows there at 3:1, else (TV 1.3, as desktop's light side) its deeper shade, the hue kept, darkened
     * until it does; [instead] only if no shade of it can.
     */
    fun accentMark(
        own: Color,
        ground: Color,
        instead: Color,
    ): Color {
        val picked = pickedAccent ?: return own
        val mark = NixieContrast.readable(picked.main, ground, NixieContrast.NON_TEXT)
        return if (NixieContrast.ratio(mark, ground) >= NixieContrast.NON_TEXT) mark else instead
    }
}

/** This accent colour as text ([NixieTheme.accentText]): for Glacier's text drawn in `LocalAccent`'s colour. */
fun Color.asAccentText(): Color = NixieTheme.accentText(this)

/**
 * The brand, apart from the theme: Nixie's mark and loading tube replace Glacier's diamond in every theme. A flag
 * rather than a deleted body, so Glacier's own drawing stays in place for upstream merges.
 */
object NixieBrand {
    // Not const: Glacier's drawing behind the flag would read as unreachable code.
    @Suppress("MayBeConstant")
    val ownMark: Boolean = true
}

/** Nixie's behaviour changes to Glacier's screens that are not about the look. */
object NixieFeatures {
    /** Sign-in opens Quick Connect first when the server offers it; the password form is the fallback. */
    @Suppress("MayBeConstant") // a switch kept as a value, like NixieBrand.ownMark
    val quickConnectFirst: Boolean = true
}
