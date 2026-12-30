// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryQuery
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryScope
import io.github.glacier_jellyfin.androidtv.core.data.media.LibrarySort
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.mbustos27.nixie.tv.data.NixieHoliday
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The Collections page's Made by Nixie tab on Silo ([SiloMade]): what it lists, in which order, and what it asks. */
class SiloMadeTest {
    private val fake = FakeSiloCatalog()
    private val silo = object : SiloCatalogReader by fake {
        override suspend fun holiday(holiday: NixieHoliday, today: LocalDate) =
            if (holiday == NixieHoliday.Christmas) picks.map(::item) else emptyList()
    }
    private var picks = emptyList<FakeSiloCatalog.Title>()
    private var now = Instant.parse("2026-06-10T12:00:00Z")
    private val browse = SiloBrowse()
    private val tab = LibraryQuery.nixieCollections().copy(scope = LibraryScope.NixieMade)
    private val history = mutableListOf<Pair<FakeSiloCatalog.Title, Instant>>()

    @Before
    fun setUp() {
        fake.unsigned = true
        SiloMade.forget()
        SiloMade.now = { now.toEpochMilli() }
        fake.routes["GET /api/v2/history"] = {
            list(
                history.map { (t, at) ->
                    val watch = buildJsonObject { put("watched_at", at.toString()) }
                    JsonObject(fake.card(t) + ("watch" to watch))
                },
            )
        }
    }

    @After
    fun tearDown() {
        fake.close()
        SiloMade.forget()
        SiloBrowse.forgetAll()
    }

    private fun list(items: List<JsonElement>) = buildJsonObject { put("items", JsonArray(items)) }

    private fun item(t: FakeSiloCatalog.Title) = fake.mapper.item(fake.card(t).siloAs(SiloCard.serializer()))

    private fun film(
        n: Int,
        title: String = "Film $n",
        rating: Double = 6.0,
        runtime: Int = 120,
        genres: List<String> = emptyList(),
        year: Int = 2000,
        watched: Boolean = false,
        critics: Int? = null,
        country: String? = null,
    ) = FakeSiloCatalog.Title(
        "movie-tmdb-$n",
        title,
        genres = genres,
        year = year,
        watched = watched,
        tmdb = rating,
        critics = critics,
        runtime = runtime,
        country = country,
    )

    private fun show(
        n: Int,
        seen: Int,
        left: Int,
    ) = FakeSiloCatalog.Title("series-tvdb-$n", "Show $n", type = "series", episodes = seen to left)

    private fun likes(of: FakeSiloCatalog.Title, vararg titles: FakeSiloCatalog.Title) {
        fake.titles += of
        fake.routes["GET /api/v2/recommendations/similar/${of.id}"] = { list(titles.map(fake::card)) }
        fake.routes["GET /api/v2/catalog/items/${of.id}"] = { fake.card(of) }
    }

    private fun made(): List<MediaItem> = runBlocking { browse.page(silo, tab, 0, 70, null).items }

    private fun titles(tile: MediaItem): List<String> = runBlocking {
        val native = fake.mapper.ids.toNative(tile.id, SiloIdKind.Collection)!!
        SiloMade.members(silo, native) { it }!!.map { it.title }
    }

    private fun tile(name: String) = made().single { it.title == name }

    @Test
    fun `acclaimed and under 90 minutes hold only what isn't watched, best first`() {
        fake.titles += film(1, "Seen", 9.5, watched = true, critics = 90)
        fake.titles += film(2, "Good", 8.0, critics = 80)
        fake.titles += film(3, "Best", 9.0, critics = 95)
        fake.titles += film(4, "Fine", 7.5, critics = 70)
        fake.titles += film(5, "A handful of votes", 10.0)
        fake.titles += film(6, "Below", 7.4, critics = 99)
        assertEquals(listOf("Best", "Good", "Fine"), titles(tile("acclaimed")))
        assertTrue("three short films make the collection", made().none { it.title == "short" })

        SiloMade.forget()
        SiloMade.now = { now.toEpochMilli() }
        fake.titles += film(7, "Ninety", runtime = 90)
        fake.titles += film(8, "Eighty nine", 7.0, runtime = 89, critics = 50)
        fake.titles += film(9, "An hour", 6.0, runtime = 60, critics = 50)
        fake.titles += film(10, "A short", runtime = 59)
        fake.titles += film(11, "No votes to speak of", 8.0, runtime = 80)
        assertEquals(listOf("Eighty nine", "No votes to speak of", "An hour"), titles(tile("short")))
    }

