// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryQuery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.5.4 (parity with desktop 1.23.8): the Collections page said "The server lists no collections." after a read that
 * failed. Nothing found while a part failed is that failure.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiloCollectionsFailedTest {
    private val silo = FakeSiloCatalog()
    private val page = LibraryQuery.nixieCollections()
    private val busy = SiloError(SiloFailure.Busy, 503, FakeSiloCatalog.problem("unavailable"), retryAfterMs = 60_000)

    @After
    fun tearDown() {
        silo.close()
        SiloBrowse.forgetAll()
    }

    private suspend fun failure(browse: SiloBrowse = SiloBrowse()) =
        runCatching { browse.firstPage(silo, page, 24) }.exceptionOrNull()

    @Test
    fun `the server's collections unread and none of the profile's own is a failure, not an empty page`() = runTest {
        silo.collections["11"] = Triple("Films", "1", emptyList())
        silo.routes["GET /api/v2/collections/server"] = { throw busy }
        val browse = SiloBrowse()
        assertEquals(busy, failure(browse))
        // nothing empty was kept: asked again, the page lists them
        silo.routes.clear()
        assertEquals(listOf("Films"), browse.firstPage(silo, page, 24).items.map { it.title })
    }

    @Test
    fun `the profile's own unread, and none on the server, is a failure`() = runTest {
        silo.routes["GET /api/v2/collections"] = { throw busy }
        assertEquals(busy, failure())
    }

    @Test
    fun `a library that shows none of its collections and whose tab fails is a failure`() = runTest {
        silo.collections["11"] = Triple("Films", "1", emptyList())
        silo.shelfMost = 0
        silo.routes["GET /api/v2/library/1/collections"] = { throw busy }
        assertEquals(busy, failure())
    }

    @Test
    fun `a server with none, or without the profile's own route, still lists none`() = runTest {
        assertTrue(SiloBrowse().firstPage(silo, page, 24).items.isEmpty())
        SiloBrowse.forgetAll()
        silo.routes["GET /api/v2/collections"] = { throw SiloError(SiloFailure.Other, 404) }
        assertTrue(SiloBrowse().firstPage(silo, page, 24).items.isEmpty())
    }

    @Test
    fun `a list read again behind the one shown keeps it when Silo was busy for a part`() = runTest {
        silo.collections["11"] = Triple("Films", "1", emptyList())
        silo.collections["0b1e-own"] = Triple("Mine", null, emptyList())
        var clock = 0L
        val browse = SiloBrowse().also {
            it.now = { clock }
            it.behind = backgroundScope
        }
        assertEquals(2, browse.firstPage(silo, page, 24).items.size)
        clock += 60_000
        silo.routes["GET /api/v2/collections/server"] = { throw busy }
        repeat(2) {
            assertEquals(listOf("Films", "Mine"), browse.firstPage(silo, page, 24).items.map { it.title })
            runCurrent()
        }
    }
}
