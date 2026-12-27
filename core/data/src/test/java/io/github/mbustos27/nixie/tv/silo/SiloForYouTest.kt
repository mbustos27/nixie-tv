// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.mbustos27.nixie.tv.data.NixieForYouRow
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** TV 1.5 (For you, slice 1): Silo's taste rows as Home shows them. Ids and titles are made up. */
class SiloForYouTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val today = LocalDate.of(2026, 12, 21)

    private fun card(
        id: String,
        type: String = "movie",
        more: String = "",
    ) = """{"content_id":"$id","type":"$type","title":"T$id"$more}"""

    private fun row(
        key: String?,
        title: String?,
        type: String?,
        cards: List<String>,
    ) = listOfNotNull(
        key?.let { "\"key\":\"$it\"" },
        title?.let { "\"title\":\"$it\"" },
        type?.let { "\"type\":\"$it\"" },
        "\"items\":[${cards.joinToString(",")}]",
    ).joinToString(",", "{", "}")

    private fun cards(ids: IntRange, type: String = "movie") = ids.map { card("$it", type) }

    private val mapper by lazy { SiloMapper("http://silo.test", SiloIdMap(folder.newFolder(), "srv-1")) }

    private fun rows(vararg rows: String, places: SiloForYouPlaces = SiloForYouPlaces()): List<NixieForYouRow> {
        val doc = SiloJson.parseToJsonElement("""{"items":[${rows.joinToString(",")}]}""")
            .siloAs(SiloTasteRows.serializer())
        return runBlocking { SiloForYou.rowsOf(doc, today, mapper::item, places) { it } }
    }

    private fun titles(row: NixieForYouRow) = row.items.map { it.title.removePrefix("T") }

    @Test
    fun rowsKeepSilosOrderAndWords() {
        val shown = rows(
            row("a", "Because you watched X", "cluster", cards(1..8)),
            row("b", "Slow dramas", null, cards(11..19)),
        )
        assertEquals(listOf("a", "b"), shown.map { it.key })
        assertEquals("Because you watched X", shown[0].label)
        assertEquals("no ratings: Silo's order", (1..8).map { "$it" }, titles(shown[0]))
        assertEquals(9, shown[1].items.size)
    }

    @Test
    fun aTitleShowsInTheFirstRowOnly() {
        val shown = rows(row("a", "One", "cluster", cards(1..8)), row("b", "Two", "cluster", cards(8..16)))
        assertEquals((9..16).map { "$it" }, titles(shown[1]))
    }

    @Test
    fun aRowBelowTheFewestOrWithoutWordsIsLeftOutAndGivesItsTitlesBack() {
        val shown = rows(
            row("a", "Short", "cluster", cards(1..7)),
            row("b", null, "cluster", cards(11..18)),
            row("c", "Kept", "cluster", cards(1..8)),
        )
        assertEquals(listOf("c"), shown.map { it.key })
        assertEquals(8, shown[0].items.size)
    }

    @Test
    fun onlyTitlesNotStartedCountTowardTheFewest_andStartedOnesComeLast() {
        val begun = card("1", more = ""","position_seconds":60,"duration_seconds":3600,"rating_tmdb":9.9""")
        assertEquals("seven not started", 0, rows(row("a", "One", "cluster", listOf(begun) + cards(2..8))).size)
        val shown = rows(row("a", "One", "cluster", listOf(begun) + cards(2..9)))
        assertEquals((2..9).map { "$it" } + "1", titles(shown[0]))
    }

    @Test
    fun otherRowTypesAndBooksAreLeftOut() {
        val shown = rows(
            row("a", "Not a cluster", "trending", cards(1..8)),
            row("b", "Books", "cluster", cards(11..18, "ebook")),
            row("c", "Good", "cluster", cards(21..28)),
        )
        assertEquals(listOf("c"), shown.map { it.key })
    }

    @Test
    fun aCardThatCannotBeReadIsSkipped_andTheRowsStay() {
        val bad = listOf(
            """{"type":"movie","title":"no id"}""",
            """{"content_id":"x","type":"movie","title":"odd","year":{"a":1}}""",
            "null",
            "7",
        )
        val shown = rows(
            row("a", "One", "cluster", bad + cards(1..8)),
            row("b", "Two", "cluster", cards(11..18)),
        )
        assertEquals(listOf("a", "b"), shown.map { it.key })
        assertEquals((1..8).map { "$it" }, titles(shown[0]))
    }

    @Test
    fun titlesPlayedOrMarkedNotInterestedAreLeftOut() {
        val played = card("101", more = ""","user_state":{"played":true}""")
        val finished = card("102", "series", ""","user_data":{"played":true}""")
        val refused = card("103", more = ""","user_state":{"not_interested":true}""")
        val shown = rows(row("a", "One", "cluster", listOf(played, finished, refused) + cards(1..8)))
        assertEquals((1..8).map { "$it" }, titles(shown[0]))
    }

    @Test
    fun theBestRatedComeFirst_newerOnesALittleHigher_aYearAloneIsItsFirstOfJuly() {
        fun rated(
            id: String,
            rating: Double,
            date: String,
        ) = card(id, more = ""","rating_tmdb":$rating,$date""")
        val shown = rows(
            row(
                "a",
                "One",
                "cluster",
                listOf(
                    card("none"),
                    rated("older", 8.0, "\"release_date\":\"2004-07-01\""),
                    // dated by its year alone, and so ahead of the older title of the same rating
                    rated("year", 8.0, "\"year\":2020"),
                    rated("best", 9.5, "\"release_date\":\"2010-01-01\""),
                    rated("low", 4.0, "\"release_date\":\"2024-01-01\""),
                ) + (1..4).map { rated("$it", 5.0, "\"year\":2015") },
            ),
        )
        assertEquals(listOf("best", "year", "older", "1", "2", "3", "4", "low", "none"), titles(shown[0]))
    }

    @Test
    fun oldTitlesDoNotFillARow_butOneThatSaysItIsOfOldTitles() {
        val old = (1..10).map { card("o$it", more = ""","rating_tmdb":9.0,"year":1980""") }
        val recent = (1..10).map { card("n$it", more = ""","rating_tmdb":6.0,"year":2018""") }
        val capped = titles(rows(row("a", "Crime", "cluster", old + recent))[0])
        assertEquals("three old ones in the first ten", 3, capped.take(10).count { it.startsWith("o") })
        val classics = titles(rows(row("a", "Classic crime", "cluster", old + recent))[0])
        assertEquals(10, classics.take(10).count { it.startsWith("o") })
    }

    @Test
    fun aLongRowShowsSixteenAndSaysItHoldsMore_andItsRestMayShowInALaterRow() {
        val shown = rows(
            row("a", "Long", "cluster", cards(1..20)),
            row("b", "Exactly Home's", "cluster", cards(16..32)),
        )
        assertEquals(SiloRows.ROW_MOST, shown[0].items.size)
        assertTrue("it holds more", shown[0].more)
        assertEquals("17 to 32, which the first row didn't show", SiloRows.ROW_MOST, shown[1].items.size)
        assertEquals("all of it shows", false, shown[1].more)
    }

    @Test
    fun atMostThreeRowsShow() {
        val shown = rows(*(1..6).map { n -> row("r$n", "Row $n", "cluster", cards(n * 10..n * 10 + 7)) }.toTypedArray())
        assertEquals(SiloForYou.ROWS_MOST, shown.size)
        assertTrue(shown.all { it.items.size >= SiloForYou.FEWEST })
    }

    // ---- read again in the same session

    private fun begun(id: String) = card(id, more = ""","position_seconds":60,"duration_seconds":3600""")

    @Test
    fun aTitleStartedKeepsItsPlace_goneOnesDropOut_newOnesGoToTheEnd() {
        val places = SiloForYouPlaces()
        rows(row("0", "One", "cluster", cards(1..10)), places = places)
        val best = card("99", more = ""","rating_tmdb":9.9""")
        val again = listOf(best, begun("1")) + cards(2..10).filterNot { "\"4\"" in it }
        val shown = rows(row("0", "One", "cluster", again), places = places)
        assertEquals(listOf("1", "2", "3", "5", "6", "7", "8", "9", "10", "99"), titles(shown[0]))
        assertEquals("a new session ranks anew", "99", titles(rows(row("0", "One", "cluster", again))[0]).first())
    }

    @Test
    fun aRowShownStaysWithFewerThanTheFewest_andGoesWithItsLastTitle() {
        val places = SiloForYouPlaces()
        rows(row("0", "One", "cluster", cards(1..8)), places = places)
        val shown = rows(row("0", "One", "cluster", listOf(begun("1"), card("2"))), places = places)
        assertEquals(listOf("1", "2"), titles(shown.single()))
        assertEquals(0, rows(row("0", "One", "cluster", emptyList()), places = places).size)
    }

    @Test
    fun rowsShownKeepTheirPlacesAndTitles_whenSiloListsThemInAnotherOrder() {
        val places = SiloForYouPlaces()
        val first = rows(
            row("0", "One", "cluster", cards(1..20)),
            row("1", "Two", "cluster", cards(11..30)),
            places = places,
        )
        assertEquals((17..30).map { "$it" }, titles(first[1]))
        // Silo's keys are places: they changed with the order. A title of the first row was played to the end.
        val again = rows(
            row("0", "New", "cluster", cards(41..50)),
            row("1", "Two", "cluster", cards(11..30)),
            row("2", "One", "cluster", cards(2..20)),
            places = places,
        )
        assertEquals(listOf("One", "Two", "New"), again.map { it.label })
        assertEquals("no title comes over from the second row", (2..16).map { "$it" }, titles(again[0]))
        assertEquals((17..30).map { "$it" }, titles(again[1]))
    }
}
