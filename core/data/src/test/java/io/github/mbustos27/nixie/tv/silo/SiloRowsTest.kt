// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.LiveTvRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsState
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.mbustos27.nixie.tv.data.HomeProgress
import io.github.mbustos27.nixie.tv.data.HomeStart
import io.github.mbustos27.nixie.tv.data.NixieHoliday
import io.github.mbustos27.nixie.tv.data.NixieHomeSettings
import io.github.mbustos27.nixie.tv.data.NixieRowIds
import io.github.mbustos27.nixie.tv.data.NixieSeeAll
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.JellyfinOptions
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.ApiClientFactory
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * TV 1.2 (rows): Home past its two rows on a Silo profile: the watchlist row (B6), Silo's seasonal picks in Nixie's
 * holiday rows (B7), and See all on every row that holds more (F5), through Glacier's HomeRepository and Nixie's
 * HomeStart against a small Silo (HomeSilo, with the routes these reads use as the contract shapes them).
 */
class SiloRowsTest {

    private class Memory<T>(start: T) : DataStore<T> {
        override val data = MutableStateFlow(start)
        private val writing = Mutex()

        override suspend fun updateData(transform: suspend (t: T) -> T): T =
            writing.withLock { transform(data.value).also { data.value = it } }
    }

    private object NoClients : ApiClientFactory {
        override fun create(
            baseUrl: String?,
            accessToken: String?,
            clientInfo: ClientInfo,
            deviceInfo: DeviceInfo,
            httpClientOptions: HttpClientOptions,
            socketConnectionFactory: SocketConnectionFactory,
        ): ApiClient = error("no Jellyfin client on a Silo session")
    }

