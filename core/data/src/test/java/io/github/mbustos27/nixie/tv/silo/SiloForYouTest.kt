// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** TV 1.5 (For you, slice 1): Silo's taste rows as Home shows them. Ids and titles are made up. */
class SiloForYouTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun card(id: String, type: String = "movie") = """{"content_id":"$id","type":"$type","title":"T$id"}"""

    private fun row(
        key: String?,
        title: String?,
        type: String?,
        vararg ids: String,
        kind: String = "movie",
    ) = listOfNotNull(
        key?.let { "\"key\":\"$it\"" },
        title?.let { "\"title\":\"$it\"" },
        type?.let { "\"type\":\"$it\"" },
        "\"items\":[${ids.joinToString(",") { card(it, kind) }}]",
    ).joinToString(",", "{", "}")

    private fun rows(vararg rows: String): List<io.github.mbustos27.nixie.tv.data.NixieForYouRow> {
        val doc = Json { ignoreUnknownKeys = true }
            .decodeFromString(SiloTasteRows.serializer(), """{"items":[${rows.joinToString(",")}]}""")
        val mapper = SiloMapper("http://silo.test", SiloIdMap(folder.newFolder(), "srv-1"))
        return runBlocking { SiloForYou.rowsOf(doc) { cards -> cards.map(mapper::item) } }
    }

    @Test
    fun rowsKeepSilosOrderAndWords() {
        val shown = rows(
            row("a", "Because you watched X", "cluster", "1", "2", "3"),
            row("b", "Slow dramas", null, "4", "5", "6", "7"),
        )
        assertEquals(listOf("a", "b"), shown.map { it.key })
        assertEquals("Because you watched X", shown[0].label)
        assertEquals(4, shown[1].items.size)
    }

    @Test
    fun aTitleShowsInTheFirstRowOnly() {
        val shown = rows(
            row("a", "One", "cluster", "1", "2", "3"),
            row("b", "Two", "cluster", "3", "4", "5", "6"),
        )
        assertEquals(3, shown[1].items.size)
    }

    @Test
    fun aRowBelowTheFewestOrWithoutWordsIsLeftOutAndGivesItsTitlesBack() {
        val shown = rows(
            row("a", "Short", "cluster", "1", "2"),
            row("b", null, "cluster", "3", "4", "5"),
            row("c", "Kept", "cluster", "1", "2", "3"),
        )
        assertEquals(listOf("c"), shown.map { it.key })
        assertEquals(3, shown[0].items.size)
    }

    @Test
    fun otherRowTypesAndBooksAreLeftOut() {
        val shown = rows(
            row("a", "Not a cluster", "trending", "1", "2", "3"),
            row("b", "Books", "cluster", "4", "5", "6", kind = "ebook"),
            row("c", "Good", "cluster", "7", "8", "9"),
        )
        assertEquals(listOf("c"), shown.map { it.key })
    }

    @Test
    fun aLongRowShowsSixteenAndSaysItHoldsMore_andItsRestMayShowInALaterRow() {
        val ids = (1..20).map { "$it" }.toTypedArray()
        val shown = rows(
            row("a", "Long", "cluster", *ids),
            row("b", "Exactly Home's", "cluster", *(16..32).map { "$it" }.toTypedArray()),
        )
        assertEquals(SiloRows.ROW_MOST, shown[0].items.size)
        assertTrue("it holds more", shown[0].more)
        assertEquals("17 to 32, which the first row didn't show", SiloRows.ROW_MOST, shown[1].items.size)
        assertEquals("all of it shows", false, shown[1].more)
    }

    @Test
    fun atMostThreeRowsShow() {
        val shown = rows(
            *(1..6).map { n -> row("r$n", "Row $n", "cluster", "${n}1", "${n}2", "${n}3") }.toTypedArray(),
        )
        assertEquals(SiloForYou.ROWS_MOST, shown.size)
        assertTrue(shown.all { it.items.size >= SiloForYou.FEWEST })
    }
}
