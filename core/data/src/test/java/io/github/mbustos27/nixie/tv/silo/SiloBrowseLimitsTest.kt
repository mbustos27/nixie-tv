// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryQuery
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryScope
import io.github.glacier_jellyfin.androidtv.core.data.media.LibrarySort
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.mbustos27.nixie.tv.data.library.NixieLibraryPaging
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * TV 1.1 (A), the review's findings: this TV's age limit inside paged lists (Silo's rules first, the device's on top,
 * and the grid's places never moved by a hidden title), an estimated total left unknown, a Collections page that keeps
 * what it could read, and collections by name whatever the library's sort.
 */
class SiloBrowseLimitsTest {
    private val silo = FakeSiloCatalog()
    private val limit = Limit(12)
    private val browse = SiloBrowse().also {
        it.now = { 0 }
        it.age = limit
    }
    private val movies get() = silo.mapper.ids.remember(SiloIdKind.Library, "1")
    private val byTitle get() = LibraryQuery(LibraryKind.Movies, libraryId = movies)

    /** This TV's limit (as AgeFilter's while it hides titles): over [age] is left out on the device too. */
    private class Limit(val age: Int?) : SiloAgeLimit {
        var on = true
        var hiddenOnDevice = 0

        override suspend fun hidden() = SiloAgeLimit.Hidden(age, blockUnrated = false).takeIf { on }

        override suspend fun screen(items: List<MediaItem>): List<MediaItem> {
            if (!on) return items
            return items.filterNot { SiloAgeFilter.over(it.officialRating, age, false) }
                .also { hiddenOnDevice += items.size - it.size }
        }
    }

    // four blocks of 100 by title: R (17, over the limit), PG (10), R, PG
    private fun blocks() {
        listOf("A" to "R", "B" to "PG", "C" to "R", "D" to "PG").forEach { (letter, rating) ->
            repeat(100) { i ->
                val n = silo.titles.size + 1
                silo.titles += FakeSiloCatalog.Title("movie-tmdb-$n", "$letter film %03d".format(i), rating = rating)
            }
        }
    }

    /** The grid's loop (LibraryViewModel.loadUpTo): the first page, then each next one at its place after what it shows. */
    private suspend fun scrollToEnd(query: LibraryQuery): List<MediaItem> {
        var items = emptyList<MediaItem>()
        var total: Int? = null
        repeat(PAGES_MOST) {
            if (total?.let { items.size >= it } == true) return items
            val page = if (items.isEmpty()) {
                browse.firstPage(silo, query, PAGE)
            } else {
                browse.page(silo, query, items.size, PAGE, null)
            }
            val before = items.size
            items = NixieLibraryPaging.appended(items, page.items)
            total = page.total ?: total
            if (page.items.isEmpty() || items.size == before) return items
        }
        return items
    }

    private fun catalogReads() = silo.seen.filter { it.path == SiloCatalogQuery.CATALOG }

    @After
    fun tearDown() {
        silo.close()
        SiloBrowse.forgetAll()
    }

    // ---- Major 1: the age limit inside paged lists

    @Test
    fun `this TV's limit goes to Silo as rules, so the shown list's places, total and letters are Silo's`() =
        runBlocking {
            blocks()
            val shown = scrollToEnd(byTitle)
            assertEquals(200, shown.size)
            assertTrue(shown.all { it.officialRating == "PG" })
            assertEquals("Silo left them out: nothing hidden on the device", 0, limit.hiddenOnDevice)
            val groups = catalogReads().first().query["groups"]!!
            assertTrue(groups.contains("\"field\":\"content_rating\",\"op\":\"is_not\",\"value\":\"R\""))
            assertEquals(1, silo.count("/api/v2/catalog/filters"))
            assertEquals(setOf('B', 'D'), browse.knownLetters(silo, byTitle))
            assertEquals(200, browse.count(silo, byTitle))
            assertEquals("D's first place in the shown list", 100, browse.position(silo, byTitle, 'D'))
        }

    @Test
    fun `titles Silo's rules miss are hidden on the device, and the grid still scrolls to the end`() = runBlocking {
        blocks()
        silo.ignoreRatingRules = true // 200 titles over the limit come back from Silo
        val shown = scrollToEnd(byTitle)
        assertEquals("every title the limit allows, none twice", 200, shown.size)
        assertEquals(200, shown.map { it.id }.toSet().size)
        assertTrue(shown.all { it.officialRating == "PG" })
        assertEquals(200, limit.hiddenOnDevice)
        val asked = catalogReads().mapNotNull { it.query["seek"] ?: it.query["cursor"]?.let { "cursor" } }
        assertTrue("never read back over what was shown", asked.none { it == "70" || it == "140" })
    }

    @Test
    fun `with no limit nothing is asked of the filters and nothing goes as a rule`() = runBlocking {
        blocks()
        limit.on = false
        assertEquals(400, scrollToEnd(byTitle).size)
        assertEquals(0, silo.count("/api/v2/catalog/filters"))
        assertNull(catalogReads().first().query["groups"])
    }

    @Test
    fun `unrated titles go as a rule too when the limit leaves them out`() {
        val hidden = SiloAgeLimit.Hidden(12, blockUnrated = true)
        assertEquals(listOf("", "NR", "R", "TV-MA"), hidden.excluded(listOf("PG", "R", "NR", "TV-MA", "G")))
        assertEquals(listOf("R"), SiloAgeLimit.Hidden(12, blockUnrated = false).excluded(listOf("PG", "R", "NR")))
    }

    // ---- F (integration): A's rules on E's final AgeFilter (episodes by their series and the device's checks are
    // E's tests; here the browse side: prefixes, unreadable as unrated, no advisory cap, a failed check hides nothing)

    @Test
    fun `E's rating rules decide what goes to Silo, prefixes read and unreadable counted as unrated`() {
        val ratings = listOf("GB:15", "US:PG", "KR:ALL", "TV-NR", "Mystery", "DE:FSK 16", "R")
        assertEquals(listOf("DE:FSK 16", "GB:15", "R"), SiloAgeLimit.Hidden(12, blockUnrated = false).excluded(ratings))
        assertEquals(
            listOf("", "DE:FSK 16", "GB:15", "Mystery", "R", "TV-NR"),
            SiloAgeLimit.Hidden(12, blockUnrated = true).excluded(ratings),
        )
        assertEquals(
            "only unrated, with no age",
            listOf("", "Mystery", "TV-NR"),
            SiloAgeLimit.Hidden(null, blockUnrated = true).excluded(ratings),
        )
    }

    @Test
    fun `a scope whose ratings can't be read hides nothing it shouldn't and the grid still lists`() = runBlocking {
        blocks()
        silo.routes["GET /api/v2/catalog/filters"] = {
            throw SiloError(SiloFailure.Other, 500, FakeSiloCatalog.problem("internal"))
        }
        val shown = scrollToEnd(byTitle)
        assertEquals("the list shows: every title the limit allows", 200, shown.size)
        assertTrue(shown.all { it.officialRating == "PG" })
        assertEquals("the device screened what no rule left out", 200, limit.hiddenOnDevice)
        assertNull("no rules sent", catalogReads().first().query["groups"])
    }

    // ---- Major 2: an estimated total

    @Test
    fun `an estimated total is no total, and the grid reads on to the real end`() = runBlocking {
        repeat(300) { silo.titles += FakeSiloCatalog.Title("movie-tmdb-${it + 1}", "Film %03d".format(it)) }
        silo.estimate = 150 // Silo's guess, lower than the list
        limit.on = false
        val q = byTitle.copy(sort = LibrarySort.Year)
        val first = browse.firstPage(silo, q, PAGE)
        assertNull("not a count", first.total)
        try {
            browse.count(silo, q)
            fail("an estimate is no count")
        } catch (e: SiloCountUnknown) {
            assertTrue(e.message!!.contains("estimate"))
        }
        assertTrue(
            runCatching { SiloBrowse.count(silo, movies, LibraryKind.Movies) }.exceptionOrNull() is SiloCountUnknown,
        )
        assertEquals("nothing stops the grid at the estimate", 300, scrollToEnd(q).size)
        assertEquals("the end made it exact", 300, browse.count(silo, q))
    }

    // ---- Minor 3: the Collections page keeps what it could read

    @Test
    fun `the Collections page keeps what was read when a list, a tab or a card fails`() = runBlocking {
        limit.on = false
        silo.collections["11"] = Triple("Films", "1", emptyList())
        silo.collections["12"] = Triple("Shows", "2", emptyList())
        silo.collections["0b1e-own"] = Triple("Mine", null, emptyList())
        silo.shelfMost = 0 // each shelf asks its tab
        val notHere = SiloError(SiloFailure.Other, 503, FakeSiloCatalog.problem("unavailable"))
        silo.routes["GET /api/v2/library/2/collections"] = { throw notHere }
        silo.routes["GET /api/v2/collections"] = {
            FakeSiloCatalog.parse(
                """{"items":[{"name":"No id"},{"id":"0b1e-own","name":"Mine","item_count":1}],"groups":[]}""",
            )
        }
        val page = browse.firstPage(silo, LibraryQuery.nixieCollections(), 24)
        assertEquals(
            "the tab that failed left out, the card with no id left out",
            listOf("Films", "Mine"),
            page.items.map { it.title },
        )

        SiloBrowse.forgetAll()
        val all = SiloBrowse().also { it.now = { 1_000_000 } }
        silo.routes["GET /api/v2/collections/server"] = { throw notHere }
        assertEquals(listOf("Mine"), all.firstPage(silo, LibraryQuery.nixieCollections(), 24).items.map { it.title })
        silo.routes["GET /api/v2/collections"] = { throw notHere }
        val none = runCatching { SiloBrowse().firstPage(silo, LibraryQuery.nixieCollections(), 24) }
        assertTrue("nothing could be read: it fails", none.exceptionOrNull() is SiloError)
    }

    // ---- Minor 5: collections by name, whatever the library's sort

    @Test
    fun `collections go A to Z under the library's newest first, and Z to A only by name`() = runBlocking {
        limit.on = false
        val names = listOf("Alpha", "Mid", "Zed")
        names.forEachIndexed { i, t -> silo.collections["${i + 1}"] = Triple(t, "1", emptyList()) }
        val tab = byTitle.copy(scope = LibraryScope.Collections)
        val newest = browse.firstPage(silo, tab.copy(sort = LibrarySort.DateAdded, descending = true), 24)
        assertEquals(listOf("Alpha", "Mid", "Zed"), newest.items.map { it.title })
        assertEquals(0, browse.position(silo, tab.copy(sort = LibrarySort.DateAdded, descending = true), 'A'))
        val zToA = browse.page(silo, tab.copy(descending = true), 0, 24, null)
        assertEquals(listOf("Zed", "Mid", "Alpha"), zToA.items.map { it.title })
    }

    private companion object {
        const val PAGE = 70
        const val PAGES_MOST = 100
    }
}