    @Test
    fun `a server with no critics' scores goes by the titles' tags`() {
        val tags = List(SiloMade.TAGS_BACKING) { "tag $it" }
        repeat(3) { fake.titles += film(it, "Tagged $it", 8.0 + it / 10.0).copy(keywords = tags) }
        fake.titles += film(9, "Untagged", 9.9)
        assertEquals(listOf("Tagged 2", "Tagged 1", "Tagged 0"), titles(tile("acclaimed")))
    }

    @Test
    fun `unfinished series were left for a month, with episodes to go`() {
        val old = now.minus(31, ChronoUnit.DAYS)
        history += show(1, 5, 5) to old
        history += show(2, 5, 5) to now.minus(29, ChronoUnit.DAYS)
        history += show(3, 2, 8) to old
        history += show(4, 9, 1) to old
        history += show(5, 12, 0) to old
        assertEquals(listOf("Show 1"), titles(tile("unfinished")))
    }

    @Test
    fun `more like starts from what was watched last and leaves out what was watched`() {
        val anchor = film(1, "Anchor", watched = true)
        val seen = film(2, "Seen", watched = true)
        likes(anchor, seen, *Array(5) { film(10 + it) })
        val thin = film(3, "Thin", watched = true)
        likes(thin, *Array(4) { film(20 + it) })
        history += thin to now
        history += anchor to now.minusSeconds(60)
        assertEquals(List(5) { "Film ${10 + it}" }, titles(tile("like Anchor")))
        assertTrue(made().none { it.title == "like Thin" })
    }

    @Test
    fun `next in is the unwatched rest of a box set, once for two films of it`() {
        val films = listOf(film(1, "One", watched = true), film(2, "Two", watched = true), film(3, "Three"))
        val set = """{"box_set":{"id":"9","title":"Saga Collection","items":${films.map(fake::card)}}}"""
        films.take(2).forEach { f ->
            fake.routes["GET /api/v2/catalog/items/${f.id}/box-set"] = { FakeSiloCatalog.parse(set) }
            history += f to now
        }
        assertEquals(listOf("next Saga"), made().map { it.title }.filter { it.startsWith("next") })
        assertEquals(listOf("Three"), titles(tile("next Saga")))
    }

    @Test
    fun `a category follows the profile's taste and needs eight titles`() {
        repeat(8) { fake.titles += film(100 + it, genres = listOf("Horror"), country = "JP") }
        repeat(7) { fake.titles += film(200 + it, genres = listOf("War", "Comedy")) }
        fake.titles += film(300, "Not Japanese", genres = listOf("Horror"), country = "US")
        fake.titles += film(301, "Drawn", genres = listOf("Horror", "Animation"), country = "JP")
        history += film(1, genres = listOf("Horror"), watched = true) to now
        val made = made().map { it.title }
        assertTrue("$made", "category horror_japan" in made)
        assertFalse("$made", "category war_comedies" in made)
        assertEquals(List(8) { "Film ${100 + it}" }, titles(tile("category horror_japan")).sorted())
        assertEquals("horror", SiloMade.ranked(listOf(horror()), 202624).first().family)
        assertTrue(
            "another week, another order",
            SiloMade.ranked(emptyList(), 202624).map { it.id } != SiloMade.ranked(emptyList(), 202625).map { it.id },
        )
    }

    private fun horror() = SiloCard("movie-tmdb-1", type = "movie", genres = listOf("Horror"))

    @Test
    fun `a holiday's picks show only in its season`() {
        picks = List(3) { film(it) }
        assertTrue(made().none { it.title.startsWith("season") })
        now = Instant.parse("2026-12-10T12:00:00Z")
        assertEquals(3, titles(tile("season christmas")).size)
    }

