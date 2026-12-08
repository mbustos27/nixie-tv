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
    fun `five libraries' tabs are read four at a time`() = runTest {
        browse.behind = backgroundScope
        fake.collections["15"] = Triple("Docs", "4", emptyList())
        fake.collections["16"] = Triple("Kids", "5", emptyList())

        val titles = browse.firstPage(silo, page, 24).items.map(MediaItem::title)

        assertEquals(6, titles.size)
        assertEquals(5, fake.seen.count { it.path.startsWith("/api/v2/library/") })
        assertEquals("at most four tabs at once", SiloBrowse.TABS_AT_ONCE, silo.most)
        // collections/server and the profile's own at once, four tabs, then the fifth: three reads long
        assertEquals(3 * READ_MS, currentTime)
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
    fun `a kept list whose pictures' signatures run out soon is read from Silo before it shows`() = runTest {
        // Silo's picture addresses are signed and run out; a card asks the address it was read with
        var date = DATE_MS
        browse.wall = { date }
        fake.collectionSignature = { "exp=${(date + 20 * MINUTE_MS) / 1_000}&sig=x" }
        browse.behind = backgroundScope
        browse.firstPage(silo, page, 24)
        val reads = fake.count(SERVER)
        clock += AFTER_A_WHILE_MS
        date += 6 * MINUTE_MS // 14 minutes to go, under the margin

        val began = currentTime
        browse.firstPage(silo, page, 24)

        assertEquals("read before it shows", reads + 1, fake.count(SERVER))
        assertTrue("it waited for Silo", currentTime > began)
    }

    @Test
    fun `a kept list signed with no end to read shows at once for five minutes only`() = runTest {
        fake.collectionSignature = { "sig=x" }
        browse.behind = backgroundScope
        browse.firstPage(silo, page, 24)
        clock += AFTER_A_WHILE_MS
        val shownAt = currentTime
        browse.firstPage(silo, page, 24)
        assertEquals("shown at once", shownAt, currentTime)
        advanceTimeBy(10 * READ_MS) // the read behind it
        runCurrent()
        val reads = fake.count(SERVER)

        clock += SiloBrowse.SIGNED_UNREAD_KEPT_MS + 1
        browse.firstPage(silo, page, 24)

        assertEquals("read before it shows", reads + 1, fake.count(SERVER))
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
        const val MINUTE_MS = 60_000L
        const val DATE_MS = 1_796_000_000_000L // late 2026
        const val SERVER = "/api/v2/collections/server"
    }
}
