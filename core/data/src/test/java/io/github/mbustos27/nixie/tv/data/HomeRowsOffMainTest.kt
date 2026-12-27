// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data

import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.mbustos27.nixie.tv.silo.SiloCard
import java.time.LocalDateTime
import java.util.Collections
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.model.api.BaseItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.2 (queue 3, the owner's box: the cold start's first frames skipped 30): a Silo session's Home rows are read,
 * decoded and made into cards off the thread that collects them (Home's view model collects on the main thread);
 * Jellyfin's rows stay where they were collected, as before.
 */
class HomeRowsOffMainTest {

    /** Records the thread each part of the rows ran on. */
    private class Parts(override val nixieOnSilo: Boolean) : HomeParts {
        val threads: MutableList<String> = Collections.synchronizedList(mutableListOf())

        private fun noted() {
            threads += thread()
        }

        override suspend fun views() = HomeViews(emptyList()).also { noted() }

        override suspend fun resume() = emptyList<BaseItemDto>().also { noted() }

        override suspend fun nextUp() = emptyList<BaseItemDto>().also { noted() }

        override suspend fun items(dtos: List<BaseItemDto>) = emptyList<MediaItem>().also { noted() }

        // TV 1.2 (rows): the watchlist and seasonal rows, a Silo session's only
        override suspend fun nixieExtras(now: LocalDateTime): NixieExtrasAnswer? = null.also { noted() }

        // TV 1.5: Silo's For you rows, an answer of their own
        override suspend fun nixieForYou(now: LocalDateTime): List<NixieForYouRow>? = null.also { noted() }

        override fun nixieSiloRows(): RowTitles<SiloCard> = object : RowTitles<SiloCard> {
            override suspend fun resume() = emptyList<SiloCard>().also { noted() }

            override suspend fun nextUp() = emptyList<SiloCard>().also { noted() }

            override suspend fun items(titles: List<SiloCard>) = emptyList<MediaItem>().also { noted() }

            override fun facts(title: SiloCard): RowFacts = error("no titles here")
        }
    }

    private fun collect(parts: Parts): Pair<String, HomeProgress> = runBlocking {
        val collector = thread()
        val now = LocalDateTime.of(2026, 12, 8, 13, 0)
        val last = HomeStart.rows(parts, null, NixieHomeSettings(), now).toList().last()
        collector to last
    }

    private companion object {
        /** The thread's name without the coroutine the tests' debug mode adds to it. */
        fun thread(): String = Thread.currentThread().name.substringBefore(" @")
    }

    @Test
    fun `a Silo session's rows are read and made into cards off the collecting thread`() {
        val parts = Parts(nixieOnSilo = true)
        val (collector, last) = collect(parts)

        assertTrue("both rows came in", last.settled && !last.failed)
        assertEquals("the two rows, their cards, the libraries, the extras and For you", 7, parts.threads.size)
        assertTrue(
            "every part ran on the default dispatcher, never on $collector: ${parts.threads}",
            parts.threads.all { it.startsWith("DefaultDispatcher-worker") },
        )
    }

    @Test
    fun `a Jellyfin session's rows run where they are collected, as before`() {
        val parts = Parts(nixieOnSilo = false)
        val (collector, last) = collect(parts)

        assertTrue("both rows came in", last.settled && !last.failed)
        assertEquals(5, parts.threads.size)
        assertTrue("every part ran on $collector: ${parts.threads}", parts.threads.all { it == collector })
    }
}