    @Test
    fun `the lineup keeps its own order for the day whatever the page's sort`() {
        repeat(3) { fake.titles += film(it, rating = 8.0, runtime = 80, critics = 90).copy() }
        history += show(1, 5, 5) to now.minus(40, ChronoUnit.DAYS)
        history += film(50) to now
        val first = made()
        assertEquals(listOf("acclaimed", "short", "unfinished"), first.map { it.title })
        val asked = fake.seen.size
        val sorted = tab.copy(sort = LibrarySort.Title, descending = true, unwatchedOnly = true, favoritesOnly = true)
        val again = runBlocking { browse.page(silo, sorted, 0, 70, null) }
        assertEquals(first.map { it.id }, again.items.map { it.id })
        assertEquals(3, again.total)
        assertEquals("nothing asked again the same day", asked, fake.seen.size)
        now = now.plus(1, ChronoUnit.DAYS)
        made()
        assertTrue("made anew the next day", fake.seen.size > asked)
        assertFalse(tab.railed || tab.filterable || tab.grouped)
        assertTrue(first.all { it.kind == ItemKind.Collection && SiloMade.isMade(it.id) })
    }

    @Test
    fun `a title watched since keeps its place, marked watched`() {
        repeat(3) { fake.titles += film(it, rating = 9.0 - it / 10.0, critics = 90) }
        answersTitles()
        val tile = tile("acclaimed")
        fake.titles[1] = fake.titles[1].copy(watched = true)
        val native = fake.mapper.ids.toNative(tile.id, SiloIdKind.Collection)!!
        val now = runBlocking { SiloMade.members(silo, native) { it }!! }
        assertEquals(listOf("Film 0" to false, "Film 1" to true), now.map { it.title to it.played }.take(2))
    }

    private fun open(tile: MediaItem): List<MediaItem> = runBlocking {
        SiloMade.members(silo, fake.mapper.ids.toNative(tile.id, SiloIdKind.Collection)!!) { it }!!
    }

    private fun answersTitles() = fake.titles.forEach { t ->
        fake.routes["GET /api/v2/catalog/items/${t.id}"] = { fake.card(fake.titles.first { it.id == t.id }) }
    }

    @Test
    fun `a film started since shows its progress, one the server no longer has goes`() {
        repeat(4) { fake.titles += film(it, rating = 9.0 - it / 10.0, critics = 90) }
        answersTitles()
        val tile = tile("acclaimed")
        val started = fake.card(fake.titles[1])
        val state = JsonObject(started["user_state"]!!.jsonObject + mapOf("played" to JsonPrimitive(false)))
        val progress = mapOf("position_seconds" to JsonPrimitive(600), "duration_seconds" to JsonPrimitive(6000))
        val answer = JsonObject(started + progress + ("user_state" to state))
        fake.routes["GET /api/v2/catalog/items/movie-tmdb-1"] = { answer }
        fake.routes["GET /api/v2/catalog/items/movie-tmdb-2"] = { throw SiloError(SiloFailure.Other, 404, null) }
        fake.titles.removeAll { it.id == "movie-tmdb-1" || it.id == "movie-tmdb-2" } // out of the list
        val now = open(tile)
        assertEquals(listOf("Film 0", "Film 1", "Film 3"), now.map { it.title })
        assertFalse(now[1].played)
        assertEquals(0.1f, now[1].progress!!, 0.001f)
    }

    @Test
    fun `pictures that run out don't make the lineup again, only the tiles' titles are read`() {
        fake.unsigned = false
        fake.posterSignature = { "exp=${now.epochSecond + 600}&sig=x" } // ten minutes
        repeat(3) { fake.titles += film(it, rating = 8.0, runtime = 80, critics = 90) }
        answersTitles()
        val first = made()
        val making = fake.seen.size
        assertTrue("a making is bounded: $making", making <= 45)
        repeat(3) { made() }
        assertEquals("nothing asked while the pictures are good", making, fake.seen.size)
        now = now.plusSeconds(1200)
        val later = made()
        assertEquals(first.map { it.id }, later.map { it.id })
        assertEquals("one title for each tile", later.size, fake.seen.size - making)
        assertTrue(later.all { "exp=${now.epochSecond + 600}" in it.posterUrl!! })
        made()
        assertEquals(later.size, fake.seen.size - making)

        // signatures that are over before they are read: every five minutes at most
        fake.posterSignature = { "exp=1&sig=x" }
        now = now.plusSeconds(1200)
        made()
        val asked = fake.seen.size
        repeat(3) { made() }
        assertEquals(asked, fake.seen.size)
    }

