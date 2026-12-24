// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * TV 1.1 (B): a small Silo on 127.0.0.1 with Home's and the user data's routes as the contract and the QA server have
 * them, over a little model of one profile's titles: the Continue watching section (`in_progress` cards newest first,
 * then [nextUp]), `item_limit` and `has_more`, the catalog's `source=section` pages, a title's page, the progress
 * list, favourites, watched marks (a show or season marks its episodes), a resume point's removal (which Silo dates
 * now, as it does) and `sync/progress`. Any bearer is taken. Every request is kept in [seen] with its query and body.
 * TV 1.2 (B8): home dismissals as the contract has them (`HomeDismissal`: no other members; `progress_updated_at` for
 * Continue watching, `series_id` for Up next): an episode's hides its whole show from both rows ([hiddenShows]), its
 * DELETE shows it again.
 */
class HomeSilo : AutoCloseable {
    data class Req(
        val method: String,
        val path: String,
        val query: String?,
        val body: String,
    ) {
        val line get() = "$method $path" + (query?.let { "?$it" } ?: "")

        fun param(name: String): String? = query?.split('&')?.map { it.split('=', limit = 2) }
            ?.firstOrNull { it[0] == name }?.getOrNull(1)?.let { URLDecoder.decode(it, "UTF-8") }
    }

    /** A film or episode of the profile, and what it is at. */
    class Title(
        val id: String,
        val type: String,
        val title: String,
        val seriesId: String? = null,
        val seasonId: String? = null,
        val episode: Int? = null,
        var position: Double = 0.0,
        var played: Boolean = false,
        var favorite: Boolean = false,
        var updated: Int = 0,
        var releaseDate: String? = null,
        var rating: String? = null,
        /** A show's next episode (its page's `play_content_id`). */
        var playContentId: String? = null,
        /** When it was finished, for the progress list (else its last change). */
        var finishedAt: String? = null,
    )

    val seen: MutableList<Req> = CopyOnWriteArrayList()
    val titles = LinkedHashMap<String, Title>()

    /**
     * The next episodes Silo lists after the titles under way, each a `next_up` card (one with a resume point too: it
     * is sent once, as `next_up`).
     */
    val nextUp = mutableListOf<String>()

    /** Overrides by "METHOD /path" (the query left out): status and body; null falls back to the model. */
    val routes = mutableMapOf<String, (Req) -> Pair<Int, String>?>()

    @Volatile var sectionId = "cw-1"

    @Volatile var refuseItemLimit = false

    @Volatile var noHome = false

    /** The profile's home has no Continue watching section. */
    @Volatile var noContinueSection = false

    /**
     * The section's own item_limit (a setting on the server or the profile; null: the QA server's 100). TV 1.2 (checks):
     * as the QA server answers it (2026-12-08), it caps the cards and `total_count`, and a section cut by it says no
     * `has_more`; the catalog's `source=section` pages go past it.
     */
    @Volatile var sectionCap: Int? = null

