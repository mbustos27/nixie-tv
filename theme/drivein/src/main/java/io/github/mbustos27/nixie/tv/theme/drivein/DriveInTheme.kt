// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.theme.drivein

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.mbustos27.nixie.tv.designsystem.FocusLook
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeSpec
import io.github.mbustos27.nixie.tv.designsystem.NixieTokens

/**
 * Drive-in's tokens: the desert-sunset palette, one 8 dp radius and no oblong pills, warm glass on the chrome only,
 * hot pink for what you can act on, and a two-tone neon focus ring (a near-white core in a pink glow).
 */
val DriveInTokens = NixieTokens(
    // TV 1.3: the theme's own; NixieTheme.tokens puts them in the palette picked.
    void = DriveInPalette.Own.Night,
    deep = DriveInPalette.Own.Tile,
    // Glacier's alphas, in the sunset's peach white instead of ice blue.
    glassFill = Color(0x17FFDCD2),
    glassBorder = Color(0x2EFFDCD2),
    glassFill2 = Color(0x21FFDCD2),
    glassBorder2 = Color(0x47FFDCD2),
    ice = DriveInPalette.Own.Text,
    mist = DriveInPalette.Own.TextSecondary,
    accentMain = DriveInPalette.Pink,
    // Glacier writes Night on the deep accent (primary buttons): Rose lifted to 5.1:1, where Crimson gave 3.0:1.
    accentDeep = DriveInPalette.RoseLifted,
    radius = 8.dp,
    // TV 1.4.2: a primary button at rest (a dark sign with a neon rule, lit only under the focus); the focus is the only accent fill.
    primaryRestWash = 0.22f,
    pill = RoundedCornerShape(8.dp),
    focus = FocusLook(
        inner = DriveInPalette.NeonCore,
        outer = DriveInPalette.Pink,
        innerWidth = 2.dp,
        glowWidth = 12.dp,
        glowStrokes = 3,
    ),
    ground = DriveInPalette.Own.Night2,
)

/**
 * What Drive-in draws in its accent (the focused entry, chip and letter, the chosen underline, the crumb's dot,
 * progress, the seek bar and its knob, Skip): hot pink, or the accent picked for Drive-in in Settings.
 */
internal val DriveInAccent: Color get() = NixieTheme.accent(DriveInPalette.Pink)

/** Text and icons on [DriveInAccent]: Night, or black or white for a picked accent. */
internal val DriveInOnAccent: Color get() = NixieTheme.onAccent(DriveInPalette.Night)

/** Drive-in, Nixie's default theme. */
val DriveInTheme = NixieThemeSpec(
    id = NixieThemeId.DriveIn,
    tokens = DriveInTokens,
    slots = DriveInSlots,
)
