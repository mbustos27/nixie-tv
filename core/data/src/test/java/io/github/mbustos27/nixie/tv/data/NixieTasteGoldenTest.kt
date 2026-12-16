package io.github.mbustos27.nixie.tv.data

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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

/**
 * Nixie for TV 1.5 (the For you port, slice 2): the same numbers as desktop. `testing/golden/taste-cases.json` is made
 * by desktop's C# `Taste`; this checks [NixieTaste] against every case in it. The ids are small numbers, and no title,
 * server or user is named.
 */
class NixieTasteGoldenTest {
    private val doc: JsonObject = Json.parseToJsonElement(golden().readText()).jsonObject

    private fun golden(): File {
        // Gradle runs a module's tests from the module folder; the repository's testing folder is two levels up.
        val rel = "testing/golden/taste-cases.json"
        return listOf(File(rel), File("../../$rel"), File("../$rel")).firstOrNull { it.isFile }
            ?: error("Golden file not found: $rel")
    }

    private fun kind(name: String) = NixieTaste.Kind.valueOf(name)

    private val taste: NixieTaste = NixieTaste.of(
        doc["titles"]!!.jsonArray.map {
            val t = it.jsonObject
            NixieTaste.Title(
                id = t["id"]!!.jsonPrimitive.content,
                kind = kind(t["kind"]!!.jsonPrimitive.content),
                played = t["played"]!!.jsonPrimitive.boolean,
                favorite = t["favorite"]!!.jsonPrimitive.boolean,
                playCount = t["playCount"]!!.jsonPrimitive.int,
                startedWithoutFinish = t["startedWithoutFinish"]!!.jsonPrimitive.boolean,
                episodesPlayed = t["episodesPlayed"]!!.jsonPrimitive.int,
            )
        },
    )

    private fun close(
        expected: Double,
        actual: Double,
        what: String,
    ) = assertEquals(what, expected, actual, 1e-12)

    @Test
    fun theRulesAreTheSameConstants() {
        val c = doc["constants"]!!.jsonObject
        close(c["prior"]!!.jsonPrimitive.double, NixieTaste.PRIOR, "prior")
        close(c["started"]!!.jsonPrimitive.double, NixieTaste.STARTED, "started")
        close(c["showMost"]!!.jsonPrimitive.double, NixieTaste.SHOW_MOST, "showMost")
        close(c["episodesPerStep"]!!.jsonPrimitive.double, NixieTaste.EPISODES_PER_STEP, "episodesPerStep")
    }

    @Test
    fun everyTitlesWeightMatches() {
        val weights = doc["weights"]!!.jsonArray
        assertTrue(weights.isNotEmpty())
        for (w in weights) {
            val o = w.jsonObject
            val id = o["id"]!!.jsonPrimitive.content
            close(o["weight"]!!.jsonPrimitive.double, taste.weightOf(id), "weight of title $id")
        }
    }

    @Test
    fun theTotalsMatch() {
        close(doc["total"]!!.jsonPrimitive.double, taste.total, "total")
        close(doc["totalMovies"]!!.jsonPrimitive.double, taste.totalOf(NixieTaste.Kind.Movie), "movies")
        close(doc["totalSeries"]!!.jsonPrimitive.double, taste.totalOf(NixieTaste.Kind.Series), "series")
    }

    @Test
    fun everyPoolsLiftMatches() {
        val cases: JsonArray = doc["liftOf"]!!.jsonArray
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val o = c.jsonObject
            val pool = o["pool"]!!.jsonArray.map { it.jsonPrimitive.content }
            val kindName = o["kind"]
            val kind = if (kindName == null || kindName is JsonNull) null else kind(kindName.jsonPrimitive.content)
            val size = o["titlesOfKind"]!!.jsonPrimitive.int
            close(o["lift"]!!.jsonPrimitive.double, taste.liftOf(pool, kind, size), "liftOf $pool $kind $size")
        }
    }

    @Test
    fun everyLiftOfNumbersMatches() {
        val cases = doc["lift"]!!.jsonArray
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val o = c.jsonObject
            val share = if (o["nan"]!!.jsonPrimitive.boolean) Double.NaN else o["share"]!!.jsonPrimitive.double
            val hits = o["hits"]!!.jsonPrimitive.double
            val evidence = o["evidence"]!!.jsonPrimitive.double
            close(
                o["lift"]!!.jsonPrimitive.double,
                NixieTaste.lift(hits, evidence, share),
                "lift $hits $evidence $share",
            )
        }
    }

    @Test
    fun noEvidenceIsNoLift() {
        close(1.0, NixieTaste.None.liftOf(listOf("1", "2"), null, 10), "no evidence")
        assertTrue(!NixieTaste.None.any)
    }
}
