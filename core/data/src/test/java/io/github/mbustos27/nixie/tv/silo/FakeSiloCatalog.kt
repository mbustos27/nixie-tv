// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("CyclomaticComplexMethod", "ThrowsCount", "MaxLineLength") // a fake server: one place per route

package io.github.mbustos27.nixie.tv.silo

import java.io.File
import java.net.URLDecoder
import java.nio.file.Files
import java.text.Normalizer
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * TV 1.1 (A): Silo's catalog in memory, with the rules the QA server and the OpenAPI have (the browse's
 * [SiloCatalogReader] in tests, every request in [seen] with its whole query):
 * - `GET catalog`: `source` (query, favorites, library_collection, user_collection), `library_id`, `type` (movie,
 *   series, episode, video), `genre`, `groups` (the rules the QA server took, any other a 422), `name_prefix`, one `sort` term, `limit` 1 to 200
 *   (else 422), a `cursor` signed over the query but `cursor`, `seek` and `skip_total` (another query's or a malformed
 *   one is a 400 `invalid_cursor`), the `window_cursor` that goes back as `cursor=` with `seek=`, `window_cursor=` as a
 *   parameter is a 422; `total` exact unless `skip_total=true` (0, an estimate); past the end an empty page.
 * - `POST catalog/letters` over the same scope, in title order (asc or desc), with `runs` and `total`.
 * - `catalog/filters`, `user/libraries`, `library/{id}/collections`, `collections/server`, `collections`,
 *   `catalog/box-sets/{id}?library_id` (404 for another library), `catalog/box-sets?q=`.
 */
class FakeSiloCatalog(override val owner: String = "acct|p-main") : SiloCatalogReader {
    data class Title(
        val id: String,
        val title: String,
        val type: String = "movie",
        val library: String = "1",
        val genres: List<String> = emptyList(),
        val year: Int? = null,
        val addedAt: String = "2026-01-15T10:00:00Z",
        val watched: Boolean = false,
        val favorite: Boolean = false,
        val sortTitle: String? = null,
        val rating: String? = null,
        val tmdb: Double? = null,
        val critics: Int? = null,
        val runtime: Int? = null,
        val country: String? = null,
        val maker: String? = null,
        val keywords: List<String> = emptyList(),
        val episodes: Pair<Int, Int>? = null, // watched, left
    )

    data class Seen(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val body: String?,
    )

    val folder: File = Files.createTempDirectory("nixie-silo-catalog").toFile()
    override val siloUrl = "http://silo.test"
    override val mapper = SiloMapper(siloUrl, SiloIdMap(folder, "srv-1"))

    val titles = mutableListOf<Title>()
    val seen: MutableList<Seen> = CopyOnWriteArrayList()

    /** A request's answer in place of the catalog's (by "METHOD /path"); null falls back. */
    val routes = mutableMapOf<String, (Seen) -> JsonElement?>()

    /** Collections by id: (title, library or null for a personal one, member ids). */
    val collections = linkedMapOf<String, Triple<String, String?, List<String>>>()

    /** Box sets by TMDB id: (title, library, member ids). */
    val boxSets = linkedMapOf<String, Triple<String, String, List<String>>>()

    var libraries = listOf(
        """{"id":"2","name":"Shows","type":"series","sort_order":2,"box_sets_enabled":false}""",
        """{"id":"1","name":"Movies","type":"movies","sort_order":1,"box_sets_enabled":true}""",
        """{"id":"9","name":"Books","type":"books","sort_order":3,"box_sets_enabled":false}""",
    )

    /** How many server collections `collections/server` shows of a library (a shelf); the tab has them all. */
    var shelfMost = Int.MAX_VALUE

    /** A collection picture's signature, made at each answer: as the QA server's, good for a day from now. */
    var collectionSignature: () -> String = { "exp=${System.currentTimeMillis() / 1_000 + 86_400}&sig=x" }

    /** The next N requests carrying a cursor answer 400 invalid_cursor (as after the server's restart). */
    var refuseCursors = 0

    /** Answers a cursor as if it named no place (a server that ignores cursors). */
    var ignoreCursors = false

    /** Answers `content_rating is_not` rules as if it had none (titles the TV's rules miss). */
    var ignoreRatingRules = false

    /** Letters as a title's own first character (a server that folds nothing: "É", "1"). */
    var rawLetters = false

