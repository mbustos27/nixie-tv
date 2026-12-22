// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data

import java.io.File
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Nixie for TV 1.5: the same numbers and order as desktop's C# `Recency` (`testing/golden/recency-cases.json`). */
class NixieRecencyGoldenTest {
    private val doc: JsonObject = Json.parseToJsonElement(golden().readText()).jsonObject

    private fun golden(): File {
        val rel = "testing/golden/recency-cases.json"
        return listOf(File(rel), File("../../$rel"), File("../$rel")).firstOrNull { it.isFile }
            ?: error("Golden file not found: $rel")
    }

    private fun cases(name: String) = doc[name]!!.jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty()) }

    private fun JsonObject.number(name: String) = this[name]!!.jsonPrimitive.double

    private fun JsonObject.text(name: String) = this[name]!!.jsonPrimitive.content

    private fun JsonObject.day(name: String): LocalDate? =
        this[name]!!.let { if (it is JsonNull) null else LocalDate.parse(it.jsonPrimitive.content) }

    @Test
    fun theRulesAreTheSameConstants() {
        val c = doc["constants"]!!.jsonObject
        assertEquals(c.number("halfLifeYears"), NixieRecency.HALF_LIFE_YEARS, 0.0)
        assertEquals(c.number("floor"), NixieRecency.FLOOR, 0.0)
        assertEquals(c["oldYears"]!!.jsonPrimitive.int, NixieRecency.OLD_YEARS)
        assertEquals(c.number("oldShare"), NixieRecency.OLD_SHARE, 0.0)
    }

    @Test
    fun everyDaysWeightAndAgeMatch() {
        for (c in cases("days")) {
            val released = c.day("released")
            val today = c.day("today")!!
            assertEquals("weight $released $today", c.number("weight"), NixieRecency.weight(released, today), 1e-12)
            assertEquals("old $released $today", c["old"]!!.jsonPrimitive.boolean, NixieRecency.isOld(released, today))
        }
    }

    @Test
    fun everyRankingMatches() {
        for (c in cases("ranking")) {
            val isNew = c["isNew"]!!.jsonPrimitive.boolean
            assertEquals("new $c", isNew, NixieRecency.isNew(c.day("released"), c.day("today")!!))
            val made = NixieRecency.ranking(c.number("q"), c.number("mean"), c.day("released"), c.day("today")!!)
            assertEquals("ranking $c", c.number("ranking"), made, 1e-12)
        }
    }

    @Test
    fun everyCappedRowMatches() {
        for (c in cases("cap")) {
            val titles = c["titles"]!!.jsonArray.map { it.jsonPrimitive.content }
            val made = c["made"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertEquals("cap $titles", made, NixieRecency.capOld(titles) { it.startsWith("o") })
        }
    }

    @Test
    fun everyClassicsTitleMatches() {
        for (c in cases("classics")) {
            val title = c.text("title")
            assertEquals(title, c["classics"]!!.jsonPrimitive.boolean, NixieRecency.isClassicsRow(title))
        }
    }

    @Test
    fun aYearAloneIsTheFirstOfJuly() {
        assertEquals(LocalDate.of(2004, 3, 9), NixieRecency.releaseOf("2004-03-09T00:00:00Z", 2005))
        assertEquals(LocalDate.of(2005, 7, 1), NixieRecency.releaseOf(null, 2005))
        assertEquals("a date that isn't one", LocalDate.of(2005, 7, 1), NixieRecency.releaseOf("soon", 2005))
        assertEquals(null, NixieRecency.releaseOf(null, null))
        assertEquals(null, NixieRecency.releaseOf(null, 0))
    }
}
