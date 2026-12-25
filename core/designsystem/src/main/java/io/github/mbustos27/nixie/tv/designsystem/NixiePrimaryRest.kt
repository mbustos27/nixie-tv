// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.takeOrElse

/**
 * A primary button while the focus is elsewhere (Play on an item's page, the dialog's main choice, the player's "Play
 * movie" and "Play now"). TV 1.4.2: Glacier fills it with the accent's deep shade, so a page with the focus on a card
 * or a chip showed two accent shapes, and the eye could not tell which one OK would press. The focus is the only shape
 * filled with the accent now: at rest the primary button is the page's ground with a wash of the accent ([fill],
 * opaque, so its words read the same over any picture), ruled in the full accent ([border]), its words in the page's
 * text color ([content]). It still reads as the main choice: the other buttons have a fainter rule and no rule at all
 * in the accent's full strength.
 */
@Immutable
data class PrimaryRestLook(
    val fill: Color,
    val border: Color,
    val content: Color,
)

object NixiePrimary {
    /**
     * The look at rest in the theme worn, for a button whose accent is [accent]; null under Glacier's own look
     * (`NixieTokens.primaryRestWash` not set), which keeps its accent-deep fill.
     */
    fun rest(accent: Color): PrimaryRestLook? = rest(NixieTheme.tokens, accent)

    /** As [rest], for [tokens] (a theme in one of its palettes). */
    fun rest(tokens: NixieTokens, accent: Color): PrimaryRestLook? {
        val wash = tokens.primaryRestWash
        if (wash.isNaN()) return null
        val ground = tokens.void.takeOrElse { Color.Black }
        return PrimaryRestLook(
            fill = accent.copy(alpha = wash).compositeOver(ground),
            border = accent,
            content = tokens.ice.takeOrElse { Color.White },
        )
    }
}