    private val silo = HomeSilo()
    private val folder: File = Files.createTempDirectory("nixie-silo-rows").toFile()
    private val accounts = AccountRepository(Memory(AccountState()))
    private val siloSessions = SiloSessions(accounts, SiloClientFactory(SiloClient.http(), "Living room TV")) { folder }
    private val jellyfin = Jellyfin(
        JellyfinOptions(
            context = ContextWrapper(null),
            clientInfo = ClientInfo("Nixie for TV", "test"),
            deviceInfo = DeviceInfo(id = "install", name = "Living room TV"),
            apiClientFactory = NoClients,
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )
    private val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), siloSessions)
    private val settings = SettingsRepository(Memory(SettingsState()), manager)
    private val ages = AgeFilter(manager, ParentalControl(accounts, manager))
    private val home = HomeRepository(manager, ages, LiveTvRepository(manager, settings), settings)

    @Before
    fun setUp() = runBlocking {
        SiloHome.forget()
        SiloRows.forget()
        SiloTripwire.trips.clear()
        val user = siloSessions.signIn(
            ServerInfo("srv-1", "Home Silo", silo.address, null),
            SiloTokens("access-1", "refresh-1", 28_800),
            SiloAccount("acct-1", "anna", false),
            "dev-1",
            SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true),
            null,
        )
        check(manager.open("srv-1", user.userId))
    }

    @After
    fun tearDown() {
        silo.close()
        folder.deleteRecursively()
        SiloHome.forget()
        SiloRows.forget()
        assertTrue("nothing reached Glacier's Jellyfin client: ${SiloTripwire.trips}", SiloTripwire.trips.isEmpty())
    }

    private val session get() = manager.session.value!!.silo!!

    private fun load(day: LocalDate): HomeProgress = runBlocking {
        HomeStart.rows(home, null, NixieHomeSettings(), day.atTime(20, 0)).toList().last()
    }

    private fun titles(items: List<MediaItem>) = items.map { it.title }

    // ---- what the routes answer

    /** A catalog card as Silo sends one; [watched] episodes of a show, [position] seconds into a film. */
    private fun card(
        id: String,
        title: String = id,
        type: String = "movie",
        rating: Double? = null,
        played: Boolean = false,
        position: Double? = null,
        watched: Int? = null,
    ): JsonObject = buildJsonObject {
        put("content_id", id)
        put("type", type)
        put("title", title)
        rating?.let { put("rating_tmdb", it) }
        position?.let {
            put("position_seconds", it)
            put("duration_seconds", 3600.0)
        }
        put("poster_url", "/api/v2/artwork/fake/items/$id/poster/w500.png?exp=${HomeSilo.EXP}&sig=s")
        putJsonObject("user_state") {
            put("played", played)
            watched?.let { put("watched_count", it) }
        }
    }

    private fun page(items: List<JsonObject>, next: String? = null) = 200 to buildJsonObject {
        put("items", JsonArray(items))
        putJsonObject("page") {
            put("has_more", next != null)
            next?.let { put("next_cursor", it) }
        }
    }.toString()

    private fun films(n: Int, prefix: String = "w") = (1..n).map { card("movie-tmdb-$prefix$it", "Film $prefix$it") }

    private fun themes(vararg keys: String) = 200 to buildJsonObject {
        putJsonArray("themes") {
            keys.forEach { key ->
                addJsonObject {
                    put("key", key)
                    put("name", key.replaceFirstChar { it.uppercase() })
                    put("when", "in season")
                    put("dates_editable", true)
                    putJsonArray("vibes") {
                        addJsonObject {
                            put("key", "cozy")
                            put("name", "Cozy")
                            put("title", "Cozy ${key.replaceFirstChar { it.uppercase() }} Picks")
                        }
                    }
                }
            }
        }
        put("max_custom_holidays", 3)
    }.toString()

    private fun settingsRows(vararg rows: Triple<String, String, Boolean>) = 200 to buildJsonObject {
        putJsonArray("items") {
            rows.forEach { (id, type, hidden) ->
                addJsonObject {
                    put("id", id)
                    put("section_type", type)
                    put("hidden", hidden)
                    put("title", id)
                }
            }
        }
    }.toString()

    private fun section(
        id: String,
        items: List<JsonObject>,
        titleKey: String? = null,
        title: String = "Seasonal Picks",
        hasMore: Boolean = false,
    ) = 200 to buildJsonObject {
        put("id", id)
        put("section_type", "seasonal_themed")
        put("title", title)
        titleKey?.let { put("title_key", it) }
        put("featured", false)
        put("item_limit", 100)
        put("total_count", items.size)
        put("is_custom", false)
        put("customized", false)
        put("items", JsonArray(items))
        if (hasMore) put("has_more", true)
    }.toString()

    /** Silo offering Nixie's three holidays and New Year, with the profile's Seasonal Picks rows [sections]. */
    private fun seasonalSilo(vararg sections: Pair<String, Pair<Int, String>>) {
        silo.routes["GET /api/v2/sections/seasonal-themes"] = {
            themes(
                "new_year",
                "halloween",
                "thanksgiving",
                "christmas",
            )
        }
        silo.routes["GET /api/v2/profile/sections/settings"] = {
            settingsRows(
                Triple("continue_watching", "continue_watching", false),
                *sections.map { Triple(it.first, "seasonal_themed", false) }.toTypedArray(),
            )
        }
        sections.forEach { (id, answer) -> silo.routes["GET /api/v2/home/sections/$id/items"] = { answer } }
    }

    private val december = LocalDate.of(2026, 12, 8)

    // ---- B6: the watchlist row

    @Test
    fun `the watchlist row is Silo's newest titles, one page of Home's row, with See all when Silo holds more`() {
        silo.routes["GET /api/v2/watchlist"] = { r ->
            assertEquals("${SiloRows.WATCHLIST_PAGE}", r.param("limit"))
            page(films(SiloRows.ROW_MOST), next = "c2")
        }
        val p = load(LocalDate.of(2026, 7, 1))
        val extras = p.content.nixieExtras
        assertEquals(SiloRows.ROW_MOST, extras.watchlist.size)
        assertEquals("newest first, as Silo lists them", "Film w1", extras.watchlist.first().title)
        assertTrue("See all", NixieRowIds.WATCHLIST in extras.more)
        assertEquals("one page only", 1, silo.count("GET /api/v2/watchlist"))
        assertEquals("medium", silo.requests("GET", "/api/v2/watchlist").single().param("image_size"))
        assertTrue("Home settled", p.settled && !p.failed)
    }

    @Test
    fun `a short watchlist has no See all, and books on it are left out`() {
        silo.routes["GET /api/v2/watchlist"] = { page(films(2) + card("book-1", type = "audiobook")) }
        val extras = load(LocalDate.of(2026, 7, 1)).content.nixieExtras
        assertEquals(listOf("Film w1", "Film w2"), titles(extras.watchlist))
        assertFalse(NixieRowIds.WATCHLIST in extras.more)
    }

    @Test
    fun `a Silo with no watchlist route has no row, and Home is as before`() {
        silo.movie(1, position = 600.0)
        val p = load(LocalDate.of(2026, 7, 1))
        assertEquals(listOf("Film 1"), titles(p.content.continueWatching))
        assertTrue(p.content.nixieExtras.watchlist.isEmpty())
        assertTrue(p.settled && !p.failed)
    }

    @Test
    fun `a watchlist read that fails keeps the row Home showed`() {
        silo.routes["GET /api/v2/watchlist"] = { page(films(3)) }
        val first = load(LocalDate.of(2026, 7, 1)).content
        silo.routes["GET /api/v2/watchlist"] = { HomeSilo.problem(500, "internal") }
        val again = runBlocking {
            HomeStart.rows(home, first, NixieHomeSettings(), LocalDateTime.of(2026, 7, 1, 20, 0)).toList().last()
        }
        assertEquals(listOf("Film w1", "Film w2", "Film w3"), titles(again.content.nixieExtras.watchlist))
    }

    @Test
    fun `the watchlist is read a hundred a page and three pages at most, a long one of books too`() {
        // Each page: two films, then books; Silo always says there is more.
        silo.routes["GET /api/v2/watchlist"] = { r ->
            val n = r.param("cursor")?.removePrefix("c")?.toInt() ?: 1
            val books = (1..98).map { card("book-$n-$it", type = "audiobook") }
            page(films(2, "p$n-") + books, next = "c${n + 1}")
        }
        val extras = load(LocalDate.of(2026, 7, 1)).content.nixieExtras
        val asked = silo.requests("GET", "/api/v2/watchlist")
        assertEquals("three pages, then it stops", SiloRows.WATCHLIST_PAGES_MOST, asked.size)
        assertTrue(asked.all { it.param("limit") == "${SiloRows.WATCHLIST_PAGE}" })
        assertEquals(listOf("Film p1-1", "Film p1-2", "Film p2-1", "Film p2-2"), titles(extras.watchlist).take(4))
        assertEquals(6, extras.watchlist.size)
        assertTrue("pages left unread: See all", NixieRowIds.WATCHLIST in extras.more)

        // One page of a hundred films and no more: Home shows 16, and See all the rest.
        silo.routes["GET /api/v2/watchlist"] = { page(films(SiloRows.WATCHLIST_PAGE)) }
        val again = load(LocalDate.of(2026, 7, 1)).content.nixieExtras
        assertEquals(SiloRows.ROW_MOST, again.watchlist.size)
        assertTrue(NixieRowIds.WATCHLIST in again.more)
        assertEquals(SiloRows.WATCHLIST_PAGES_MOST + 1, silo.count("GET /api/v2/watchlist"))
    }

    @Test
    fun `the top bar's Home asks for the two rows again and nothing else`() {
        silo.routes["GET /api/v2/watchlist"] = { page(films(3)) }
        seasonalSilo("s-1" to section("s-1", films(5, "x"), "home.section.seasonal.christmas.cozy"))
        val first = load(december).content
        assertEquals(1, silo.count("GET /api/v2/watchlist"))
        assertEquals(1, silo.count("GET /api/v2/sections/seasonal-themes"))

        val back = runBlocking {
            HomeStart.rows(home, first, NixieHomeSettings(), december.atTime(21, 0), topBar = false).toList().last()
        }
        assertEquals("no watchlist read", 1, silo.count("GET /api/v2/watchlist"))
        assertEquals("no seasonal read", 1, silo.count("GET /api/v2/sections/seasonal-themes"))
        assertEquals("what Home showed stays", first.nixieExtras, back.content.nixieExtras)
        assertTrue(back.settled && !back.failed)
    }

    @Test
    fun `the seasonal picks are read once a day for each profile, and screened each time`() {
        seasonalSilo("s-1" to section("s-1", films(5, "x"), "home.section.seasonal.christmas.cozy"))
        val first = load(december).content.nixieExtras.seasonal
        val again = load(december).content.nixieExtras.seasonal
        assertEquals(1, silo.count("GET /api/v2/sections/seasonal-themes"))
        assertEquals(1, silo.count("GET /api/v2/home/sections/s-1/items"))
        assertEquals(titles(first.single().items), titles(again.single().items))

        load(december.plusDays(1))
        assertEquals("a new day, read again", 2, silo.count("GET /api/v2/sections/seasonal-themes"))

        val kid = runBlocking {
            siloSessions.signIn(
                ServerInfo("srv-1", "Home Silo", silo.address, null),
                SiloTokens("access-2", "refresh-2", 28_800),
                SiloAccount("acct-1", "anna", false),
                "dev-1",
                SiloProfileInfo("p-kid", "Kid", hasPin = false, isPrimary = false),
                null,
            )
        }
        check(runBlocking { manager.open("srv-1", kid.userId) })
        load(december.plusDays(1))
        assertEquals("another profile, read for it", 3, silo.count("GET /api/v2/sections/seasonal-themes"))
    }

    @Test
    fun `a server that ignores item_limit has the same row, and the day keeps only what Silo could send`() {
        // TV 1.4 (speed): the box's fake answered all 25,000 films for item_limit=100; best rated last here
        val many = (1..1_000).map { card("movie-tmdb-r$it", "Film r$it", rating = it / 100.0) }
        seasonalSilo("s-1" to section("s-1", many, "home.section.seasonal.christmas.cozy"))
        val p = load(december).content.nixieExtras
        val row = p.seasonal.single()
        assertEquals(
            "the best rated of all it sent, as before",
            (1_000 downTo 1_000 - SiloRows.ROW_MOST + 1).map { "Film r$it" },
            titles(row.items),
        )
        assertTrue("See all", NixieRowIds.seasonal(NixieHoliday.Christmas) in p.more)
        assertEquals(SiloRows.KEPT_CARDS, SiloRows.keptCards())
    }

    // ---- B7: the seasonal rows

    @Test
    fun `outside Nixie's holiday windows nothing seasonal is asked`() {
        seasonalSilo("s-1" to section("s-1", films(5, "x"), "home.section.seasonal.christmas.cozy"))
        val p = load(LocalDate.of(2026, 7, 1))
        assertTrue(p.content.nixieExtras.seasonal.isEmpty())
        assertEquals(0, silo.count("GET /api/v2/sections/seasonal-themes"))
        assertEquals(0, silo.count("GET /api/v2/profile/sections/settings"))
    }

    @Test
    fun `Silo's row on Christmas fills Nixie's Christmas row in Nixie's order`() {
        seasonalSilo(
            "s-1" to section(
                "s-1",
                listOf(
                    card("movie-tmdb-1", "Seen It", rating = 9.0, played = true),
                    card("movie-tmdb-2", "Half Way", rating = 6.0, position = 900.0),
                    card("movie-tmdb-3", "Fresh Low", rating = 5.0),
                    card("series-tvdb-4", "Show Begun", type = "series", rating = 8.0, watched = 2),
                    card("movie-tmdb-5", "Fresh High", rating = 8.5),
                    card("movie-tmdb-6", "Fresh None"),
                ),
                titleKey = "home.section.seasonal.christmas.cozy",
            ),
        )
        val rows = load(december).content.nixieExtras.seasonal
        assertEquals(listOf(NixieHoliday.Christmas), rows.map { it.holiday })
        assertEquals(
            "not started (best rated first), started, finished",
            listOf("Fresh High", "Fresh Low", "Fresh None", "Show Begun", "Half Way", "Seen It"),
            titles(rows.single().items),
        )
        assertEquals(listOf("s-1"), rows.single().sections)
        val read = silo.requests("GET", "/api/v2/home/sections/s-1/items").single()
        assertEquals("Home's pictures", "medium", read.param("image_size"))
        assertEquals(
            "the continue_watching row is never read as a seasonal one",
            0,
            silo.count("GET /api/v2/home/sections/continue_watching/items"),
        )
    }

    @Test
    fun `a row titled by hand is placed by its title, a hidden row and another holiday are passed by`() {
        silo.routes["GET /api/v2/sections/seasonal-themes"] = { themes("christmas", "new_year") }
        silo.routes["GET /api/v2/profile/sections/settings"] = {
            settingsRows(
                Triple("hand", "seasonal_themed", false),
                Triple("hid", "seasonal_themed", true),
                Triple("ny", "seasonal_themed", false),
            )
        }
        silo.routes["GET /api/v2/home/sections/hand/items"] = {
            section(
                "hand",
                films(4, "h"),
                title = "Cozy Christmas Picks",
            )
        }
        silo.routes["GET /api/v2/home/sections/ny/items"] = {
            section("ny", films(4, "n"), "home.section.seasonal.new_year.party")
        }
        val rows = load(december).content.nixieExtras.seasonal
        assertEquals(listOf("Film h1", "Film h2", "Film h3", "Film h4"), titles(rows.single().items))
        assertEquals("a hidden row is never read", 0, silo.count("GET /api/v2/home/sections/hid/items"))
    }

    @Test
    fun `fewer than three titles, or a row out of season, make no row`() {
        seasonalSilo(
            "few" to section("few", films(2, "f"), "home.section.seasonal.christmas.cozy"),
            "off" to section("off", emptyList(), title = "Seasonal Picks"),
        )
        assertTrue(load(december).content.nixieExtras.seasonal.isEmpty())
    }

    @Test
    fun `in Thanksgiving's last week beside Christmas, Thanksgiving comes first, and only open windows show`() {
        seasonalSilo(
            "x" to section("x", films(3, "x"), "home.section.seasonal.christmas.cozy"),
            "t" to section("t", films(3, "t"), "home.section.seasonal.thanksgiving.family"),
            "h" to section("h", films(3, "o"), "home.section.seasonal.halloween.spooky"),
        )
        val rows = load(LocalDate.of(2026, 11, 24)).content.nixieExtras.seasonal
        assertEquals(listOf(NixieHoliday.Thanksgiving, NixieHoliday.Christmas), rows.map { it.holiday })
    }

    @Test
    fun `a Silo without the seasonal routes has none, and nothing else is asked`() {
        val p = load(december) // HomeSilo has no such routes: 404
        assertTrue(p.content.nixieExtras.seasonal.isEmpty())
        assertEquals(1, silo.count("GET /api/v2/sections/seasonal-themes"))
        assertEquals(0, silo.count("GET /api/v2/profile/sections/settings"))
        assertTrue(p.settled && !p.failed)
    }

    @Test
    fun `a seasonal row with more than Home shows has See all, which reads the rest in Nixie's order`() {
        val many = (1..30).map { card("movie-tmdb-m$it", "Film m$it", rating = it.toDouble()) }
        seasonalSilo("s" to section("s", many.take(20), "home.section.seasonal.christmas.cozy", hasMore = true))
        silo.routes["GET /api/v2/catalog"] = { r ->
            assertEquals("section", r.param("source"))
            assertEquals("s", r.param("section_id"))
            assertEquals("20", r.param("seek"))
            page(many.drop(20))
        }
        val row = load(december).content.nixieExtras
        assertEquals(SiloRows.ROW_MOST, row.seasonal.single().items.size)
        assertTrue(NixieRowIds.seasonal(NixieHoliday.Christmas) in row.more)
        assertEquals("best rated first", "Film m20", row.seasonal.single().items.first().title)

        val (all, cut) = runBlocking { SiloRows.allOfHoliday(session, NixieHoliday.Christmas, december) { it } }
        assertEquals(30, all.size)
        assertFalse("all of it read", cut)
        assertEquals("Film m30", all.first().title)
    }

    // ---- F5: See all on Continue watching and Up next

    @Test
    fun `Continue watching holding more than Home shows has See all, which reads past Home's`() {
        silo.separateNextUp = true // TV 1.2.1: Up next is Silo's own Next Up row (the "separate" mode)
        repeat(20) { silo.movie(it + 1, position = 60.0) }
        silo.episode(81189, 1, 3)
        silo.nextUp += "episode-tvdb-81189-1-3"
        val content = load(LocalDate.of(2026, 7, 1)).content
        assertEquals(SiloHome.CONTINUE_MOST, content.continueWatching.size)
        assertTrue("See all on Continue watching", NixieRowIds.CONTINUE in content.nixieExtras.more)
        assertFalse("none on a short Up next", NixieRowIds.UP_NEXT in content.nixieExtras.more)

        val seeAll = NixieSeeAll(manager, ages, settings)
        val all = runBlocking { seeAll.titles(NixieRowIds.CONTINUE, LocalDateTime.of(2026, 7, 1, 20, 0)) }
        assertEquals(20, all.items.size)
        assertFalse("all of it read", all.cut)
        val upNext = runBlocking { seeAll.titles(NixieRowIds.UP_NEXT, LocalDateTime.of(2026, 7, 1, 20, 0)) }
        assertEquals(listOf("Episode 3"), titles(upNext.items))
    }

    @Test
    fun `a section that says it has more past full rows gives See all without reading on`() {
        silo.separateNextUp = true // TV 1.2.1: Up next is Silo's own Next Up row (the "separate" mode)
        repeat(SiloHome.CONTINUE_MOST) { silo.movie(it + 1, position = 60.0) }
        repeat(SiloHome.NEXT_UP_MOST + 2) {
            silo.episode(9000 + it, 1, 1)
            silo.nextUp += "episode-tvdb-${9000 + it}-1-1"
        }
        silo.sectionCap = SiloHome.CONTINUE_MOST + SiloHome.NEXT_UP_MOST
        val content = load(LocalDate.of(2026, 7, 1)).content
        assertEquals(SiloHome.NEXT_UP_MOST, content.upNext.size)
        assertTrue(NixieRowIds.UP_NEXT in content.nixieExtras.more)
        assertEquals("both rows full: no page read on", 0, silo.requests("GET", "/api/v2/catalog").size)
    }

    @Test
    fun `See all of the watchlist reads it page by page`() {
        silo.routes["GET /api/v2/watchlist"] = { r ->
            when (r.param("cursor")) {
                null -> page(films(SiloRows.WATCHLIST_PAGE, "a"), next = "p2")
                else -> page(films(40, "b"))
            }
        }
        val all = runBlocking { NixieSeeAll(manager, ages, settings).titles(NixieRowIds.WATCHLIST) }
        assertEquals(SiloRows.WATCHLIST_PAGE + 40, all.items.size)
        assertFalse("all of it read", all.cut)
        assertEquals(
            listOf("${SiloRows.WATCHLIST_PAGE}", "${SiloRows.WATCHLIST_PAGE}"),
            silo.requests("GET", "/api/v2/watchlist").map { it.param("limit") },
        )
    }

    // ---- TV 1.5: the For you rows

    private fun taste(vararg rows: Triple<String, String, List<JsonObject>>) = 200 to buildJsonObject {
        putJsonArray("items") {
            rows.forEach { (key, title, cards) ->
                addJsonObject {
                    put("type", "cluster")
                    put("key", key)
                    put("title", title)
                    put("items", JsonArray(cards))
                }
            }
        }
    }.toString()

    @Test
    fun `a For you row that holds more has See all, which finds Silo's row again by its words`() {
        val route = "GET /api/v2/recommendations/for-you/rows"
        silo.routes[route] = { r ->
            val limit = r.param("limit")!!.toInt()
            taste(
                Triple("0", "Because you enjoy Drama", films(minOf(limit, 40), "d")),
                Triple("1", "Because you enjoy Crime", films(9, "c")),
            )
        }
        val extras = load(LocalDate.of(2026, 7, 1)).content.nixieExtras
        assertEquals(listOf(SiloRows.ROW_MOST, 9), extras.forYou.map { it.items.size })
        assertEquals("See all on the long row only", setOf(NixieRowIds.forYou("Because you enjoy Drama")), extras.more)

        // By now Silo lists another row first, under the first one's old key.
        silo.routes[route] = { r ->
            val limit = r.param("limit")!!.toInt()
            taste(
                Triple("0", "Because you enjoy Crime", films(9, "c")),
                Triple("1", "Because you enjoy Drama", films(minOf(limit, 40), "d")),
            )
        }
        val (id, row) = extras.forYouRows().first()
        val seeAll = NixieSeeAll(manager, ages, settings)
        val all = runBlocking { seeAll.titles(id, key = row.key, label = row.label) }
        assertEquals(40, all.items.size)
        assertTrue("the Drama row's titles", all.items.all { it.title.startsWith("Film d") })
        assertEquals(
            listOf("50", "50"),
            silo.requests("GET", "/api/v2/recommendations/for-you/rows").map { it.param("limit") },
        )

        // A row Silo dropped since is empty (the page says so), never another row's titles.
        val war = "Because you enjoy War"
        val gone = runBlocking { seeAll.titles(NixieRowIds.forYou(war), key = "0", label = war) }
        assertTrue(gone.items.isEmpty())
    }

    @Test
    fun `a title started from See all stays where it was, there and on Home`() {
        fun row(vararg started: String): Pair<Int, String> {
            val cards = films(30, "d").map { film ->
                val id = film.getValue("content_id").toString().trim('"')
                if (id in started) card(id, "Started", position = 60.0) else film
            }
            return taste(Triple("0", "Because you enjoy Drama", cards))
        }
        val route = "GET /api/v2/recommendations/for-you/rows"
        silo.routes[route] = { row() }
        val home = load(LocalDate.of(2026, 7, 1)).content.nixieExtras.forYouRows().single()
        val seeAll = NixieSeeAll(manager, ages, settings)
        fun all() = runBlocking { seeAll.titles(home.first, key = home.second.key, label = home.second.label) }.items
        val before = all().map { it.id }
        assertEquals("Home's titles come first", home.second.items.map { it.id }, before.take(SiloRows.ROW_MOST))

        silo.routes[route] = { row("movie-tmdb-d1", "movie-tmdb-d20") }
        assertEquals(before, all().map { it.id })
        assertEquals("Started", all().first().title)
        val again = load(LocalDate.of(2026, 7, 1)).content.nixieExtras.forYou.single()
        assertEquals(home.second.items.map { it.id }, again.items.map { it.id })
    }

    @Test
    fun `a row with few titles left after the watched ones still has See all`() {
        silo.routes["GET /api/v2/recommendations/for-you/rows"] = { r ->
            val limit = r.param("limit")!!.toInt()
            val cards = (1..30).map { card("movie-tmdb-p$it", "Seen $it", played = true) } + films(20, "d")
            taste(Triple("0", "Because you enjoy Drama", cards.take(limit)))
        }
        val extras = load(LocalDate.of(2026, 7, 1)).content.nixieExtras
        assertEquals(listOf(SiloRows.ROW_MOST), extras.forYou.map { it.items.size })
        assertEquals(setOf(NixieRowIds.forYou("Because you enjoy Drama")), extras.more)
    }

    @Test
    fun `a slow For you read holds back neither the watchlist nor the page`() {
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        silo.routes["GET /api/v2/watchlist"] = { page(films(3)) }
        silo.routes["GET /api/v2/recommendations/for-you/rows"] = {
            asked.countDown()
            answer.await(20, TimeUnit.SECONDS)
            taste(Triple("0", "Because you enjoy Drama", films(9, "d")))
        }
        val steps = mutableListOf<HomeProgress>()
        runBlocking {
            HomeStart.rows(home, null, NixieHomeSettings(), LocalDate.of(2026, 7, 1).atTime(20, 0)).collect {
                steps += it
                if (it.nixieRestIn && answer.count > 0) {
                    assertTrue("For you is being read", asked.await(20, TimeUnit.SECONDS))
                    answer.countDown()
                }
            }
        }
        val rest = steps.first { it.nixieRestIn }
        assertEquals("the watchlist is in first", 3, rest.content.nixieExtras.watchlist.size)
        assertTrue(rest.content.nixieExtras.forYou.isEmpty())
        assertEquals(1, steps.last().content.nixieExtras.forYou.size)
    }

    @Test
    fun `after a night the For you rows can be ranked again, and keep their places until those are shown`() {
        var now = 0L
        session.forYouPlaces = SiloForYouPlaces { now }
        val day = LocalDate.of(2026, 7, 1)
        val route = "GET /api/v2/recommendations/for-you/rows"
        fun ids() = load(day).content.nixieExtras.forYou.single().items.map { it.id }
        assertFalse("nothing ranked yet", home.nixieForYouOld())
        silo.routes[route] = { taste(Triple("0", "Because you enjoy Drama", films(9, "d"))) }
        val evening = ids()
        silo.routes[route] = { taste(Triple("0", "Because you enjoy Drama", films(9, "d").reversed())) }

        now = SiloForYouPlaces.OLD_MS - 1
        assertFalse(home.nixieForYouOld())
        now = SiloForYouPlaces.OLD_MS
        assertTrue(home.nixieForYouOld())
        assertEquals("read again, the titles keep their places", evening, ids())

        val again = runBlocking { home.nixieForYouAgain(day.atTime(8, 0)) }!!
        assertEquals(evening.reversed(), again.rows.single().items.map { it.id })
        assertEquals("not shown yet", evening, ids())
        again.shown()
        assertEquals(evening.reversed(), ids())
        assertFalse("ranked just now", home.nixieForYouOld())

        // Silo answers with no row, or not at all: nothing to show in place of the rows there are
        silo.routes[route] = { taste() }
        assertNull(runBlocking { home.nixieForYouAgain(day.atTime(8, 0)) })
        silo.routes.remove(route)
        assertNull(runBlocking { home.nixieForYouAgain(day.atTime(8, 0)) })
    }
}