    /** Answers every total as Silo's estimate of this many (`total_exact: false`). */
    var estimate: Int? = null

    /** A title picture's signature, made at each answer; long past unless a test sets it. */
    var posterSignature: () -> String = { "exp=1&sig=abc" }

    /** Cards carry no picture (theirs are signed with a date long past). */
    var unsigned = false

    /** The fence: changes when the window is given anew. */
    private var fence = 0

    fun count(path: String): Int = seen.count { it.path == path }

    fun close() {
        folder.deleteRecursively()
    }

    override suspend fun get(path: String): JsonElement = answer("GET", path, null)

    override suspend fun post(path: String, body: JsonElement): JsonElement = answer("POST", path, body)

    private fun answer(
        method: String,
        full: String,
        body: JsonElement?,
    ): JsonElement {
        val path = full.substringBefore('?')
        fun decode(text: String): String = URLDecoder.decode(text, "UTF-8")
        val query = full.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate {
            decode(it.substringBefore('=')) to decode(it.substringAfter('=', ""))
        }
        val s = Seen(method, path, query, body?.toString())
        seen += s
        routes["$method $path"]?.invoke(s)?.let { return it }
        return when {
            method == "GET" && path == "/api/v2/catalog" -> catalog(query)

            method == "POST" && path == "/api/v2/catalog/letters" -> letters(body!!.jsonObject)

            path == "/api/v2/catalog/filters" -> buildJsonObject {
                put("genres", JsonArray(scope(query).flatMap { it.genres }.distinct().sorted().map(::JsonPrimitive)))
                val ratings = scope(query).mapNotNull { it.rating }.distinct().sorted()
                put("content_ratings", JsonArray(ratings.map(::JsonPrimitive)))
                put("studios", JsonArray(emptyList()))
            }

            path == "/api/v2/user/libraries" -> parse("""{"items":[${libraries.joinToString(",")}]}""")

            path.startsWith("/api/v2/library/") && path.endsWith("/collections") -> tab(path.split('/')[4])

            path == "/api/v2/collections/server" -> server()

            path == "/api/v2/collections" -> buildJsonObject {
                put(
                    "items",
                    JsonArray(collections.filter { it.value.second == null }.map { (id, c) -> card(id, c, "name") }),
                )
                put("groups", JsonArray(emptyList()))
            }

            path.startsWith("/api/v2/catalog/box-sets/") -> boxSet(path.substringAfterLast('/'), query["library_id"])

            path == "/api/v2/catalog/box-sets" -> boxSetSearch(query["q"].orEmpty())

            else -> throw SiloError(SiloFailure.Other, 404, problem("not_found"))
        }
    }

    // ---- the catalog

    private fun norm(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)
        .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.lowercase()

    private fun sortKey(t: Title) = norm(t.sortTitle ?: t.title.removePrefix("The "))

    private fun kinds(type: String?) = when (type ?: "video") {
        "video" -> setOf("movie", "series")
        else -> setOf(type!!)
    }

    // the titles a query reads (unsorted)
    private fun scope(query: Map<String, String>): List<Title> {
        val kinds = kinds(query["type"])
        val source = query["source"] ?: "query"
        val members = query["collection_id"]?.let { id -> collections[id]?.third }
        val groups = query["groups"]?.let { parse(it).jsonArray }.orEmpty().map { it.jsonObject }
        return titles.filter { t ->
            t.type in kinds &&
                (query["library_id"] == null || t.library == query["library_id"]) &&
                (query["genre"] == null || query["genre"] in t.genres) &&
                groups.all { g ->
                    val rules = g["rules"]!!.jsonArray.map { keeps(t, it.jsonObject) }
                    if (g["match"]!!.jsonPrimitive.content == "any") rules.any { it } else rules.all { it }
                } &&
                (source != "favorites" || t.favorite) &&
                (source !in setOf("library_collection", "user_collection") || (members != null && t.id in members)) &&
                (query["name_prefix"] == null || sortKey(t).startsWith(norm(query["name_prefix"]!!)))
        }
    }

