// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.start

import io.github.glacier_jellyfin.androidtv.R
import io.github.mbustos27.nixie.tv.jellyfin.NixieRetryAfter
import io.github.mbustos27.nixie.tv.jellyfin.ServerBusyException

/**
 * TV 1.0.2 (Silo): what a viewer is told when the server asks to wait (429, 503), and how long the button stays off.
 * Plain words, no "your server" (the viewer is rarely its admin); a wait over [NixieRetryAfter.MOST_SECONDS] is told
 * in minutes but the button is off only that long.
 */
object NixieServerBusy {
    /** The message's string and its argument, if it has one. */
    fun message(busy: ServerBusyException): Pair<Int, List<Any>> {
        val seconds = busy.seconds ?: return R.string.nixie_server_busy to emptyList()
        return when {
            seconds <= 0 -> R.string.nixie_server_busy to emptyList()
            seconds >= MINUTES_FROM -> R.string.nixie_server_busy_minutes to listOf((seconds + SIXTY / 2) / SIXTY)
            else -> R.string.nixie_server_busy_seconds to listOf(seconds)
        }
    }

    /** How long the Sign in button waits before it can be pressed again, in ms: the server's word, bounded. */
    fun buttonOffMs(busy: ServerBusyException): Long =
        NixieRetryAfter.waitSeconds(busy, floorSeconds = 2) * MS_PER_SECOND

    private const val SIXTY = 60
    private const val MINUTES_FROM = 90
    private const val MS_PER_SECOND = 1_000L
}
