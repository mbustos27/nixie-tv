// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.library

import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryQuery
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryScope
import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.0.2 (Silo): a collection's members, a person's credits and the list of all collections are read without a
 * limit of their own. A Silo server answers such a read with 24 rows and never more than [CAP] per page (here cut
 * to 25, under the 500 the app asks for, so the pages the server really makes are followed). The whole list must
 * arrive from the count the server gives. "From the contract, not yet a live Silo."
 */
class AllPagesTest {

    private val cache: File = Files.createTempDirectory("nixie-allpages").toFile()

    @After
    fun tearDown() {
        cache.deleteRecursively()
    }

    private val requests: MutableList<Map<String, Any?>> = Collections.synchronizedList(mutableListOf())

    private fun id(kind: String, n: Int) = UUID.nameUUIDFromBytes("$kind-$n".toByteArray())

    private val setId = id("set", 0)
    private val members = (1..MEMBERS).map { id("member", it) }
    private val credits = (1..CREDITS).map { id("credit", it) }
    private val sets = (1..SETS).map { id("box", it) }

    private fun rows(
        all: List<UUID>,
        type: String,
        query: Map<String, Any?>,
    ): String {
        val start = query["startIndex"] as? Int ?: 0
        // Silo: 24 rows without a Limit, and no page above the cap; the count is the whole list.
        val limit = (query["limit"] as? Int ?: DEFAULT_PAGE).coerceAtMost(CAP)
        val page = all.drop(start).take(limit).joinToString(",") {
            """{"Id":"$it","Name":"N-$it","SortName":"n","Type":"$type"}"""
        }
        return """{"Items":[$page],"TotalRecordCount":${all.size},"StartIndex":$start}"""
    }

    private val server = FakeLibraryServer(cache) { query ->
        requests += query
        val types = (query["includeItemTypes"] as? Collection<*>).orEmpty()
        when {
            query["parentId"] == setId -> rows(members, "Movie", query)

            (query["personIds"] as? Collection<*>)?.isNotEmpty() == true -> rows(credits, "Movie", query)

            query["parentId"] != null && BaseItemKind.SERIES in types -> {
                // How many shows this collection holds (a count): every second collection holds one.
                val holds = sets.indexOf(query["parentId"]) % 2 == 0
                """{"Items":[],"TotalRecordCount":${if (holds) 1 else 0},"StartIndex":0}"""
            }

            (query["ids"] as? Collection<*>)?.isNotEmpty() == true ->
                rows(sets.filter { it in query["ids"] as Collection<*> }, "BoxSet", query)

            else -> rows(sets, "BoxSet", query)
        }
    }

    @Test
    fun `a collection with 60 members shows all 60 where the server's default page is 24`() = runBlocking {
        val shown = server.newDetails().collectionItems(setId)
        assertEquals(members, shown.map { it.id })
        assertTrue(requests.all { it["limit"] is Int && (it["limit"] as Int) <= NixieAllPages.PAGE })
        assertEquals(listOf(0, 25, 50), requests.map { it["startIndex"] })
    }

    @Test
    fun `a person with 40 credits shows all 40`() = runBlocking {
        val person = server.newDetails().person(UUID.nameUUIDFromBytes("person".toByteArray()))
        assertEquals(credits, person.credits.map { it.item.id })
    }

    @Test
    fun `the Shows Collections tab finds the collections that hold a show among all 30, not the first 24`() =
        runBlocking {
            val query = LibraryQuery(LibraryKind.Shows, scope = LibraryScope.Collections)
            server.newRepository().firstPage(query, limit = 70)
            val asked = requests.first { (it["ids"] as? Collection<*>)?.isNotEmpty() == true }["ids"] as Collection<*>
            assertEquals(sets.filterIndexed { n, _ -> n % 2 == 0 }.toSet(), asked.toSet())
        }

    @Test
    fun `a single-file title whose file has an id of its own tells it, one with the item's id does not`() =
        runBlocking {
            val own = "0123456789abcdef0123456789abcdef"
            fun movie(id: Any?, source: String) =
                """{"Id":"$id","Name":"Film","Type":"Movie","MediaSources":[{"Id":"$source",
            "Protocol":"File","Type":"Default","IsRemote":false,"ReadAtNativeFramerate":false,"IgnoreDts":false,
            "IgnoreIndex":false,"GenPtsInput":false,"SupportsTranscoding":true,"SupportsDirectStream":true,
            "SupportsDirectPlay":true,"IsInfiniteStream":false,"UseMostCompatibleTranscodingProfile":false,
            "RequiresOpening":false,"RequiresClosing":false,"RequiresLooping":false,"SupportsProbing":true,
            "MediaStreams":[],"MediaAttachments":[],"Formats":[],"RequiredHttpHeaders":{},"HasSegments":false,
            "TranscodingSubProtocol":"http"}]}"""
            val silo = FakeLibraryServer(cache, item = { movie(it, own) }) { "{}" }.newDetails()
            assertEquals(own, silo.details(setId).fileId)
            val jellyfin = FakeLibraryServer(
                cache,
                item = { movie(it, it.toString().replace("-", "")) },
            ) { "{}" }.newDetails()
            assertNull(jellyfin.details(setId).fileId)
        }

    @Test
    fun `a list of one page asks once`() = runBlocking {
        val few = FakeLibraryServer(cache, answer = { query ->
            requests += query
            rows(members.take(3), "Movie", query)
        })
        assertEquals(3, few.newDetails().collectionItems(setId).size)
        assertEquals(1, requests.size)
    }

    private companion object {
        const val MEMBERS = 60
        const val CREDITS = 40
        const val SETS = 30
        const val CAP = 25
        const val DEFAULT_PAGE = 24
    }
}
