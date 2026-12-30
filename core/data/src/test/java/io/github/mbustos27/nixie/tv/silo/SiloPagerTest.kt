// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * TV 1.1 (A): [SiloPager], Silo's cursor pages served as offset ranges, with desktop 1.11's lessons: fixed pages, the
 * window cursor sent back as `cursor=` with `seek=` (never `window_cursor=`), `invalid_cursor` started over once,
 * three minutes at most for cursors, window and total, and a long Retry-After failing at once.
 */
class SiloPagerTest {
    private val silo = FakeSiloCatalog()
    private var clock = 0L
    private val query = "/api/v2/catalog?library_id=1&type=movie&sort=title"

    private fun titles(n: Int) {
        repeat(n) { silo.titles += FakeSiloCatalog.Title("movie-tmdb-${it + 1}", "Title %05d".format(it)) }
    }

    private fun pager(size: Int = SiloPager.SCREEN_PAGE) = SiloPager(silo::get, query, size) { clock }

    private val id = { e: JsonElement -> (e as JsonObject)["content_id"]!!.jsonPrimitive.content }

    private fun catalogReads() = silo.seen.filter { it.path == "/api/v2/catalog" }

    @After
    fun tearDown() = silo.close()

    @Test
    fun `pages go on by their cursors, in fixed pages, and the rest of a page asks nothing`() = runBlocking {
        titles(250)
        val p = pager()
        val first = p.read(0, 70, withTotal = true, id)
        val second = p.read(70, 70, withTotal = true, id)
        val third = p.read(140, 70, withTotal = true, id)
        assertEquals((1..70).map { "movie-tmdb-$it" }, first.items)
        assertEquals((71..140).map { "movie-tmdb-$it" }, second.items)
        assertEquals((141..210).map { "movie-tmdb-$it" }, third.items)
        val reads = catalogReads()
        assertEquals("three pages of 100 cover 210 titles", 3, reads.size)
        assertTrue(reads.all { it.query["limit"] == "100" })
        assertNull("the first page has no cursor", reads[0].query["cursor"])
        assertEquals("c:", reads[1].query["cursor"]!!.take(2))
        assertNull("in order, no seek", reads[1].query["seek"])
        assertEquals(250, first.total)
        assertTrue(first.totalExact)
        assertNull("only the first page counts", reads[0].query["skip_total"])
        assertEquals("true", reads[1].query["skip_total"])
    }

    @Test
    fun `a jump sends the window back as cursor= with seek=, never window_cursor=`() = runBlocking {
        titles(1000)
        val p = pager()
        p.read(0, 70, withTotal = true, id)
        val jumped = p.read(620, 70, withTotal = true, id)
        assertEquals("movie-tmdb-621", jumped.items.first())
        val jump = catalogReads().last()
        assertEquals("620", jump.query["seek"])
        assertEquals("w:", jump.query["cursor"]!!.take(2))
        assertFalse(silo.seen.any { "window_cursor" in it.query })
    }

    @Test
    fun `a jump before any window seeks alone`() = runBlocking {
        titles(500)
        val range = pager().read(300, 10, withTotal = false, id)
        assertEquals("movie-tmdb-301", range.items.first())
        val read = catalogReads().single()
        assertEquals("300", read.query["seek"])
        assertNull(read.query["cursor"])
    }

    @Test
    fun `invalid_cursor forgets the cursors and asks again by seek, once a read`() = runBlocking {
        titles(300)
        val p = pager()
        p.read(0, 100, withTotal = true, id)
        silo.refuseCursors = 1
        val again = p.read(100, 50, withTotal = true, id)
        assertEquals("movie-tmdb-101", again.items.first())
        assertEquals(1, p.restarts)
        val retry = catalogReads().last()
        assertEquals("100", retry.query["seek"])
        assertNull("the window went with the cursors", retry.query["cursor"])

        silo.routes["GET /api/v2/catalog"] = {
            throw SiloError(SiloFailure.Other, 400, FakeSiloCatalog.problem(SiloPager.INVALID_CURSOR))
        }
        val before = catalogReads().size
        try {
            p.read(200, 50, withTotal = true, id)
            fail("a second invalid_cursor in one read fails it")
        } catch (e: SiloError) {
            assertEquals(SiloPager.INVALID_CURSOR, e.code)
        }
        assertEquals("asked twice, no more", before + 2, catalogReads().size)
    }

