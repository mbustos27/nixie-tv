// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Waits before each new try of a load that failed: three more tries over about 20 seconds. */
val NEIGHBOUR_RETRY_MS = listOf(2_000L, 6_000L, 12_000L)

/**
 * [load]'s answer, or null when it still fails after a try for each wait in [waitsMs] (the last failure goes to
 * [onFailure]). A late episode list then still gives the player its Next; a cancelled load is never retried.
 */
@Suppress("TooGenericExceptionCaught") // Any failure of the load means "try again".
suspend fun <T> loadWithRetries(
    waitsMs: List<Long>,
    onFailure: (Exception) -> Unit = {},
    load: suspend () -> T,
): T? {
    var attempt = 0
    while (true) {
        try {
            return load()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val wait = waitsMs.getOrNull(attempt++)
            if (wait == null) {
                onFailure(e)
                return null
            }
            delay(wait)
        }
    }
}
