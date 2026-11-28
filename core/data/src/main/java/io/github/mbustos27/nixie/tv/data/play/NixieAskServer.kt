// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

import io.github.mbustos27.nixie.tv.jellyfin.NixieRetryAfter
import kotlinx.coroutines.delay
import org.jellyfin.sdk.api.client.exception.InvalidStatusException

/**
 * TV 1.0.2 (Silo): the server refused to start a stream because the account's bitrate limit rules out every source it
 * could offer (HTTP 400, `PlaybackUnavailable`). The original file is over that limit too, so there is nothing to fall
 * back to; a smaller ask refused this way keeps the answer before it (see PlaybackRepository.askAgain). From the
 * contract, not yet a live Silo: whether it comes as a 400 or as a 200 with an ErrorCode a live server must settle.
 */
class PlaybackUnavailableException(cause: Throwable? = null) :
    RuntimeException("The server will not play this at the account's limit", cause)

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
        try {
            return call()
        } catch (e: InvalidStatusException) {
            val busy = NixieRetryAfter.of(e)
            when {
                busy != null -> {
                    val seconds = busy.seconds ?: OPEN_BUSY_WAIT_DEFAULT_SECONDS
                    if (waited || seconds > OPEN_BUSY_WAIT_MAX_SECONDS) throw busy
                    waited = true
                    delay(seconds * MS_PER_SECOND)
                }

                e.status == HTTP_BAD_REQUEST -> throw PlaybackUnavailableException(e)

                else -> throw e
            }
        }
    }
}