    @Test
    fun `the cursors, the window and the total last three minutes`() = runBlocking {
        titles(400)
        val p = pager()
        p.read(0, 100, withTotal = true, id)
        p.read(100, 100, withTotal = true, id) // a cursor kept for 200
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-9999", "Title 99999")
        clock += SiloPager.KEPT_FOR_MS + 1
        val later = p.read(200, 10, withTotal = true, id)
        val read = catalogReads().last()
        assertEquals("sought afresh", "200", read.query["seek"])
        assertNull("no cursor of the old fence", read.query["cursor"])
        assertNull("the total asked again", read.query["skip_total"])
        assertEquals(401, later.total)
    }

    @Test
    fun `the end of the list makes the total exact`() = runBlocking {
        titles(130)
        val p = pager()
        val first = p.read(0, 100, withTotal = false, id)
        assertNull("not asked", first.total)
        val rest = p.read(100, 100, withTotal = false, id)
        assertEquals(30, rest.items.size)
        assertTrue(rest.end)
        assertEquals(130, rest.total)
        assertTrue(rest.totalExact)
    }

    @Test
    fun `an empty library is one request, no titles, a total of 0`() = runBlocking {
        val range = pager().read(0, 70, withTotal = true, id)
        assertTrue(range.items.isEmpty())
        assertTrue(range.end)
        assertEquals(0, range.total)
        assertEquals(1, catalogReads().size)
    }

    @Test
    fun `a read past the end is empty and ends`() = runBlocking {
        titles(20)
        val range = pager().read(500, 70, withTotal = true, id)
        assertTrue(range.items.isEmpty())
        assertTrue(range.end)
    }

    @Test
    fun `a server that ignores the cursor ends the read, never a loop`() = runBlocking {
        titles(300)
        silo.ignoreCursors = true
        val range = pager().read(0, 300, withTotal = true, id)
        assertEquals(100, range.items.size)
        assertTrue(range.end)
        assertEquals(2, catalogReads().size)
    }

    @Test
    fun `a card that doesn't map is left out but counted`() = runBlocking {
        titles(10)
        val range = pager().read(0, 10, withTotal = true) { e -> id(e).takeIf { it != "movie-tmdb-3" } }
        assertEquals(9, range.items.size)
        val next = pager().read(3, 1, withTotal = false, id)
        assertEquals("movie-tmdb-4", next.items.single())
    }

    @Test
    fun `a long Retry-After fails the read at once`() = runBlocking {
        titles(10)
        silo.routes["GET /api/v2/catalog"] = {
            throw SiloError(SiloFailure.Busy, 429, retryAfterMs = 120_000)
        }
        try {
            pager().read(0, 10, withTotal = true, id)
            fail("a busy server fails the read")
        } catch (e: SiloError) {
            assertEquals(SiloFailure.Busy, e.failure)
        }
        assertEquals("never asked again", 1, catalogReads().size)
    }

    @Test
    fun `TV 1_5_5 - from the second pause in a row its pages are half as large, sought anew`() = runBlocking {
        titles(300)
        val p = pager()
        p.read(0, 100, withTotal = true, id)
        var busy = 2
        silo.routes["GET /api/v2/catalog"] = {
            if (busy-- > 0) throw SiloError(SiloFailure.Busy, 429, retryAfterMs = 30_000)
            null
        }
        repeat(2) { runCatching { p.read(100, 70, withTotal = true, id) } }
        val read = p.read(100, 70, withTotal = true, id)
        assertEquals((101..170).map { "movie-tmdb-$it" }, read.items)
        val asked = catalogReads().drop(1)
        assertEquals(listOf("100", "100", "50", "50"), asked.map { it.query["limit"] })
        assertEquals("a cursor of the larger page is not sent", "100", asked[2].query["seek"])
    }

    @Test
    fun `a bulk pager reads 200 a page, and a page never asks for more than Silo gives`() = runBlocking {
        titles(450)
        val bulk = SiloPager(silo::get, query, 1000) { clock }
        assertEquals(SiloPager.BULK_PAGE, bulk.size)
        val all = bulk.read(0, 450, withTotal = false, id)
        assertEquals(450, all.items.size)
        assertEquals(listOf("200", "200", "200"), catalogReads().map { it.query["limit"] })
    }

    @Test
    fun `a value with spaces and symbols is escaped for the address`() {
        assertEquals("/x?genre=Science%20Fiction", SiloPager.param("/x", "genre", "Science Fiction"))
        assertEquals("/x?a=1&q=%26%3D%3F", SiloPager.param("/x?a=1", "q", "&=?"))
    }
}
