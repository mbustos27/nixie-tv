// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryQuery
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.2 (queue 1, the owner's box on 2026-12-05: the top bar's Collections page took 3,513 and 3,577 ms from the
 * server on two opens a minute and a half apart; plain Movies took 319 ms): the page reads each library's Collections
 * tab side by side (it read them one after another, the profile's own collections last), and a page opened again for
 * the same profile and age limit shows what was read at once while Silo is read again behind it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiloCollectionsAgainTest {
    private val fake = FakeSiloCatalog().apply {
        collections["11"] = Triple("Zed", "1", emptyList())
        collections["12"] = Triple("Anime picks", "3", emptyList())
        collections["13"] = Triple("Best of shows", "2", emptyList())
        collections["0b1e-own"] = Triple("My rainy days", null, emptyList())
        shelfMost = 0 // every shelf shows fewer than it holds: each library's tab is read
    }
    private val silo = SlowSilo(fake)
    private var clock = 0L
    private val browse = SiloBrowse().also { it.now = { clock } }
    private val page = LibraryQuery.nixieCollections()

    @After
    fun tearDown() {
        fake.close()
        SiloBrowse.forgetAll()
    }

    @Test
    fun `the Collections page reads the libraries' tabs side by side, the profile's own beside the server's`() =
        runTest {
            browse.behind = backgroundScope

            val titles = browse.firstPage(silo, page, 24).items.map(MediaItem::title)

            assertEquals(listOf("Anime picks", "Best of shows", "My rainy days", "Zed"), titles)
            assertEquals(3, fake.seen.count { it.path.startsWith("/api/v2/library/") })
            // collections/server and the profile's own at once, then the three tabs at once: two reads long, not five
            assertEquals(2 * READ_MS, currentTime)
            assertEquals(3, silo.most)
        }

    @Test
    fun `opened again, the page shows what was read at once and reads Silo again behind it`() = runTest {
        browse.behind = backgroundScope
        browse.firstPage(silo, page, 24)
        val reads = fake.count(SERVER)
        clock += AFTER_A_WHILE_MS
        fake.collections["14"] = Triple("Cold cases", "1", emptyList())
        val told = backgroundScope.launch { SiloBrowse.relisted.first() }
        runCurrent()

        val hold = CompletableDeferred<Unit>().also { silo.hold = it }
        val began = currentTime
        val again = browse.firstPage(silo, page, 24).items.map(MediaItem::title)

        assertEquals("no wait for Silo", began, currentTime)
        assertEquals(listOf("Anime picks", "Best of shows", "My rainy days", "Zed"), again)
        hold.complete(Unit)
        advanceTimeBy(10 * READ_MS) // the read behind runs in the background scope, which advanceUntilIdle leaves
        runCurrent()
        assertEquals("read again behind it, once", reads + 1, fake.count(SERVER))
        assertTrue("the page is told the list changed", told.isCompleted)
        assertTrue("Cold cases" in browse.firstPage(silo, page, 24).items.map(MediaItem::title))
    }

    @Test
    fun `under another age limit the kept list isn't shown`() = runTest {
        val limit = Limit()
        browse.age = limit
        browse.behind = backgroundScope
        browse.firstPage(silo, page, 24)
        val reads = fake.count(SERVER)
        clock += AFTER_A_WHILE_MS

        limit.maxAge = 12
        browse.firstPage(silo, page, 24)

        assertEquals("read before it shows", reads + 1, fake.count(SERVER))
    }

    /** The fake catalog, each read [READ_MS] long; [most] reads at once, and [hold] keeps reads waiting. */
    private class SlowSilo(private val fake: FakeSiloCatalog) : SiloCatalogReader by fake {
        var hold: CompletableDeferred<Unit>? = null
        var most = 0
        private var now = 0

        override suspend fun get(path: String): JsonElement {
            now++
            most = maxOf(most, now)
            try {
                hold?.await()
                delay(READ_MS)
                return fake.get(path)
            } finally {
                now--
            }
        }
    }

    private class Limit : SiloAgeLimit {
        var maxAge: Int? = null

        override suspend fun hidden() = maxAge?.let { SiloAgeLimit.Hidden(it, blockUnrated = false) }

        override suspend fun screen(items: List<MediaItem>) = items
    }

    private companion object {
        const val READ_MS = 100L
        const val AFTER_A_WHILE_MS = 90_000L
        const val SERVER = "/api/v2/collections/server"
    }
}
