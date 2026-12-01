// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.trailers

import org.jellyfin.sdk.model.api.BaseItemKind

/**
 * Nixie (tv103): a film or a show as TMDB knows it, for Nixie's own trailer lookup when the server lists no trailer.
 * Only films and shows: an episode's or a season's TMDB id is its own, not the show's, and TMDB's list of a show's
 * videos is asked by the show's id.
 */
data class TmdbTitle(val kind: Kind, val id: Int) {

    enum class Kind(val path: String) {
        Movie("movie"),
        Tv("tv"),
    }

    companion object {
        /** The title's TMDB id from the server's provider ids, or null: not a film or a show, or no usable id. */
        fun of(type: BaseItemKind?, providerIds: Map<String, String?>?): TmdbTitle? {
            val kind = when (type) {
                BaseItemKind.MOVIE -> Kind.Movie
                BaseItemKind.SERIES -> Kind.Tv
                else -> return null
            }
            val raw = providerIds.orEmpty().entries.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }?.value
            val id = raw?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            return TmdbTitle(kind, id)
        }
    }
}
