// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.AgeLimit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * TV 1.1 (C, the review's Major 3): a TV age limit (A12 here) on a Silo profile. C's lists go through Glacier's
 * `AgeFilter.screen`, which on Silo is E's `SiloAgeFilter` (the titles' content ratings, no Jellyfin client). F dropped
 * the skip C kept until E's fix was in, so a filter that asks `GET /Users/Me` again, or hides nothing, fails here.
 */
class SiloAgeLimitTest {
    private val bed = SiloDetailsBed(ageLimit = AgeLimit.A12)

    @After
    fun tearDown() = bed.close()

    @Test
    fun `a profile's age limit hides the titles above it in similar titles, a season and search`() = runBlocking {
        bed.answer("/api/v2/recommendations/similar/movie-tmdb-603", """{"items":[$RATED_R,$RATED_G]}""")
        bed.answer("/api/v2/catalog/search/capabilities", """{"state":"available","allowed":true}""")
        bed.silo.routes["GET /api/v2/catalog"] = { FakeSilo.Answer(200, """{"items":[$RATED_R,$RATED_G]}""") }
        bed.answer("/api/v2/catalog/people", """{"items":[]}""")
        bed.answer("/api/v2/catalog/filters/search", """{"matches":[],"values":[]}""")

        val similar = bed.details.similar(bed.id(SiloIdKind.Item, "movie-tmdb-603")).map { it.title }
        val search = bed.search.search("m").map { it.title }

        assertEquals(listOf("Big Buck Bunny"), similar)
        assertEquals(listOf("Big Buck Bunny"), search)
        assertEquals(emptyList<String>(), bed.trips())
    }

    private companion object {
        const val RATED_R = """{"content_id":"movie-tmdb-604","type":"movie","title":"The Matrix Reloaded","content_rating":"R"}"""
        const val RATED_G = """{"content_id":"movie-tmdb-10378","type":"movie","title":"Big Buck Bunny","content_rating":"G"}"""
    }
}
