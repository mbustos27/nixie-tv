// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.trailer

import androidx.annotation.StringRes
import io.github.glacier_jellyfin.androidtv.R

/**
 * tv103: what the trailer screen says when no trailer plays, as a heading and a line. It says what happened: the
 * server listed none or its trailer couldn't be loaded, and TMDB had none, didn't answer, or refused Nixie's key. Only
 * a passing failure asks to try again; a refused key doesn't.
 */
internal object TrailerWords {
    data class Words(@param:StringRes val heading: Int, @param:StringRes val line: Int)

    /** [serverFailed]: the server listed a trailer file that couldn't be loaded. [tmdb]: TMDB's answer, null unasked. */
    fun empty(serverFailed: Boolean, tmdb: TmdbLookup?): Words = when (tmdb) {
        null -> if (serverFailed) {
            Words(R.string.nixie_trailer_server_failed, R.string.nixie_trailer_server_failed_body)
        } else {
            Words(R.string.trailer_none, R.string.trailer_none_body)
        }

        is TmdbLookup.Found, TmdbLookup.None -> Words(
            R.string.nixie_trailer_none_found,
            if (serverFailed) {
                R.string.nixie_trailer_server_failed_none_body
            } else {
                R.string.nixie_trailer_none_found_body
            },
        )

        TmdbLookup.Failed -> Words(
            R.string.nixie_trailer_tmdb_failed,
            if (serverFailed) {
                R.string.nixie_trailer_server_failed_tmdb_failed_body
            } else {
                R.string.nixie_trailer_tmdb_failed_body
            },
        )

        TmdbLookup.Unavailable -> Words(
            R.string.nixie_trailer_tmdb_unavailable,
            if (serverFailed) {
                R.string.nixie_trailer_server_failed_unavailable_body
            } else {
                R.string.nixie_trailer_tmdb_unavailable_body
            },
        )
    }
}
