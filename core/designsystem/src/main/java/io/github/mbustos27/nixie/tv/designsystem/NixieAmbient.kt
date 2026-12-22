// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import kotlinx.coroutines.delay

/**
 * TV 1.4 (speed): slow decorative motion in steps. The backdrops' 22-second zoom moves about 3 px a second at the
 * picture's edge, so drawing it 60 times a second redraws the whole screen for a tenth of a pixel each time. On a box
 * without live glass ([VisualCapabilities.ambientStepMs] above 0: the onn 4K Plus and other 2 GB boxes) it moves every
 * [VisualCapabilities.AMBIENT_STEP_MS] instead, steps too small to see, and the box draws an eighth of the frames.
 */
object NixieAmbient {
    /**
     * The sweep's next place from [value] (0 to 1) after [stepMs] of a sweep that takes [sweepMs] end to end, going
     * [forward] (towards 1): the new value and its direction, turning back at either end.
     */
    fun step(
        value: Float,
        forward: Boolean,
        stepMs: Long,
        sweepMs: Long,
    ): Pair<Float, Boolean> {
        if (sweepMs <= 0L) return value to forward
        val move = stepMs.toFloat() / sweepMs
        val next = if (forward) value + move else value - move
        return when {
            next >= 1f -> 1f to false
            next <= 0f -> 0f to true
            else -> next to forward
        }
    }

    /**
     * Moves [sweep] (0 to 1) every [stepMs] across a sweep of [sweepMs], from [forward]'s direction, back and forth
     * until cancelled; [turned] hears each new direction. Each step is one frame (a snap), none in between.
     */
    suspend fun steps(
        sweep: Animatable<Float, AnimationVector1D>,
        forward: Boolean,
        stepMs: Long,
        sweepMs: Long,
        turned: (Boolean) -> Unit,
    ): Nothing {
        var going = forward
        while (true) {
            delay(stepMs)
            val (next, direction) = step(sweep.value, going, stepMs, sweepMs)
            sweep.snapTo(next)
            if (direction != going) {
                going = direction
                turned(direction)
            }
        }
    }
}