    @Test
    fun `leaving while it is made keeps what was read`() {
        repeat(3) { fake.titles += film(it, rating = 8.0, critics = 90) }
        val reading = CountDownLatch(1)
        val go = CountDownLatch(1)
        val answer = fake.routes.getValue("GET /api/v2/history")
        fake.routes["GET /api/v2/history"] = { seen ->
            reading.countDown()
            go.await(10, TimeUnit.SECONDS)
            answer(seen)
        }
        runBlocking {
            val left = launch(Dispatchers.IO) { browse.page(silo, tab, 0, 70, null) }
            reading.await(10, TimeUnit.SECONDS)
            left.cancelAndJoin()
        }
        go.countDown()
        assertEquals(listOf("acclaimed"), made().map { it.title })
        assertEquals("one making", 1, fake.count("/api/v2/history"))
    }

    @Test
    fun `a lineup made while the age limit was lifted isn't kept for the profile with the limit`() {
        repeat(4) { fake.titles += film(it, rating = 8.0, critics = 90).copy(rating = if (it == 0) "R" else "G") }
        var limited = true
        browse.age = object : SiloAgeLimit {
            override suspend fun hidden() = if (limited) SiloAgeLimit.Hidden(13, blockUnrated = false) else null

            override suspend fun screen(items: List<MediaItem>) =
                if (limited) items.filter { it.officialRating != "R" } else items
        }
        val reading = CountDownLatch(1)
        val go = CountDownLatch(1)
        val answer = fake.routes.getValue("GET /api/v2/history")
        fake.routes["GET /api/v2/history"] = { seen ->
            reading.countDown()
            go.await(10, TimeUnit.SECONDS)
            answer(seen)
        }
        runBlocking {
            val left = launch(Dispatchers.IO) { browse.page(silo, tab, 0, 70, null) }
            reading.await(10, TimeUnit.SECONDS)
            left.cancelAndJoin()
        }
        limited = false // another profile, with no limit, while the first one's collections are still being made
        go.countDown()
        runBlocking { SiloMade.settle() }
        limited = true
        assertEquals(3, tile("acclaimed").childCount)
    }

    /** An age limit a test turns on and off: with it, no R film. */
    private inner class Switched(@Volatile var on: Boolean) : SiloAgeLimit {
        override suspend fun hidden() = if (on) SiloAgeLimit.Hidden(13, blockUnrated = false) else null

        override suspend fun screen(items: List<MediaItem>) =
            if (on) items.filter { it.officialRating != "R" } else items
    }

    @Test
    fun `TV 1_5_4 - reads that fail while the age limit changes make the lineup again, not a failure`() {
        repeat(4) { fake.titles += film(it, rating = 8.0, critics = 90).copy(rating = if (it == 0) "R" else "G") }
        val limit = Switched(on = true).also { browse.age = it }
        fake.routes["GET /api/v2/catalog"] = { _ ->
            if (fake.count("/api/v2/history") == 1) {
                limit.on = false
                throw SiloError(SiloFailure.Busy, 503, null)
            }
            null
        }
        assertEquals(4, tile("acclaimed").childCount)
        assertEquals("made twice", 2, fake.count("/api/v2/history"))
    }