    /** TV 1.2 (B8): the shows the profile hid from Home's rows (home dismissals), by their content id. */
    val hiddenShows: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * TV 1.2.1: the profile's Next Up mode is "separate": [nextUp]'s cards are Silo's own Next Up row ([NEXT_UP_ID],
     * `section_type` next_up), not in Continue Watching. Off: Silo's default, "combined".
     */
    @Volatile var separateNextUp = false

    /** TV 1.2.1: the sections carry no `title_key` (an older Silo). */
    @Volatile var noTitleKeys = false

    /** The sections' cards carry no `item_source` (an older Silo). */
    @Volatile var noItemSource = false

    /** TV 1.2.1: a Continue Listening row (a `continue_watching` section too, an audiobook under way) listed first. */
    @Volatile var listeningFirst = false

    /**
     * TV 1.2.1: Continue Watching's cards in this order (content ids), as Silo mixes titles under way and next episodes
     * by activity; empty: the titles under way, then [nextUp].
     */
    val order = mutableListOf<String>()

    private var stamp = 100

    fun add(title: Title) = title.also { titles[it.id] = it }

    fun movie(n: Int, position: Double = 0.0) = add(
        Title(
            "movie-tmdb-$n",
            "movie",
            "Film $n",
            position = position,
            updated = ++stamp,
            releaseDate = "2020-01-01",
        ),
    )

    fun show(n: Int) = add(Title("series-tvdb-$n", "series", "Show $n", updated = ++stamp))

    fun episode(
        show: Int,
        season: Int,
        number: Int,
        position: Double = 0.0,
    ) = add(
        Title(
            "episode-tvdb-$show-$season-$number",
            "episode",
            "Episode $number",
            seriesId = "series-tvdb-$show",
            seasonId = "season-tvdb-$show-$season",
            episode = number,
            position = position,
            updated = ++stamp,
        ),
    )

    fun count(line: String): Int = seen.count { "${it.method} ${it.path}" == line }

    fun requests(method: String, prefix: String) = seen.filter { it.method == method && it.path.startsWith(prefix) }

    private val pool = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = pool
        createContext("/") { answer(it) }
        start()
    }

    val address: String get() = "http://127.0.0.1:${server.address.port}"

    private fun answer(x: HttpExchange) {
        val req = Req(
            x.requestMethod,
            x.requestURI.rawPath,
            x.requestURI.rawQuery,
            x.requestBody.readBytes().decodeToString(),
        )
        seen += req
        val (status, body) = routes["${req.method} ${req.path}"]?.invoke(req) ?: synchronized(this) { model(req) }
        val bytes = body.toByteArray()
        x.responseHeaders.add("Content-Type", if (status >= 400) "application/problem+json" else "application/json")
        x.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) x.responseBody.use { it.write(bytes) } else x.close()
    }

    @Suppress("CyclomaticComplexMethod", "ReturnCount", "LongMethod") // the routes, in one place
    private fun model(r: Req): Pair<Int, String> {
        val p = r.path.removePrefix("/api/v2")
        val parts = p.split('/').filter { it.isNotEmpty() }.map { URLDecoder.decode(it, "UTF-8") }
        return when {
            r.method == "GET" && p == "/home/sections" -> when {
                noHome -> problem(404, "not_found")

                refuseItemLimit && r.param("item_limit") != null -> problem(422, "unknown_parameter")

                else -> 200 to buildJsonObject {
                    putJsonArray("sections") {
                        // TV 1.2.1: each listed with its first card (item_limit=1), as Silo lists them
                        if (listeningFirst) head(LISTENING_ID, "continue_watching", "home.section.continueListening")
                        addJsonObject {
                            put("id", "recent-1")
                            put("section_type", "recently_added")
                            putJsonArray("items") {}
                        }
                        if (!noContinueSection) head(sectionId, "continue_watching", "home.section.continueWatching")
                        if (separateNextUp) head(NEXT_UP_ID, "next_up", "home.section.nextUp")
                    }
                }.toString()
            }

            r.method == "GET" && parts.size == 4 && parts[0] == "home" && parts[3] == "items" -> when {
                !listed(parts[2]) -> problem(404, "not_found")
                refuseItemLimit && r.param("item_limit") != null -> problem(422, "unknown_parameter")
                else -> section(parts[2], r.param("item_limit")?.toInt())
            }

            r.method == "GET" && p == "/catalog" && r.param("source") == "section" -> sectionPage(r)

            r.method == "GET" && p == "/catalog" && r.param("source") == "favorites" ->
                page(titles.values.filter { it.favorite }.map { card(it, null) })

            r.method == "GET" && p == "/catalog" -> page(
                titles.values.filter { it.type == "movie" }.map { card(it, null) },
            )

            r.method == "GET" && parts.size == 4 && parts[1] == "series" && parts[3] == "seasons" ->
                page(seasonsOf(parts[2]))

            r.method == "GET" && parts.size == 4 && parts[1] == "items" && parts[3] == "episodes" ->
                page(titles.values.filter { it.seasonId == parts[2] }.map(::episodeOf))

            r.method == "GET" && parts.size == 3 && parts[1] == "items" ->
                titles[parts[2]]?.let { 200 to card(it, null, page = true).toString() } ?: problem(404, "not_found")

            r.method == "GET" && p == "/progress" -> 200 to buildJsonObject {
                val done = r.param("status") == "completed"
                putJsonArray("items") {
                    (if (done) finished() else underWay()).forEach {
                        addJsonObject {
                            put("media_item_id", it.id)
                            put("position_seconds", it.position)
                            put("duration_seconds", DURATION)
                            put("completed", done)
                            put("updated_at", it.finishedAt ?: time(it.updated))
                        }
                    }
                }
                putJsonObject("page") { put("has_more", false) }
            }.toString()

            r.method == "GET" && p == "/profiles" -> 200 to buildJsonObject {
                putJsonArray("items") {
                    addJsonObject {
                        put("id", "p-main")
                        put("name", "Anna")
                        put("has_pin", false)
                        put("is_primary", true)
                    }
                }
            }.toString()

            r.method == "GET" && p == "/user/libraries" ->
                200 to """{"items":[""" +
                    """{"id":"11","name":"[HUB] Films","type":"movies","sort_order":0},""" +
                    """{"id":"12","name":"Shows","type":"series","sort_order":1},""" +
                    """{"id":"13","name":"Music","type":"music","sort_order":2}]}"""

            r.method == "DELETE" && parts.size == 3 && parts[0] == "progress" && parts[2] == "position" -> {
                val t = titles[parts[1]] ?: return problem(404, "not_found")
                if (t.position > 0) {
                    t.position = 0.0
                    t.updated = ++stamp // Silo dates the removal now
                }
                204 to ""
            }

            r.method == "POST" && p == "/sync/progress" -> sync(r)

            parts.size == 2 && parts[0] == "favorites" -> {
                val t = titles[parts[1]] ?: return problem(404, "not_found")
                t.favorite = r.method == "PUT"
                204 to ""
            }

            parts.size == 2 && parts[0] == "watched" -> {
                val id = parts[1]
                val marked = titles.values.filter { it.id == id || it.seriesId == id || it.seasonId == id }
                if (marked.isEmpty()) return problem(404, "not_found")
                marked.forEach {
                    it.played = r.method == "POST"
                    it.position = 0.0
                    it.updated = ++stamp
                }
                204 to ""
            }

            parts.size == 4 && parts[0] == "home" && parts[1] == "dismissals" -> dismissal(r, parts[2], parts[3])

            else -> problem(404, "not_found")
        }
    }

    private fun underWay() = titles.values.filter { it.position > 0 }.sortedByDescending { it.updated }

    private fun finished() = titles.values.filter { it.played && it.position <= 0 && it.type != "series" }
        .sortedByDescending { it.finishedAt ?: time(it.updated) }

    // Continue Watching's cards: under way, then (combined) the next episodes, or as [order] mixes them
    private fun cards(): List<JsonObject> {
        val all = underWay().filter { shown(it) && it.id !in nextUp }.map { card(it, "in_progress") } +
            if (separateNextUp) emptyList() else nextUpCards()
        if (order.isEmpty()) return all
        return order.mapNotNull { id -> all.firstOrNull { it["content_id"]?.jsonPrimitive?.content == id } }
    }

    private fun nextUpCards() = nextUp.mapNotNull { titles[it] }.filter(::shown).map { card(it, "next_up") }

    // TV 1.2.1: a listed section's cards
    private fun cardsOf(section: String): List<JsonObject> = when (section) {
        NEXT_UP_ID -> nextUpCards()
        LISTENING_ID -> listOf(audiobook())
        else -> cards()
    }

    private fun listed(section: String) = (section == sectionId && !noContinueSection) ||
        (section == NEXT_UP_ID && separateNextUp) || (section == LISTENING_ID && listeningFirst)

    private fun typeOf(section: String) = if (section == NEXT_UP_ID) "next_up" else "continue_watching"

    // a section as home/sections lists it: its first card only
    private fun JsonArrayBuilder.head(
        id: String,
        type: String,
        key: String,
    ) = addJsonObject {
        put("id", id)
        put("section_type", type)
        if (!noTitleKeys) put("title_key", key)
        put("items", JsonArray(cardsOf(id).take(1)))
    }

    private fun audiobook() = buildJsonObject {
        put("content_id", "audiobook-local-ab")
        put("type", "audiobook")
        put("title", "A Book")
        put("item_source", "in_progress")
        put("position_seconds", 100.0)
        put("duration_seconds", DURATION)
        putJsonObject("user_state") { put("played", false) }
    }

    // TV 1.2 (B8): a hidden show's cards leave both rows (a film is never hidden: the set takes no null)
    private fun shown(t: Title) = t.seriesId == null || t.seriesId !in hiddenShows

    // TV 1.2 (B8): PUT and DELETE home/dismissals/{surface}/{id}, as the contract and desktop's fake have them
    private fun dismissal(
        r: Req,
        surface: String,
        id: String,
    ): Pair<Int, String> {
        if (surface != "continue_watching" && surface != "next_up") return problem(422, "invalid_enum")
        val t = titles[id] ?: return problem(404, "not_found")
        val show = t.seriesId ?: t.id
        if (r.method == "DELETE") {
            hiddenShows -= show
            return 204 to ""
        }
        if (r.method != "PUT") return problem(405, "method_not_allowed")
        val body = runCatching { SiloJson.parseToJsonElement(r.body).jsonObject }.getOrNull()
            ?: return problem(400, "invalid_json")
        if (body.keys.any { it != "progress_updated_at" && it != "series_id" }) return problem(422, "unknown_field")
        val asked = if (surface == "next_up") body["series_id"] else body["progress_updated_at"]
        if (asked?.jsonPrimitive?.content.isNullOrBlank()) return problem(422, "validation_failed")
        hiddenShows += if (surface == "next_up") body.getValue("series_id").jsonPrimitive.content else show
        return 204 to ""
    }

    private fun section(id: String, itemLimit: Int?): Pair<Int, String> {
        val all = cardsOf(id)
        // item_limit only lowers the section's own limit; has_more: reading it again with no item_limit answers more
        val own = sectionCap ?: OWN_LIMIT
        val most = minOf(own, itemLimit ?: own)
        val shown = all.take(most)
        val total = minOf(all.size, own)
        return 200 to buildJsonObject {
            put("id", id)
            put("section_type", typeOf(id))
            put("title", if (id == NEXT_UP_ID) "Next Up" else "Continue Watching")
            put("featured", false)
            put("item_limit", most)
            put("total_count", total)
            put("is_custom", false)
            put("customized", false)
            put("items", JsonArray(shown))
            if (total > shown.size) put("has_more", true)
        }.toString()
    }

    private fun sectionPage(r: Req): Pair<Int, String> {
        val all = cardsOf(r.param("section_id").orEmpty())
        val start = r.param("cursor")?.toInt() ?: r.param("seek")?.toInt() ?: 0
        val limit = r.param("limit")?.toInt() ?: 100
        val items = all.drop(start).take(limit)
        val more = start + limit < all.size
        return 200 to buildJsonObject {
            put("items", JsonArray(items))
            putJsonObject("page") {
                put("has_more", more)
                if (more) put("next_cursor", "${start + limit}")
            }
        }.toString()
    }

    private fun page(items: List<JsonObject>) = 200 to buildJsonObject { put("items", JsonArray(items)) }.toString()

    private fun seasonsOf(series: String) = titles.values.filter { it.seriesId == series }.mapNotNull { it.seasonId }
        .distinct().map { id ->
            buildJsonObject {
                put("content_id", id)
                put("season_number", id.substringAfterLast('-').toInt())
                put("title", "Season")
            }
        }

    private fun episodeOf(t: Title) = buildJsonObject {
        put("content_id", t.id)
        put("episode_number", t.episode ?: 0)
        put("title", t.title)
        putJsonObject("user_data") {
            put("played", t.played)
            if (t.position > 0) put("position_seconds", t.position)
        }
    }

    /** A card; a title's [page] carries its resume point in `user_data`, as the QA server's does (2026-12-04). */
    fun card(
        t: Title,
        source: String?,
        page: Boolean = false,
    ): JsonObject = buildJsonObject {
        put("content_id", t.id)
        put("type", t.type)
        put("title", t.title)
        putJsonArray("genres") {}
        putJsonArray("keywords") {}
        put("status", "matched")
        t.seriesId?.let {
            put("series_id", it)
            put("series_title", "Show")
        }
        source?.takeUnless { noItemSource }?.let { put("item_source", it) }
        t.rating?.let { put("content_rating", it) }
        t.playContentId?.let { put("play_content_id", it) }
        t.releaseDate?.let { put("release_date", it) }
        if (t.position > 0 && !page) {
            put("position_seconds", t.position)
            put("duration_seconds", DURATION)
            put("progress_updated_at", time(t.updated))
        }
        if (page) {
            putJsonObject("user_data") {
                put("played", t.played)
                if (t.position > 0) {
                    put("position_seconds", t.position)
                    put("duration_seconds", DURATION)
                }
            }
        }
        put("backdrop_url", "/api/v2/artwork/fake/items/${t.id}/backdrop/w1280.png?exp=$EXP&sig=s")
        put("poster_url", "/api/v2/artwork/fake/items/${t.id}/poster/w500.png?exp=$EXP&sig=s")
        putJsonObject("user_state") {
            put("played", t.played)
            put("is_favorite", t.favorite)
            put("in_watchlist", false)
            put("not_interested", false)
        }
    }

    private fun sync(r: Req): Pair<Int, String> {
        val rows = SiloJson.parseToJsonElement(r.body).jsonObject.getValue("items").jsonArray
        if (rows.size > SYNC_MOST) return problem(422, "validation_failed")
        val results = buildJsonArray {
            rows.forEachIndexed { index, row ->
                val o = row.jsonObject
                val id = o.getValue("media_item_id").jsonPrimitive.content
                val t = titles[id]
                addJsonObject {
                    put("index", index)
                    put("media_item_id", id)
                    if (t == null) {
                        put("status", "failure")
                        putJsonObject("failure") {
                            put("type", "https://contract.invalid/problems/not_found")
                            put("status", 404)
                        }
                    } else {
                        t.position = o.getValue("position_ms").jsonPrimitive.long / 1000.0
                        t.updated = ++stamp
                        put("status", "success")
                    }
                }
            }
        }
        val ok = results.count { it.jsonObject["status"]?.jsonPrimitive?.content == "success" }
        return 200 to buildJsonObject {
            put("items", results)
            putJsonObject("summary") {
                put("total", rows.size)
                put("succeeded", ok)
                put("failed", rows.size - ok)
            }
        }.toString()
    }

    /** The positions a sync/progress request carried (ms) and whether any carried an updated_at. */
    fun synced(r: Req): List<JsonObject> = SiloJson.parseToJsonElement(r.body).jsonObject.getValue("items").jsonArray
        .map { it.jsonObject }

    override fun close() {
        server.stop(0)
        pool.shutdownNow()
    }

    companion object {
        const val DURATION = 3600.0
        const val SYNC_MOST = 100

        /** The Continue watching section's own item_limit on the QA server (2026-12-08). */
        const val OWN_LIMIT = 100

        /** TV 1.2.1: Silo's own Next Up row's id (the "separate" mode), and a Continue Listening row's. */
        const val NEXT_UP_ID = "nu-1"
        const val LISTENING_ID = "cl-1"

        /** The fake's pictures' end (epoch seconds). */
        const val EXP = 1_900_000_000L

        /** The fake's change times: a day ago, a second apart (well inside Up next's year). */
        private val BASE = java.time.Instant.now().minusSeconds(86_400)

        fun time(stamp: Int) = BASE.plusSeconds(stamp.toLong()).toString()

        fun problem(status: Int, code: String) =
            status to """{"type":"https://contract.invalid/problems/$code","title":"t","status":$status}"""
    }
}
