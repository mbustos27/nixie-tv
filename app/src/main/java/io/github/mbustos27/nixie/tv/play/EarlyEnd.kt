// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

/**
 * A stream that ends long before the title does has stopped, not finished (desktop does the same since 1.12.5): the
 * player opens it again at the same spot, up to [MAX_REOPENS] times, before it counts as an ending.
 */
object EarlyEnd {
    const val MAX_REOPENS = 3

    /** The stream may end this close to the title's runtime (credits, rounding, a trimmed last segment). */
    const val TOLERANCE_MS = 90_000L

    /** [positionMs] is where the stream stopped; [runtimeMs] what the server says the title lasts (null: unknown). */
    fun shouldReopen(
        positionMs: Long,
        runtimeMs: Long?,
        reopens: Int,
    ): Boolean = reopens < MAX_REOPENS && runtimeMs != null && runtimeMs > 0 && runtimeMs - positionMs > TOLERANCE_MS
}
