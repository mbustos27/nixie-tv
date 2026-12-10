// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import io.github.glacier_jellyfin.androidtv.R
import io.github.mbustos27.nixie.tv.jellyfin.ServerBusyException
import io.github.mbustos27.nixie.tv.silo.SiloError
import io.github.mbustos27.nixie.tv.silo.SiloFailure
import java.io.IOException
import org.jellyfin.sdk.api.client.exception.InvalidStatusException

/**
 * Nixie (TV 1.2.0, parity with desktop 1.12.5's "a Watched or Favorite the server didn't take says it refused it or is
 * busy just now"): what a title's page says when Watched or Favorite didn't take. It used to say nothing: the button just
 * went back. The words follow what the server did: it answered and refused, it is busy (429, 5xx), or it wasn't reached.
 * Never "your server", and nothing a non-admin can't act on.
 */
object MarkFailed {

    enum class Why { Refused, Busy, Unreachable }

    fun why(error: Throwable): Why = when (error) {
        is ServerBusyException -> Why.Busy

        is InvalidStatusException -> byStatus(error.status)

        is SiloError -> when (error.failure) {
            SiloFailure.Unreachable -> Why.Unreachable
            SiloFailure.Busy -> Why.Busy
            else -> byStatus(error.status)
        }

        else -> if (error is IOException || error.cause is IOException) Why.Unreachable else Why.Refused
    }

    /** The server answered with [status]; none (0) means it wasn't reached. */
    private fun byStatus(status: Int): Why = when {
        status == TOO_MANY_REQUESTS || status >= SERVER_ERROR -> Why.Busy
        status >= CLIENT_ERROR -> Why.Refused
        status == 0 -> Why.Unreachable
        else -> Why.Refused
    }

    /** The page's notice for a Watched (or Heard) or Favorite change that failed with [error]. */
    fun message(error: Throwable): Int = when (why(error)) {
        Why.Refused -> R.string.nixie_mark_refused
        Why.Busy -> R.string.nixie_mark_busy
        Why.Unreachable -> R.string.nixie_mark_unreachable
    }

    private const val CLIENT_ERROR = 400
    private const val TOO_MANY_REQUESTS = 429
    private const val SERVER_ERROR = 500
}
