// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

import io.github.mbustos27.nixie.tv.jellyfin.NixieRetryAfter
import kotlinx.coroutines.delay
import org.jellyfin.sdk.api.client.exception.InvalidStatusException

/** The longest `Retry-After` an open waits for by itself, once; a longer one is told to the viewer. */
internal const val OPEN_BUSY_WAIT_MAX_SECONDS = 5

/** The wait when a 503 gave no `Retry-After`. */
internal const val OPEN_BUSY_WAIT_DEFAULT_SECONDS = 2

private const val HTTP_BAD_REQUEST = 400
private const val MS_PER_SECOND = 1_000L

/**
 * Runs one PlaybackInfo call. A 429 or 503 that asks for a short wait (up to [OPEN_BUSY_WAIT_MAX_SECONDS]) is waited
 * for and asked again once; a longer wait, or a second refusal, ends as [io.github.mbustos27.nixie.tv.jellyfin
 * .ServerBusyException], told in words. A 400 is [PlaybackUnavailableException]. No other status is touched.
 */
internal suspend fun <T> askServer(call: suspend () -> T): T {
    var waited = false
    while (true) {
        val failure = try {
            return call()
        } catch (e: InvalidStatusException) {
            e
        }
        val busy = NixieRetryAfter.of(failure)
        val seconds = busy?.let { it.seconds ?: OPEN_BUSY_WAIT_DEFAULT_SECONDS }
        if (seconds == null || waited || seconds > OPEN_BUSY_WAIT_MAX_SECONDS) {
            throw busy ?: failure.takeIf { it.status != HTTP_BAD_REQUEST } ?: PlaybackUnavailableException(failure)
        }
        waited = true
        delay(seconds * MS_PER_SECOND)
    }
}
