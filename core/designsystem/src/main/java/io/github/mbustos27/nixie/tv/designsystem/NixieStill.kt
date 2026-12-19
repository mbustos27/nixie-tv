// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer

/**
 * TV 1.4 (speed): a drawing that stays still (a theme's page ground, Drive-in's dusk) in a layer of its own. The box
 * draws its gradients and stars once into the layer and then only shows the layer, until the drawing itself changes
 * (another palette, another size); every other frame, such as a card taking the focus, no longer paints them anew.
 * On a 2 GB box each full-screen gradient is a pass over two million pixels per frame.
 */
fun Modifier.nixieStill(): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }

/** A page's whole ground drawn by [draw], behind the rest of the Box, in a layer of its own ([nixieStill]). */
@Composable
fun BoxScope.NixieStillGround(draw: DrawScope.() -> Unit) {
    Spacer(Modifier.matchParentSize().nixieStill().drawBehind(draw))
}
