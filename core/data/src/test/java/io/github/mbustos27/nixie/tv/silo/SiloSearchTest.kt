// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1 (C): search on Silo's own API, through NixieSearch (the search page) and SearchRepository on a signed-in Silo
 * profile: one request per kind (`catalog?q=&type=`), people (`catalog/people?q=`), a genre by its name
 * (`catalog/filters/search`), and titles of the people and genres found; switched off on the server, no matches.
 */
class SiloSearchTest {
    private val bed = SiloDetailsBed()

    @After
    fun tearDown() = bed.close()

    private fun caps(boxSets: Boolean = true) {
        bed.answer(
            "/api/v2/catalog/search/capabilities",
            """{"revision":"r1","state":"available","allowed":true,"people_media_scope":true,"facet_value_search":true,"box_sets":$boxSets}""",
        )
    }

    private fun catalog() {
        bed.silo.routes["GET /api/v2/catalog"] = { s ->
            val q = s.query.orEmpty()
            val items = when {
                "source=person" in q -> """{"content_id":"movie-tmdb-245891","type":"movie","title":"John Wick","year":2014}"""
                "genre=Science%20Fiction" in q -> """{"content_id":"movie-tmdb-10378","type":"movie","title":"Big Buck Bunny","year":2008}"""
                "sort=-added_at" in q -> """{"content_id":"movie-tmdb-194","type":"movie","title":"Amélie","year":2001}"""
                "type=series" in q || "type=video" in q -> """{"content_id":"series-tvdb-1","type":"series","title":"Matrix Stories"}"""
                "type=movie" in q -> """{"content_id":"movie-tmdb-603","type":"movie","title":"The Matrix","year":1999}"""
                "type=episode" in q -> """{"content_id":"episode-tvdb-1-1-1","type":"episode","title":"Matrix Night","series_id":"series-tvdb-1","series_title":"Matrix Stories","season_number":1,"episode_number":1}"""
                else -> ""
            }
            FakeSilo.Answer(200, """{"items":[$items],"page":{"has_more":false},"total":0,"total_exact":false}""")
        }
        bed.answer(
            "/api/v2/catalog/people",
            """{"items":[{"id":"154015671959727213","name":"Matrix Man","tmdb_id":"6384"}]}""",
        )
        bed.answer(
            "/api/v2/catalog/filters/search",
            """{"matches":["Science Fiction"],"has_more":false,"values":[{"value":"Science Fiction","count":3}]}""",
        )
        bed.answer(
            "/api/v2/catalog/box-sets",
            """{"items":[{"id":"2344","title":"The Matrix Collection","movie_count":4}]}""",
        )
    }

    @Test
    fun `search switched off on the server has no matches, is not an error, and asks nothing more`() = runBlocking {
        bed.answer("/api/v2/catalog/search/capabilities", """{"revision":"r1","state":"disabled","allowed":true}""")
        catalog()

        assertTrue(bed.nixieSearch.search("matrix").items.isEmpty())
        assertTrue(bed.search.search("matrix").isEmpty())
        assertEquals(listOf("/api/v2/catalog/search/capabilities"), bed.reads())
        assertEquals(emptyList<String>(), bed.trips())
    }

    @Test
    fun `a profile not allowed to search has no matches either`() = runBlocking {
        bed.answer("/api/v2/catalog/search/capabilities", """{"revision":"r1","state":"available","allowed":false}""")
        catalog()
        assertTrue(bed.nixieSearch.search("matrix").items.isEmpty())
        assertEquals(1, bed.reads().size)
    }