    private fun keeps(t: Title, rule: JsonObject): Boolean {
        val value = rule["value"]!!.jsonPrimitive
        fun number(of: Number?, test: (Double, Double) -> Boolean) = of != null && test(of.toDouble(), value.double)
        val field = rule["field"]!!.jsonPrimitive.content
        val op = rule["op"]!!.jsonPrimitive.content
        return when ("$field $op") {
            "watched is" -> t.watched == value.boolean
            "favorited is" -> t.favorite == value.boolean
            "genre contains" -> value.content in t.genres
            "genre is_not" -> value.content !in t.genres
            "content_rating is_not" -> ignoreRatingRules || (t.rating ?: "") != value.content
            "country is" -> t.country == value.content
            "studio is", "network is" -> t.maker == value.content
            "year gte" -> number(t.year) { a, b -> a >= b }
            "year lte" -> number(t.year) { a, b -> a <= b }
            "runtime gte" -> number(t.runtime) { a, b -> a >= b }
            "runtime lt" -> number(t.runtime) { a, b -> a < b }
            "rating_tmdb gte" -> number(t.tmdb) { a, b -> a >= b }
            "rating_rt_critic gte" -> number(t.critics) { a, b -> a >= b }
            else -> refuse(422, "invalid_rule")
        }
    }

    private fun sorted(list: List<Title>, sort: String?): List<Title> {
        val field = (sort ?: "title").removePrefix("-")
        val byTitle = compareBy<Title> { sortKey(it) }
        val order = when (field) {
            "title" -> byTitle
            "year", "release_date" -> compareBy<Title> { it.year ?: 0 }.then(byTitle)
            "rating_tmdb" -> compareBy<Title> { it.tmdb ?: 0.0 }.then(byTitle)
            "added_at" -> compareBy<Title> { it.addedAt }.then(byTitle)
            else -> throw SiloError(SiloFailure.Other, 422, problem("invalid_sort_field"))
        }
        return list.sortedWith(if (sort?.startsWith("-") == true) order.reversed() else order)
    }

    private fun hashOf(query: Map<String, String>) =
        query.filterKeys { it !in setOf("cursor", "seek", "skip_total") }.toSortedMap().toString().hashCode()

    @Suppress("CyclomaticComplexMethod")
    private fun catalog(query: Map<String, String>): JsonElement {
        if ("window_cursor" in query) refuse(422, "unknown_parameter")
        val limit = query["limit"]?.toInt() ?: 50
        if (limit !in 1..200) refuse(422, "out_of_range")
        if (query["sort"]?.contains(',') == true) refuse(422, "invalid_sort_field")
        val hash = hashOf(query)
        var offset = 0
        query["cursor"]?.let { cursor ->
            if (refuseCursors > 0) {
                refuseCursors--
                refuse(400, "invalid_cursor")
            }
            val parts = cursor.split(':')
            if (parts.size != 3 || parts[1] != hash.toString()) refuse(400, "invalid_cursor")
            offset = if (parts[0] == "w" || ignoreCursors) 0 else parts[2].toInt()
        }
        query["seek"]?.let { offset = it.toInt() }
        val list = sorted(scope(query), query["sort"])
        val window = "w:$hash:$fence"
        val skip = query["skip_total"] == "true"
        if (offset >= list.size && offset > 0) {
            return parse(
                """{"window_cursor":"$window","items":[],"page":{"has_more":false},"total":0,"total_exact":false}""",
            )
        }
        val page = list.drop(offset).take(limit)
        val more = offset + limit < list.size
        return buildJsonObject {
            put("window_cursor", window)
            put("items", JsonArray(page.map(::card)))
            put(
                "page",
                buildJsonObject {
                    put("has_more", more)
                    if (more) put("next_cursor", "c:$hash:${offset + limit}")
                },
            )
            put("total", estimate ?: if (skip) 0 else list.size)
            put("total_exact", !skip && estimate == null)
        }
    }

    /** A new insertion fence: the next window is another one. */
    fun newFence() {
        fence++
    }

    fun card(t: Title): JsonObject = buildJsonObject {
        put("content_id", t.id)
        put("type", t.type)
        put("title", t.title)
        t.sortTitle?.let { put("sort_title", it) }
        t.rating?.let { put("content_rating", it) }
        t.year?.let { put("year", it) }
        t.tmdb?.let { put("rating_tmdb", it) }
        t.critics?.let { put("rating_rt_critic", it) }
        t.runtime?.let { put("runtime", it) }
        put("keywords", JsonArray(t.keywords.map(::JsonPrimitive)))
        put("genres", JsonArray(t.genres.map(::JsonPrimitive)))
        put("added_at", t.addedAt)
        if (!unsigned) put("poster_url", "/api/v2/artwork/${t.id}/poster/w500.webp?${posterSignature()}")
        put(
            "user_state",
            buildJsonObject {
                put("played", t.watched)
                put("is_favorite", t.favorite)
                t.episodes?.let { (seen, left) ->
                    put("watched_count", seen)
                    put("unplayed_count", left)
                }
            },
        )
    }

