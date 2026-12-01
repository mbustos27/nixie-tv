// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.trailers

import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** tv103: which titles Nixie can look a trailer up for on TMDB, by the server's provider ids. */
class TmdbTitleTest {

    @Test
    fun `a film or a show with a TMDB id`() {
        assertEquals(TmdbTitle(TmdbTitle.Kind.Movie, 603), TmdbTitle.of(BaseItemKind.MOVIE, mapOf("Tmdb" to "603")))
        assertEquals(
            TmdbTitle(TmdbTitle.Kind.Tv, 120089),
            TmdbTitle.of(BaseItemKind.SERIES, mapOf("Imdb" to "tt13706018", "tmdb" to " 120089 ")),
        )
    }

    @Test
    fun `an episode's or a season's id is its own, never asked as a show's`() {
        assertNull(TmdbTitle.of(BaseItemKind.EPISODE, mapOf("Tmdb" to "2773451")))
        assertNull(TmdbTitle.of(BaseItemKind.SEASON, mapOf("Tmdb" to "1")))
        assertNull(TmdbTitle.of(BaseItemKind.BOX_SET, mapOf("Tmdb" to "2344")))
    }

    @Test
    fun `no id, or one that is no TMDB id, asks nothing`() {
        assertNull(TmdbTitle.of(BaseItemKind.MOVIE, null))
        assertNull(TmdbTitle.of(BaseItemKind.MOVIE, mapOf("Imdb" to "tt0133093")))
        assertNull(TmdbTitle.of(BaseItemKind.MOVIE, mapOf("Tmdb" to "")))
        assertNull(TmdbTitle.of(BaseItemKind.MOVIE, mapOf("Tmdb" to "0")))
        assertNull(TmdbTitle.of(BaseItemKind.MOVIE, mapOf("Tmdb" to "603/videos")))
        assertNull(TmdbTitle.of(BaseItemKind.MOVIE, mapOf("Tmdb" to null)))
    }
}