    @Test
    fun `the search page asks each kind, the people, a genre by name and their titles`() = runBlocking {
        caps()
        catalog()
        val found = bed.nixieSearch.search("matrix").items.map { it.item }

        val titles = found.map { it.title }
        assertTrue(
            titles.containsAll(
                listOf("Matrix Stories", "The Matrix", "Matrix Night", "Matrix Man", "John Wick", "Big Buck Bunny"),
            ),
        )
        assertEquals(ItemKind.Person, found.single { it.title == "Matrix Man" }.kind)
        assertEquals(bed.id(SiloIdKind.Person, "154015671959727213"), found.single { it.title == "Matrix Man" }.id)
        val box = found.single { it.kind == ItemKind.Collection }
        assertEquals("box sets are named as TMDb gives them, tidied", "The Matrix", box.title)
        assertEquals(bed.id(SiloIdKind.Collection, "boxset:2344"), box.id)
        val reads = bed.reads()
        for (type in listOf("series", "movie", "episode")) {
            assertTrue(type, reads.any { it.startsWith("/api/v2/catalog?q=matrix&type=$type&limit=") })
        }
        assertTrue(reads.contains("/api/v2/catalog/people?q=matrix&limit=12&media_scope=video"))
        assertTrue(reads.contains("/api/v2/catalog/filters/search?facet=genre&q=matrix"))
        assertTrue(
            reads.any {
                it.startsWith(
                    "/api/v2/catalog?source=person&person_id=154015671959727213&type=video&sort=-year",
                )
            },
        )
        assertTrue(reads.any { it.startsWith("/api/v2/catalog?genre=Science%20Fiction&type=video&sort=-year") })
        assertTrue(reads.any { it.startsWith("/api/v2/catalog/box-sets?q=matrix") })
        assertEquals("the capabilities once a search", 1, reads.count { it.contains("search/capabilities") })
        assertEquals(emptyList<String>(), bed.trips())
    }

    @Test
    fun `Glacier's search and its suggestions on Silo - titles, then titles of a person and a genre, then the titles added last`() =
        runBlocking {
            caps(boxSets = false)
            catalog()
            val found = bed.search.search("matrix").map { it.title }
            assertEquals(listOf("Matrix Stories", "John Wick", "Big Buck Bunny"), found)
            assertTrue(bed.reads().any { it.startsWith("/api/v2/catalog?q=matrix&type=video&limit=48") })

            assertEquals(listOf("Amélie"), bed.search.suggestions().map { it.title })
            assertEquals(emptyList<String>(), bed.trips())
        }

    @Test
    fun `a server without the facet search or box sets still searches - those are just none`() = runBlocking {
        caps()
        catalog()
        bed.silo.routes["GET /api/v2/catalog/filters/search"] = { FakeSilo.problem(404, "not_found") }
        bed.silo.routes["GET /api/v2/catalog/box-sets"] = { FakeSilo.problem(404, "not_found") }
        assertEquals(listOf("Matrix Stories", "John Wick"), bed.search.search("matrix").map { it.title })
        assertTrue(bed.nixieSearch.search("matrix").items.none { it.item.kind == ItemKind.Collection })
    }

    @Test
    fun `Silo unreachable or asking a long pause is the search's failure (with Retry), not no results`() = runBlocking {
        bed.silo.routes["GET /api/v2/catalog/search/capabilities"] = {
            FakeSilo.Answer(503, "{}", mapOf("Retry-After" to "120"))
        }
        val busy = runCatching { bed.nixieSearch.search("matrix") }.exceptionOrNull()
        assertEquals(SiloFailure.Busy, (busy as? SiloError)?.failure)
        assertTrue(runCatching { bed.search.search("matrix") }.isFailure)
    }

    @Test
    fun `with the capabilities known, every asked request failing fails the search - music and box sets aren't answers`() =
        runBlocking {
            caps(boxSets = false)
            catalog()
            bed.nixieSearch.search("warm up") // the capabilities are kept
            for (path in listOf("/api/v2/catalog", "/api/v2/catalog/people")) {
                bed.silo.routes["GET $path"] = { FakeSilo.problem(500, "internal") }
            }
            assertTrue(runCatching { bed.nixieSearch.search("matrix") }.isFailure)
            assertEquals(1, bed.reads().count { it.contains("search/capabilities") })
        }
}
