// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.mbustos27.nixie.tv.jellyfin.ServerBusyException
import io.github.mbustos27.nixie.tv.silo.SiloError
import io.github.mbustos27.nixie.tv.silo.SiloFailure
import java.io.IOException
import org.jellyfin.sdk.api.client.exception.InvalidStatusException

/**
 * Nixie (TV 1.2.0, parity with desktop 1.12.5's "a Watched or Favorite the server didn't take says it refused it or is
 * busy just now"): what a title's page says when Watched or Favorite didn't take. It used to say nothing: the button just
 * went back. The words follow what the server did: it answered and refused, it is busy (429, 5xx), or it wasn't reached.
 * TV 1.5.4 (parity with desktop 1.23.11): a title the server no longer has (404, 410) says so, and a title Silo can't be
 * asked about ([NOT_NAMED], nothing sent) is no longer told as a server that couldn't be reached.
 * Never "your server", and nothing a non-admin can't act on.
 */
object MarkFailed {

    enum class Why { Refused, Busy, Unreachable, Gone }

    fun why(error: Throwable): Why = when (error) {
        is ServerBusyException -> Why.Busy

        is InvalidStatusException -> byStatus(error.status)

        is SiloError -> when (error.failure) {
            SiloFailure.Unreachable -> Why.Unreachable
            SiloFailure.Busy -> Why.Busy
            else -> if (error.code == NOT_NAMED) Why.Refused else byStatus(error.status)
        }

        else -> if (error is IOException || error.cause is IOException) Why.Unreachable else Why.Refused
    }

    /** The server answered with [status]; none (0) means it wasn't reached. */
    private fun byStatus(status: Int): Why = when {
        status == TOO_MANY_REQUESTS || status >= SERVER_ERROR -> Why.Busy
        status == NOT_FOUND || status == GONE -> Why.Gone
        status >= CLIENT_ERROR -> Why.Refused
        status == 0 -> Why.Unreachable
        else -> Why.Refused
    }

    /** The page's notice for a Watched (or Heard) or Favorite change that failed with [error]. */
    fun message(error: Throwable): Int = when (why(error)) {
        Why.Refused -> R.string.nixie_mark_refused
        Why.Busy -> R.string.nixie_mark_busy
        Why.Unreachable -> R.string.nixie_mark_unreachable
        Why.Gone -> R.string.nixie_mark_gone
    }

    /**
     * TV 1.5.4: a collection's titles [now] with the Watched they had [before] a mark that failed (a title that came or
     * went meanwhile stays as it is).
     */
    fun putBack(now: List<MediaItem>, before: List<MediaItem>): List<MediaItem> {
        val was = before.associateBy { it.id }
        return now.map { item -> was[item.id]?.let { item.copy(played = it.played) } ?: item }
    }

    /** SiloHome's own code for a title it can't ask Silo about. */
    private const val NOT_NAMED = "not_named"
    private const val NOT_FOUND = 404
    private const val GONE = 410
    private const val CLIENT_ERROR = 400
    private const val TOO_MANY_REQUESTS = 429
    private const val SERVER_ERROR = 500
}