    private fun letters(body: JsonObject): JsonElement {
        val query = buildMap {
            body["type"]?.jsonPrimitive?.contentOrNull?.let { put("type", it) }
            body["library_id"]?.jsonPrimitive?.contentOrNull?.let { put("library_id", it) }
            body["groups"]?.let { put("groups", it.toString()) }
        }
        val desc = body["order"]?.jsonPrimitive?.contentOrNull == "desc"
        val list = sorted(scope(query), if (desc) "-title" else "title")
        fun letterOf(t: Title): String = if (rawLetters) {
            t.title.first().uppercase()
        } else {
            sortKey(t).firstOrNull()?.takeIf { it in 'a'..'z' }?.uppercase() ?: "#"
        }
        val runs = mutableListOf<Pair<String, Int>>()
        list.forEachIndexed { i, t -> if (runs.lastOrNull()?.first != letterOf(t)) runs += letterOf(t) to i }
        val firsts = runs.distinctBy { it.first }
        return buildJsonObject {
            put("total", list.size)
            put(
                "letters",
                buildJsonArray {
                    firsts.forEach { (letter, at) ->
                        add(
                            buildJsonObject {
                                put("letter", letter)
                                put("count", list.count { letterOf(it) == letter })
                                put("position", at)
                            },
                        )
                    }
                },
            )
            put(
                "runs",
                buildJsonArray {
                    runs.forEach { (letter, at) ->
                        add(
                            buildJsonObject {
                                put("letter", letter)
                                put("position", at)
                            },
                        )
                    }
                },
            )
        }
    }

    // ---- collections and box sets

    private fun card(
        id: String,
        c: Triple<String, String?, List<String>>,
        titleField: String = "title",
    ) = buildJsonObject {
        put("id", id)
        put(titleField, c.first)
        put("item_count", c.third.size)
        put("poster_url", "/api/v2/artwork/collection-images/$id/collage/w300.webp?${collectionSignature()}")
        put("poster_is_collage", true)
        if (c.second == null) put("creator_profile_id", "p-main")
    }

    private fun tab(library: String) = buildJsonObject {
        put("library_id", library)
        put("collections", JsonArray(collections.filter { it.value.second == library }.map { (id, c) -> card(id, c) }))
        put("groups", JsonArray(emptyList()))
    }

    private fun server() = buildJsonObject {
        val byLibrary = collections.filter { it.value.second != null }.entries.groupBy { it.value.second!! }
        put(
            "libraries",
            JsonArray(
                byLibrary.map { (library, list) ->
                    buildJsonObject {
                        put("library_id", library)
                        put("library_name", "Library $library")
                        put("total_count", list.size)
                        put("collections", JsonArray(list.take(shelfMost).map { card(it.key, it.value) }))
                    }
                },
            ),
        )
    }

    private fun boxSetSearch(q: String): JsonElement {
        val found = boxSets.filter { it.value.first.contains(q, ignoreCase = true) }.map { (id, b) ->
            val library = b.second
            parse(
                """{"id":"$id","title":"${b.first}","library_id":"$library","movie_count":${b.third.size},"played_count":0}""",
            )
        }
        return buildJsonObject { put("items", JsonArray(found)) }
    }

    private fun boxSet(id: String, library: String?): JsonElement {
        val set = boxSets[id]?.takeIf { it.second == library }
            ?: throw SiloError(SiloFailure.Other, 404, problem("not_found"))
        val members = set.third.mapNotNull { m -> titles.firstOrNull { it.id == m } }
        return buildJsonObject {
            put("id", id)
            put("title", set.first)
            put("library_id", set.second)
            put("movie_count", members.size)
            put("played_count", 0)
            put("items", JsonArray(members.map(::card)))
        }
    }

    private fun refuse(status: Int, code: String): Nothing = throw SiloError(SiloFailure.Other, status, problem(code))

    companion object {
        fun parse(text: String): JsonElement = SiloJson.parseToJsonElement(text)

        fun problem(code: String) = SiloProblem("https://contract.invalid/problems/$code", "t", null, null, null, code)
    }
}