    @Test
    fun `TV 1_5_4 - a page already waiting while the age limit changes gets the lineup of the limit now`() {
        repeat(4) { fake.titles += film(it, rating = 8.0, critics = 90).copy(rating = if (it == 0) "R" else "G") }
        val limit = Switched(on = false).also { browse.age = it }
        val reading = CountDownLatch(1)
        val go = CountDownLatch(1)
        val answer = fake.routes.getValue("GET /api/v2/history")
        fake.routes["GET /api/v2/history"] = { seen ->
            reading.countDown()
            go.await(10, TimeUnit.SECONDS)
            answer(seen)
        }
        val tiles = runBlocking {
            val waiting = async(Dispatchers.IO) { browse.page(silo, tab, 0, 70, null).items }
            reading.await(10, TimeUnit.SECONDS)
            limit.on = true
            go.countDown()
            waiting.await()
        }
        assertEquals(3, tiles.single { it.title == "acclaimed" }.childCount)
    }

    @Test
    fun `everything unread is a failure, a smaller history page is taken`() {
        repeat(3) { fake.titles += film(it, rating = 8.0, critics = 90) }
        fake.routes["GET /api/v2/catalog"] = { throw SiloError(SiloFailure.Other, 503, null) }
        assertThrows(SiloError::class.java) { made() }
        fake.routes.remove("GET /api/v2/catalog")
        history += show(1, 5, 5) to now.minus(40, ChronoUnit.DAYS)
        val answer = fake.routes.getValue("GET /api/v2/history")
        fake.routes["GET /api/v2/history"] = { seen ->
            if (seen.query["limit"] == "200") throw SiloError(SiloFailure.Other, 422, null)
            answer(seen)
        }
        assertEquals("asked again at once", listOf("acclaimed", "unfinished"), made().map { it.title })
    }

    @Test
    fun `a title over the age limit names no collection, one given twice shows once`() {
        val over = film(1, "Over", watched = true).copy(rating = "R")
        val under = film(2, "Under", watched = true).copy(rating = "G")
        val five = Array(5) { film(10 + it) }
        likes(over, *five)
        likes(under, *five, five[0])
        history += over to now
        history += under to now.minusSeconds(60)
        browse.age = object : SiloAgeLimit {
            override suspend fun hidden() = SiloAgeLimit.Hidden(13, blockUnrated = false)

            override suspend fun screen(items: List<MediaItem>) = items.filter { it.officialRating != "R" }
        }
        val tile = made().single { it.title.startsWith("like") }
        assertEquals("like Under" to 5, tile.title to tile.childCount)
        assertEquals(5, open(tile).size)
    }

    @Test
    fun `it opens by its id after a restart`() {
        val anchor = film(1, "Anchor", watched = true)
        likes(anchor, *Array(5) { film(10 + it) })
        history += anchor to now
        val tile = tile("like Anchor")
        val native = fake.mapper.ids.toNative(tile.id, SiloIdKind.Collection)!!
        SiloMade.forget()
        val page = runBlocking { SiloMade.card(silo, native)!! }
        assertEquals(tile.id to "like Anchor", page.id to page.title)
        assertTrue(SiloMade.isMade(page.id))
        assertEquals(5, titles(page).size)
        assertNull(runBlocking { SiloMade.card(silo, "boxset:9") })
    }

    @Test
    fun `a collection the server refuses is left out alone, a history that fails fails the tab`() {
        repeat(3) { fake.titles += film(it, rating = 8.0, runtime = 80, critics = 90) }
        fake.routes["GET /api/v2/catalog"] = { seen ->
            if ("runtime" in seen.query.getValue("groups")) throw SiloError(SiloFailure.Other, 422, null)
            null
        }
        assertEquals(listOf("acclaimed"), made().map { it.title })
        SiloMade.forget()
        fake.routes["GET /api/v2/history"] = { throw SiloError(SiloFailure.Other, 500, null) }
        assertThrows(SiloError::class.java) { made() }
    }

    @Test
    fun `the age limit's titles don't count or show`() {
        repeat(4) { fake.titles += film(it, rating = 8.0, critics = 90).copy(rating = if (it == 0) "R" else "G") }
        browse.age = object : SiloAgeLimit {
            override suspend fun hidden() = SiloAgeLimit.Hidden(13, blockUnrated = false)

            override suspend fun screen(items: List<MediaItem>) = items.filter { it.officialRating != "R" }
        }
        assertEquals(3, tile("acclaimed").childCount)
        fake.titles.removeAt(1)
        SiloMade.forget()
        assertTrue(made().none { it.title == "acclaimed" })
    }
}
