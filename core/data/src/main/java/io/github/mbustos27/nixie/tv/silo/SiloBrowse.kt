// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("TooManyFunctions")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.AlphabetLetters
import io.github.glacier_jellyfin.androidtv.core.data.media.Favorites
import io.github.glacier_jellyfin.androidtv.core.data.media.IndexEntry
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.Library
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryPage
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryQuery
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryScope
import io.github.glacier_jellyfin.androidtv.core.data.media.LibrarySort
import io.github.glacier_jellyfin.androidtv.core.data.media.ListArrangement
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.NameOrder
import io.github.glacier_jellyfin.androidtv.core.data.media.railLetter
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.NixieHoliday
import io.github.mbustos27.nixie.tv.data.library.NixieLibraryPaging
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * TV 1.1 (A): what browsing reads Silo through: a profile's [SiloSession] in the app ([of]), a fake in the tests.
 * Pagers and caches are kept apart per [owner] (an account's profile: a cursor is signed over the profile too).
 */
interface SiloCatalogReader {
    val owner: String

    /** Silo's own address, for the pictures it gives root-relative. */
    val siloUrl: String
    val mapper: SiloMapper

    suspend fun get(path: String): JsonElement

    /** A read Silo takes as a POST (`catalog/letters`, `natural_idempotent`): a short pause is waited out as for a GET. */
    suspend fun post(path: String, body: JsonElement): JsonElement

    /** Made by Nixie: an open holiday's picks on [today] ([SiloRows.allOfHoliday]). */
    suspend fun holiday(holiday: NixieHoliday, today: LocalDate): List<MediaItem> = emptyList()

    companion object {
        fun of(silo: SiloSession): SiloCatalogReader = object : SiloCatalogReader {
            override val owner = "${silo.key}|${silo.acting.profileId}"
            override val siloUrl = silo.siloUrl
            override val mapper = SiloMapper(silo.siloUrl, silo.ids)

            override suspend fun get(path: String) = silo.get(path)

            override suspend fun post(path: String, body: JsonElement) = silo.send("POST", path, body, waitBusy = true)

            override suspend fun holiday(holiday: NixieHoliday, today: LocalDate) =
                SiloRows.allOfHoliday(silo, holiday, today) { it }.first
        }
    }
}

/**
 * TV 1.1 (A): how a library screen's [LibraryQuery] reads on Silo's catalog (`GET /api/v2/catalog`), which takes one
 * sort term, `library_id`, `type`, `genre` and rule `groups`; `catalog/letters` (a POST) takes the same scope but no
 * `source` and no `genre` parameter (the genre goes as a rule there: `contains` is Silo's "has this genre", checked
 * live). Silo has no unwatched parameter: it's the rule `watched is false` (checked live; `eq` is a 422).
 */
internal object SiloCatalogQuery {
    const val CATALOG = "/api/v2/catalog"
    const val LETTERS = "/api/v2/catalog/letters"

    /**
     * What Silo lists for a query: a catalog list, a list read whole in one answer (genres, collections), the day's Made by
     * Nixie collections, or none.
     */
    enum class Shape { Catalog, Genres, Collections, Made, None }

    fun shape(query: LibraryQuery): Shape = when {
        type(query.kind) == null -> Shape.None
        query.scope == LibraryScope.All -> Shape.Catalog
        query.scope == LibraryScope.Genres -> Shape.Genres
        query.scope == LibraryScope.Collections -> Shape.Collections
        query.scope == LibraryScope.NixieMade -> Shape.Made
        else -> Shape.None
    }

    /** The catalog's `type` of a kind; null for kinds Silo has none of on TV (music, music videos, home videos). */
    fun type(kind: LibraryKind): String? = when (kind) {
        LibraryKind.Movies -> "movie"
        LibraryKind.Shows -> "series"
        else -> null
    }

    /** The one sort term ("title", "-added_at"...). Silo refuses `rating` (desktop: `rating_tmdb` is the one it takes). */
    fun sort(query: LibraryQuery): String {
        val field = when (query.sort) {
            LibrarySort.DateAdded -> "added_at"
            LibrarySort.Year -> "year"
            LibrarySort.Rating -> "rating_tmdb"
            LibrarySort.Runtime -> "runtime"
            else -> "title"
        }
        return if (query.orderDescending) "-$field" else field
    }

    /**
     * The rule groups (null for none): unwatched (`watched is false`); the content ratings this TV's age limit leaves out
     * ([hidden]: `content_rating is_not`, "" for a title with none; checked live); and for the letters, which take no
     * `source` and no `genre`, the favourites (`favorited is true`) and the genre (`genre contains`).
     */
    fun groups(
        query: LibraryQuery,
        hidden: List<String>,
        letters: Boolean,
        genre: String? = null,
    ): JsonArray? {
        val rules = buildList {
            if (query.unwatchedOnly) add(rule("watched", "is", false))
            if (letters && query.favoritesOnly) add(rule("favorited", "is", true))
            if (letters) genre?.let { add(rule("genre", "contains", it)) }
            hidden.forEach { add(rule("content_rating", "is_not", it)) }
        }
        if (rules.isEmpty()) return null
        return buildJsonArray {
            add(
                buildJsonObject {
                    put("match", "all")
                    put("rules", JsonArray(rules))
                },
            )
        }
    }

    private fun rule(
        field: String,
        op: String,
        value: Any,
    ) = buildJsonObject {
        put("field", field)
        put("op", op)
        when (value) {
            is Boolean -> put("value", value)
            else -> put("value", value.toString())
        }
    }

    /**
     * The catalog list of [query] (no `limit`, `cursor`, `seek` or `skip_total`: the pager's), the ratings in [hidden] left
     * out; null when Silo has none.
     */
    fun path(
        query: LibraryQuery,
        ids: SiloIdMap,
        hidden: List<String> = emptyList(),
    ): String? {
        val type = type(query.kind) ?: return null
        val library = query.libraryId?.let { ids.toNative(it, SiloIdKind.Library) ?: return null }
        val genre = query.genreId?.let { ids.toNative(it, SiloIdKind.Genre) ?: return null }
        val parts = buildList {
            if (query.favoritesOnly) add("source" to "favorites")
            library?.let { add("library_id" to it) }
            add("type" to type)
            genre?.let { add("genre" to it) }
            groups(query, hidden, letters = false)?.let { add("groups" to it.toString()) }
            add("sort" to sort(query))
            add("image_size" to IMAGE_SIZE)
        }
        return parts.fold(CATALOG) { path, (name, value) -> SiloPager.param(path, name, value) }
    }

    /**
     * The letters' body for [query] (title order only, its direction as `order`): the same titles as [path], the
     * favourites and the genre as rules. Null for a list not in title order.
     */
    fun lettersBody(
        query: LibraryQuery,
        ids: SiloIdMap,
        hidden: List<String> = emptyList(),
    ): JsonObject? {
        if (query.sort != LibrarySort.Title || shape(query) != Shape.Catalog) return null
        val type = type(query.kind) ?: return null
        val library = query.libraryId?.let { ids.toNative(it, SiloIdKind.Library) ?: return null }
        val genre = query.genreId?.let { ids.toNative(it, SiloIdKind.Genre) ?: return null }
        return buildJsonObject {
            put("type", type)
            library?.let { put("library_id", it) }
            put("order", if (query.orderDescending) "desc" else "asc")
            groups(query, hidden, letters = true, genre)?.let { put("groups", it) }
        }
    }

    /** The pictures of a list: Silo's medium size (500 px posters), as desktop's lists. */
    const val IMAGE_SIZE = "medium"
}

/** `catalog/letters` (`CatalogLetters`): the letters with a title, each with its first title's place, and the blocks. */
@Serializable
internal data class SiloLetters(
    val total: Long = 0,
    val letters: List<SiloLetter> = emptyList(),
    val runs: List<SiloLetterRun> = emptyList(),
) {
    /** The rail's letters, folded as [railLetter] folds a title ('#' for a digit, a symbol or another script). */
    val set: Set<Char> get() = letters.mapTo(LinkedHashSet()) { rail(it.letter) }

    /**
     * Where a jump to [letter] lands: its first title's place; with no title under it, the first block after it in the
     * list's order ([descending] Z to A), else the last title (as NixieLibraryPaging.nearestLetter).
     */
    fun positionOf(letter: Char, descending: Boolean): Int {
        val wanted = rail(letter.toString())
        letters.filter { rail(it.letter) == wanted }.minOfOrNull { it.position }?.let { return it.toInt() }
        val rank = AlphabetLetters.indexOf(wanted)
        val after = runs.firstOrNull { run ->
            val r = AlphabetLetters.indexOf(rail(run.letter))
            if (descending) r < rank else r > rank
        }
        return after?.position?.toInt() ?: (total - 1).coerceAtLeast(0).toInt()
    }

    // Silo's letter as the rail files it: an accented letter under its own, anything else but A-Z under '#'
    private fun rail(text: String): Char = railLetter(text.trim())
}

@Serializable
internal data class SiloLetter(
    val letter: String = "",
    val count: Long = 0,
    val position: Long = 0,
)

@Serializable
internal data class SiloLetterRun(val letter: String = "", val position: Long = 0)

/** A collection's card: a library's curated one, a server shelf's, the profile's own (`name`), or a box set. */
@Serializable
internal data class SiloCollectionCard(
    val id: String,
    val title: String? = null,
    val name: String? = null,
    @SerialName("poster_url") val posterUrl: String? = null,
    @SerialName("backdrop_url") val backdropUrl: String? = null,
    @SerialName("item_count") val itemCount: Int? = null,
    @SerialName("movie_count") val movieCount: Int? = null,
    @SerialName("library_id") val libraryId: String? = null,
    @SerialName("creator_profile_id") val creatorProfileId: String? = null,
    @SerialName("first_year") val firstYear: Int? = null,
    val overview: String? = null,
    val description: String? = null,
)

/** One library of `collections/server`: a shelf of its collections ([total] may be more than it shows). */
internal data class SiloServerShelf(
    val libraryId: String,
    val total: Int,
    val collections: List<SiloCollectionCard>,
)

/** A list's elements; none for anything else. */
internal fun JsonElement?.elements(): List<JsonElement> = (this as? JsonArray)?.toList().orEmpty()

/** The collection cards of a list, each read on its own: a card that doesn't fit is left out, the others kept. */
internal fun cardsOf(list: JsonElement?): List<SiloCollectionCard> =
    list.elements().mapNotNull { runCatching { it.siloAs(SiloCollectionCard.serializer()) }.getOrNull() }

/** One library of `collections/server`; null for one that names no library. */
internal fun shelfOf(e: JsonElement): SiloServerShelf? {
    val o = e as? JsonObject ?: return null
    val library = o.text("library_id")?.takeIf { it.isNotEmpty() } ?: return null
    val total = (o["total_count"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
    return SiloServerShelf(library, total, cardsOf(o["collections"]))
}

/** A count Silo only estimated: no count (the grid reads on to the list's real end). */
class SiloCountUnknown : IllegalStateException("Silo only estimates this list's count")

/** `catalog/box-sets?q=` (`CatalogBoxSetList`): S0's [SiloBoxSet]s. */
@Serializable
internal data class SiloBoxSetList(val items: List<SiloBoxSet> = emptyList())

/** `catalog/box-sets/{id}` (`CatalogBoxSetDetail`): its movies in collection order, as cards. */
@Serializable
internal data class SiloBoxSetDetail(val items: List<SiloCard> = emptyList())

/** Where a collection was seen: its source (library, user, boxset), its library, and its card. */
data class SiloSeenCollection(
    val source: String,
    val libraryId: String?,
    val item: MediaItem,
)

/** One of `user/libraries` with what browsing needs beyond S0's [SiloLibrary]: whether it has box sets. */
@Serializable
internal data class SiloUserLibrary(
    val id: String,
    val name: String = "",
    val type: String = "",
    @SerialName("poster_url") val posterUrl: String? = null,
    @SerialName("sort_order") val sortOrder: Int = 0,
    @SerialName("box_sets_enabled") val boxSetsEnabled: Boolean = false,
)

@Serializable
internal data class SiloUserLibraries(val items: List<SiloUserLibrary> = emptyList())

/** `catalog/filters`: the genres and content ratings of a scope. */
@Serializable
internal data class SiloFilters(
    val genres: List<String> = emptyList(),
    @SerialName("content_ratings") val contentRatings: List<String> = emptyList(),
)

/**
 * TV 1.1 (A): this TV's age limit as browsing needs it: AgeFilter's ([of]), which on Silo is stream E's (the profile's
 * limit on this TV as it is: Silo itself applies the Silo profile's own `max_advisory_age` and `max_content_rating`).
 * Ratings are judged by [SiloAgeFilter.over]: Silo's country prefix stripped, unrated or unreadable left out only with
 * "block unrated".
 */
interface SiloAgeLimit {
    /** While titles over the limit are left out of lists (no PIN opens them): the limit; null when none is left out. */
    suspend fun hidden(): Hidden?

    /** [items] for a list: those over the limit left out, or marked to open with the PIN (AgeFilter.screen). */
    suspend fun screen(items: List<MediaItem>): List<MediaItem>

    /** The limit's age (null: none) and whether unrated titles are left out too. */
    data class Hidden(val maxAge: Int?, val blockUnrated: Boolean) {
        /** Of a scope's content [ratings] (`catalog/filters`), those this limit leaves out; "" for a title with none. */
        fun excluded(ratings: List<String>): List<String> {
            val over = ratings.filter { SiloAgeFilter.over(it, maxAge, blockUnrated) }
            return (over + listOfNotNull("".takeIf { blockUnrated })).distinct().sorted()
        }
    }

    companion object {
        fun of(ageFilter: AgeFilter): SiloAgeLimit = object : SiloAgeLimit {
            override suspend fun hidden(): Hidden? = ageFilter.limits()?.let {
                Hidden(it.maxOfficialRating?.toIntOrNull(), it.hasOfficialRating == true)
            }

            override suspend fun screen(items: List<MediaItem>): List<MediaItem> = ageFilter.screen(items)
        }
    }
}

/**
 * TV 1.1 (A): browsing on Silo's own API, behind `// Nixie (TV 1.1, A)` hooks in Glacier's LibraryRepository,
 * FavoritesRepository, DetailRepository.collectionItems and HomeRepository's counts. Glacier lists every title of a
 * library (its index) and puts them in order itself; on Silo **no list is ever read whole**:
 * - **A library's titles** page from Silo's catalog in Silo's order ([SiloPager], 100 a page, 200 for bulk reads), one
 *   sort term, `library_id`, `type`, `genre` and `groups` ([SiloCatalogQuery]). The cards carry their group for a
 *   grouped sort. A total is the catalog's only when Silo says it is exact; an estimate leaves it unknown.
 * - **This TV's age limit** (while it leaves titles out) goes to Silo as rules, `content_rating is_not` each rating of
 *   the scope over the limit (`catalog/filters`), so Silo's places, totals and letters are the shown list's. What the
 *   rules miss AgeFilter leaves out on the device; the list's ends are kept in both units ([fill]), so a page always
 *   goes on from Silo's place after the last one, and hidden titles never stop the grid.
 * - **A read from a list's start** (its first page) drops that query's pagers, letters and ends: its cursors, window
 *   and total are the ones of now. They expire after three minutes anyway ([SiloPager.KEPT_FOR_MS]).
 * - **The A–Z rail** is `catalog/letters` (a POST, the favourites and the genre as rules): the letters, each letter's
 *   first place, the total. A jump's page is that place sought (the window as `cursor=`, with `seek=`); a server without
 *   letters jumps by `name_prefix`.
 * - **Genres** are `catalog/filters`' genres; **collections** are Silo's collections (a library's Collections tab,
 *   `collections/server` and the profile's own `collections`), each read in one answer, by name on the device (Z to A
 *   only by name). Silo's box sets can't be listed (`catalog/box-sets` is a search); one opens by `catalog/box-sets/{id}`.
 * - Music, music videos, home videos and playlists: Silo has none on TV; empty, with no request.
 */
class SiloBrowse(ageFilter: AgeFilter? = null) {
    /** This TV's age limit (tests set their own). */
    internal var age: SiloAgeLimit? = ageFilter?.let(SiloAgeLimit::of)

    /** The clock (ms, only forward); tests set their own. */
    internal var now: () -> Long = { System.nanoTime() / NANOS_PER_MS }

    /** TV 1.2 (the review): the TV's date (ms since 1970), for when Silo's picture signatures run out; tests set their own. */
    internal var wall: () -> Long = System::currentTimeMillis

    private val lock = Any()
    private val pagers = LinkedHashMap<String, SiloPager>()
    private val letters = HashMap<String, Kept<SiloLetters>>()
    private val locals = LinkedHashMap<String, KeptList>()
    private val filters = HashMap<String, Kept<SiloFilters>>()

    // TV 1.2 (queue 1): the lists read again behind the one shown, and where those reads run (tests set their own)
    private val behindKeys = HashSet<String>()
    internal var behind: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // each list's page ends: the grid's place after a page -> Silo's place after it (see fill)
    private val ends = HashMap<String, LinkedHashMap<Int, Int>>()

    private class Kept<T>(val at: Long, val value: T)

    /**
     * TV 1.2 (the review of queue 1): a list read whole, and when the first of its pictures' signatures runs out
     * ([picturesEnd], ms since 1970; [Long.MAX_VALUE] when none is signed), or that one is signed with no end to read
     * ([endUnread]).
     */
    private class KeptList(
        val at: Long,
        val value: List<MediaItem>,
        val picturesEnd: Long,
        val endUnread: Boolean,
    )

    /** What [SiloCatalogQuery] makes of a query now: its list and its letters' body (null: not in title order). */
    private class Scope(val path: String, val letters: JsonObject?)

    private class Shown(val items: List<MediaItem>, val total: Int?)

    // ---- the hooks' entry points (a profile's session)

    suspend fun firstPage(
        silo: SiloSession,
        query: LibraryQuery,
        limit: Int,
    ): LibraryPage = page(SiloCatalogReader.of(silo), query, 0, limit, null)

    suspend fun page(
        silo: SiloSession,
        query: LibraryQuery,
        start: Int,
        limit: Int,
        fromLetter: Char?,
    ): LibraryPage = page(SiloCatalogReader.of(silo), query, start, limit, fromLetter)

    suspend fun availableLetters(silo: SiloSession, query: LibraryQuery): Set<Char> =
        availableLetters(SiloCatalogReader.of(silo), query)

    suspend fun knownLetters(silo: SiloSession, query: LibraryQuery): Set<Char>? =
        knownLetters(SiloCatalogReader.of(silo), query)

    suspend fun indexOfLetter(
        silo: SiloSession,
        query: LibraryQuery,
        letter: Char,
    ): Int = position(SiloCatalogReader.of(silo), query, letter)

    /** A letter's place, or with none the list's count (which fails while Silo only estimates it: left unknown). */
    suspend fun serverPosition(
        silo: SiloSession,
        query: LibraryQuery,
        letter: Char?,
    ): Int = SiloCatalogReader.of(silo).let { if (letter == null) count(it, query) else position(it, query, letter) }

    suspend fun ids(silo: SiloSession, query: LibraryQuery): List<UUID> = ids(SiloCatalogReader.of(silo), query)

    /** Where the row that holds [index] starts in a grid of [columns]: Silo's lists have no groups by title. */
    fun rowStart(index: Int, columns: Int): Int = NixieLibraryPaging.rowStartOf(index, columns)

    // ---- pages

    /** A list's first [limit] titles as the grid opens it: a fresh look (the query's cursors and letters are now's). */
    internal suspend fun firstPage(
        reader: SiloCatalogReader,
        query: LibraryQuery,
        limit: Int,
    ): LibraryPage = page(reader, query, 0, limit, null)

    /**
     * Titles [start] to [start] + [limit] of [query] in Silo's order; with [fromLetter], counted from that letter's first
     * title (an A–Z jump's page: its place is asked apart, so its total is null).
     */
    internal suspend fun page(
        reader: SiloCatalogReader,
        query: LibraryQuery,
        start: Int,
        limit: Int,
        fromLetter: Char?,
    ): LibraryPage = when (SiloCatalogQuery.shape(query)) {
        SiloCatalogQuery.Shape.None -> LibraryPage(emptyList(), 0, serverOrder = true)

        SiloCatalogQuery.Shape.Catalog -> catalogPage(reader, query, start, limit, fromLetter)

        else -> {
            val items = local(reader, query, fresh = start == 0 && fromLetter == null)
            val from = fromLetter?.let { localPosition(items, query, it) + start } ?: start
            val slice = if (from >= items.size) emptyList() else items.subList(from, minOf(items.size, from + limit))
            LibraryPage(slice, items.size.takeIf { fromLetter == null }, serverOrder = true)
        }
    }

    private suspend fun catalogPage(
        reader: SiloCatalogReader,
        query: LibraryQuery,
        start: Int,
        limit: Int,
        fromLetter: Char?,
    ): LibraryPage {
        val scope = scope(reader, query) ?: return LibraryPage(emptyList(), 0, serverOrder = true)
        val map = { e: JsonElement -> card(e, reader.mapper, query) }
        if (fromLetter == null) {
            val pager = pager(reader, scope.path, SiloPager.SCREEN_PAGE, fresh = start == 0)
            val shown = fill(reader, pager, scope.path, 0, start, limit, map)
            return LibraryPage(shown.items, shown.total, serverOrder = true)
        }
        val at = lettersOrNone(reader, scope)?.positionOf(fromLetter, query.orderDescending)
        val shown = if (at != null) {
            fill(
                reader,
                pager(reader, scope.path, SiloPager.SCREEN_PAGE),
                "${scope.path}\n$fromLetter",
                at,
                start,
                limit,
                map,
            )
        } else {
            // a server without letters: the letter's own titles, by name_prefix ('#' has none)
            prefixed(reader, scope.path, fromLetter)?.let { fill(reader, it, it.query, 0, start, limit, map) }
        }
        return LibraryPage(shown?.items.orEmpty(), null, serverOrder = true)
    }

    /**
     * [limit] titles to show from the grid's place [start] of a [list] that begins at Silo's place [base] (a list's start,
     * or a jump's letter). The grid asks its next page at its place after what it shows, and titles this TV hides on the
     * device (AgeFilter: what Silo's rules missed) are Silo's places but not the grid's, so each page's end is kept in
     * both units: a page from a kept end goes on from Silo's place there (any other place is Silo's own: a list's start,
     * a jump's place, a refresh). A page that shows fewer than [limit] reads on, so hidden titles never stop the grid.
     */
    @Suppress("LongParameterList") // the list, where it begins, and the grid's page
    private suspend fun fill(
        reader: SiloCatalogReader,
        pager: SiloPager,
        list: String,
        base: Int,
        start: Int,
        limit: Int,
        map: (JsonElement) -> MediaItem?,
    ): Shown {
        val key = "${reader.owner}\n$list"
        val from = if (start == 0) 0 else synchronized(lock) { ends[key]?.get(start) } ?: start
        var silo = from
        val shown = ArrayList<MediaItem>(limit)
        var total: Int? = null
        var reads = 0
        while (shown.size < limit) {
            val range = pager.read(base + silo, limit - shown.size, withTotal = true, map)
            silo += range.count
            shown += screen(range.items)
            total = range.total?.takeIf { range.totalExact }
            reads++
            if (range.end || range.count == 0 || enough(reads, shown.isNotEmpty())) break
        }
        synchronized(lock) {
            if (start == 0) ends.remove(key)
            if (ends.size >= PAGERS_MOST) ends.keys.retainAll(setOf(key))
            val kept = ends.getOrPut(key) { LinkedHashMap() }
            if (kept.size >= ENDS_MOST) kept.clear()
            kept[start + shown.size] = silo
        }
        return Shown(shown, total)
    }

    // a page has read enough after a few reads when it has titles to show; with none, it reads on up to a cap
    private fun enough(reads: Int, anyShown: Boolean) = (reads >= FILL_READS && anyShown) || reads >= FILL_MOST

    private fun prefixed(
        reader: SiloCatalogReader,
        path: String,
        letter: Char,
    ): SiloPager? {
        val prefix = letter.lowercaseChar().takeIf { it in 'a'..'z' } ?: return null
        return pager(reader, SiloPager.param(path, "name_prefix", prefix.toString()), SiloPager.SCREEN_PAGE)
    }

    private suspend fun screen(items: List<MediaItem>) = age?.screen(items) ?: items

    /** [query] as Silo reads it now, this TV's age limit as rules; null when Silo has no such list. */
    private suspend fun scope(reader: SiloCatalogReader, query: LibraryQuery): Scope? {
        val hidden = hiddenRatings(reader, query)
        val path = SiloCatalogQuery.path(query, reader.mapper.ids, hidden) ?: return null
        return Scope(path, SiloCatalogQuery.lettersBody(query, reader.mapper.ids, hidden))
    }

    /**
     * The content ratings this TV's age limit leaves out of [query]'s scope; none while it leaves nothing out. A scope
     * whose ratings can't be read goes with no rules (F, integration: E's "a failed check hides nothing"); the device's
     * AgeFilter still screens each page from the cards' own ratings, so the list shows and nothing over the limit does.
     */
    private suspend fun hiddenRatings(reader: SiloCatalogReader, query: LibraryQuery): List<String> {
        val limit = age?.hidden() ?: return emptyList()
        val ratings = try {
            filtersOf(reader, query)?.contentRatings.orEmpty()
        } catch (e: SiloError) {
            Log.i(TAG, "The scope's ratings couldn't be read (${e.failure} ${e.status}); no rules, the device screens")
            return emptyList()
        }
        return limit.excluded(ratings)
    }

    /** `catalog/filters` of [query]'s library (or kind), kept with the pagers; null for a list Silo has none of. */
    private suspend fun filtersOf(reader: SiloCatalogReader, query: LibraryQuery): SiloFilters? {
        val type = SiloCatalogQuery.type(query.kind) ?: return null
        var path = SiloPager.param(FILTERS, "type", type)
        query.libraryId?.let {
            path = SiloPager.param(
                path,
                "library_id",
                reader.mapper.ids.toNative(it, SiloIdKind.Library) ?: return null,
            )
        }
        path = SiloPager.param(path, "skip_technical", "true")
        val key = "${reader.owner}\n$path"
        synchronized(lock) { filters[key]?.takeIf { now() - it.at <= SiloPager.KEPT_FOR_MS }?.let { return it.value } }
        val read = reader.get(path).siloAs(SiloFilters.serializer())
        synchronized(lock) {
            if (filters.size >= LETTERS_MOST) filters.clear()
            filters[key] = Kept(now(), read)
        }
        return read
    }

    /**
     * The pager of [path] at [size] for the reader's profile. [fresh] (a read from the list's start) lets go of every
     * pager of that query, its letters and its ends first, so its cursors, window (Silo's insertion fence) and total are
     * now's.
     */
    private fun pager(
        reader: SiloCatalogReader,
        path: String,
        size: Int,
        fresh: Boolean = false,
    ): SiloPager = synchronized(lock) {
        val prefix = reader.owner + "\n"
        if (fresh) {
            pagers.entries.removeAll { (key, pager) -> key.startsWith(prefix) && pager.query.startsWith(path) }
            letters.keys.removeAll { it.startsWith(prefix) && it.endsWith("\n" + path) }
            ends.keys.removeAll { it.startsWith(prefix + path) }
        }
        val key = "$prefix$size\n$path"
        pagers[key] ?: run {
            if (pagers.size >= PAGERS_MOST) pagers.clear()
            SiloPager(reader::get, path, size, now).also { pagers[key] = it }
        }
    }

    // ---- the A–Z rail

    /** [scope]'s letters from Silo, kept with its pagers; null for a list not in title order. */
    private suspend fun lettersOf(reader: SiloCatalogReader, scope: Scope): SiloLetters? {
        val body = scope.letters ?: return null
        val key = "${reader.owner}\n$body\n${scope.path}"
        synchronized(lock) { letters[key]?.takeIf { now() - it.at <= SiloPager.KEPT_FOR_MS }?.let { return it.value } }
        val answer = reader.post(SiloCatalogQuery.LETTERS, body).siloAs(SiloLetters.serializer())
        synchronized(lock) {
            if (letters.size >= LETTERS_MOST) letters.clear()
            letters[key] = Kept(now(), answer)
        }
        return answer
    }

    /** [lettersOf], or null where the server has no letters to give (404, 405, 501): a jump goes by `name_prefix`. */
    private suspend fun lettersOrNone(reader: SiloCatalogReader, scope: Scope): SiloLetters? = try {
        lettersOf(reader, scope)
    } catch (e: SiloError) {
        if (e.status !in NO_LETTERS) throw e
        null
    }

    internal suspend fun knownLetters(reader: SiloCatalogReader, query: LibraryQuery): Set<Char>? =
        when (SiloCatalogQuery.shape(query)) {
            SiloCatalogQuery.Shape.None -> emptySet()
            SiloCatalogQuery.Shape.Catalog -> scope(reader, query)?.let { lettersOf(reader, it) }?.set
            else -> local(reader, query, fresh = false).mapTo(LinkedHashSet()) { railLetter(it.title) }
        }

    /** As [knownLetters]; every letter where Silo can't count them (the rail then offers them all). */
    internal suspend fun availableLetters(reader: SiloCatalogReader, query: LibraryQuery): Set<Char> =
        knownLetters(reader, query) ?: AlphabetLetters.toSet()

    /** Where a jump to [letter] lands in [query]'s list; fails for a list not in title order. */
    internal suspend fun position(
        reader: SiloCatalogReader,
        query: LibraryQuery,
        letter: Char,
    ): Int = when (SiloCatalogQuery.shape(query)) {
        SiloCatalogQuery.Shape.None -> 0

        SiloCatalogQuery.Shape.Catalog -> checkNotNull(scope(reader, query)?.let { lettersOf(reader, it) }) {
            "Silo can't place a letter in this list"
        }.positionOf(letter, query.orderDescending)

        else -> localPosition(local(reader, query, fresh = false), query, letter)
    }

    /**
     * How many titles [query] holds: the letters' total, else the screen pager's exact total, else the catalog's total
     * of a one-title read when Silo says it's exact. An estimate is no count: [SiloCountUnknown] (the count stays
     * unknown, and the grid reads on to the list's real end).
     */
    internal suspend fun count(reader: SiloCatalogReader, query: LibraryQuery): Int {
        when (SiloCatalogQuery.shape(query)) {
            SiloCatalogQuery.Shape.None -> return 0
            SiloCatalogQuery.Shape.Catalog -> Unit
            else -> return local(reader, query, fresh = false).size
        }
        val path = scope(reader, query)?.path ?: return 0
        val known = synchronized(lock) {
            val prefix = reader.owner + "\n"
            letters.entries.firstOrNull { (key, kept) ->
                key.startsWith(prefix) && key.endsWith("\n" + path) && now() - kept.at <= SiloPager.KEPT_FOR_MS
            }?.value?.value?.total?.toInt()
                ?: pagers["$prefix${SiloPager.SCREEN_PAGE}\n$path"]?.takeIf { it.totalExact }?.total
        }
        return known ?: exactTotalOf(reader, path) ?: throw SiloCountUnknown()
    }

    // ---- every id (capped)

    /** [query]'s titles in Silo's order, at most [IDS_MOST] (never a whole list). */
    internal suspend fun ids(reader: SiloCatalogReader, query: LibraryQuery): List<UUID> =
        when (SiloCatalogQuery.shape(query)) {
            SiloCatalogQuery.Shape.None -> emptyList()

            SiloCatalogQuery.Shape.Catalog -> {
                // a pager of its own: the grid's cursors stay as they are
                val path = scope(reader, query)?.path ?: return emptyList()
                val read = SiloPager(reader::get, path, SiloPager.BULK_PAGE, now)
                    .read(0, IDS_MOST, withTotal = false) { e -> card(e, reader.mapper, null) }.items
                screen(read).map { it.id }
            }

            else -> local(reader, query, fresh = false).map { it.id }
        }

    // ---- lists read whole in one answer: genres and collections

    private fun localKey(owner: String, query: LibraryQuery) = listOf(
        owner,
        query.kind,
        query.libraryId,
        query.scope,
        query.nixieAllCollections,
        query.favoritesOnly.takeIf { query.scope == LibraryScope.Collections },
    ).joinToString("\n")

    /**
     * [query]'s genres or collections by name, Z to A only when the list goes by name Z to A (a collection has no date,
     * year or length: another sort lists them A to Z). A list's first page reads it again unless it was just read.
     *
     * TV 1.2 (queue 1, the owner's box: the Collections page took 3.5 s from the server at every open): a list read
     * before for this profile and age limit shows at once on its first page, and is read again behind it
     * ([readBehind]); what changed then shows in place ([relisted]). A later page while that read runs takes what was
     * kept too. Only while its pictures' addresses are still good ([showable]): a card shows the address it was read
     * with, and Silo's are signed and run out.
     */
    private suspend fun local(
        reader: SiloCatalogReader,
        query: LibraryQuery,
        fresh: Boolean,
    ): List<MediaItem> {
        // Made by Nixie: a list of its own order, kept for the day by SiloMade
        if (SiloCatalogQuery.shape(query) == SiloCatalogQuery.Shape.Made) {
            return SiloMade.lineup(reader, { age?.hidden() }, ::screen)
        }
        val key = localKey(reader.owner, query) + "\n" + age?.hidden() // TV 1.2 (queue 1): kept per age limit too
        val most = if (fresh) LOCAL_FRESH_MS else SiloPager.KEPT_FOR_MS
        val kept = synchronized(lock) { locals[key] }
        val items = when {
            kept != null && now() - kept.at <= most -> kept.value

            kept != null && (fresh || synchronized(lock) { key in behindKeys }) && showable(kept) -> kept.value.also {
                if (fresh) readBehind(reader, query, key, it)
            }

            else -> readLocal(reader, query, key)
        }
        val byName = items.sortedWith(compareBy(NameOrder) { it.title })
        return if (query.sort == LibrarySort.Title && query.orderDescending) byName.reversed() else byName
    }

    /**
     * [query]'s genres or collections read from Silo, and kept under [key]. TV 1.5.4: read behind a list of [shown], one
     * shorter because Silo was busy or away for a part of it fails (the longer list stays).
     */
    private suspend fun readLocal(
        reader: SiloCatalogReader,
        query: LibraryQuery,
        key: String,
        shown: Int = 0,
    ): List<MediaItem> {
        var missed: SiloError? = null
        val read = when (SiloCatalogQuery.shape(query)) {
            SiloCatalogQuery.Shape.Genres -> genres(reader, query)
            else -> screen(collections(reader, query) { missed = it })
        }
        missed?.let { if (read.size < shown && it.failure in PASSING) throw it }
        val kept = keptList(read)
        synchronized(lock) {
            if (locals.size >= LOCALS_MOST && key !in locals) locals.remove(locals.keys.first())
            locals[key] = kept
        }
        return read
    }

    // a list as kept: when its pictures' signatures run out (the first of them)
    private fun keptList(read: List<MediaItem>): KeptList {
        var end = Long.MAX_VALUE
        var unread = false
        for (item in read) {
            for (url in listOfNotNull(item.posterUrl, item.thumbUrl, item.showThumbUrl, item.backdropUrl)) {
                val at = SiloImages.runsOutAt(url)
                if (at == null) unread = true else end = minOf(end, at)
            }
        }
        return KeptList(now(), read, end, unread)
    }

    /**
     * TV 1.2 (the review of queue 1): whether a kept list may show before Silo is read again: while each picture it
     * names has [PICTURE_MARGIN_MS] to go before its signature runs out, on the TV's date (and so for the page's time on
     * screen; the card's picture is asked by that address), and, when a signature's end can't be read, for
     * [SIGNED_UNREAD_KEPT_MS] after it was read. A list of pictures with no signature has no end.
     */
    private fun showable(kept: KeptList): Boolean {
        if (kept.endUnread && now() - kept.at > SIGNED_UNREAD_KEPT_MS) return false
        return kept.picturesEnd == Long.MAX_VALUE || kept.picturesEnd - wall() > PICTURE_MARGIN_MS
    }

    /**
     * TV 1.2 (queue 1): [query]'s list read again behind the one [shown] from what was kept (once at a time per list);
     * when it differs, [relisted] tells the page. A failed read keeps what was shown.
     */
    @Suppress("TooGenericExceptionCaught") // whatever failed, what was shown stays; a log line, no screen change
    private fun readBehind(
        reader: SiloCatalogReader,
        query: LibraryQuery,
        key: String,
        shown: List<MediaItem>,
    ) {
        if (!synchronized(lock) { behindKeys.add(key) }) return
        behind.launch {
            try {
                val read = readLocal(reader, query, key, shown.size)
                if (read.map(::listed) != shown.map(::listed)) relistedFlow.tryEmit(query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "A list read again behind the one shown failed (${e.javaClass.simpleName}); it stays")
            } finally {
                synchronized(lock) { behindKeys.remove(key) }
            }
        }
    }

    // what a list shows of an entry: its title and its count (a picture's address changes at every read)
    private fun listed(item: MediaItem) = Triple(item.id, item.title, item.childCount)

    private fun localPosition(
        items: List<MediaItem>,
        query: LibraryQuery,
        letter: Char,
    ): Int {
        val descending = query.sort == LibrarySort.Title && query.orderDescending
        return items.indexOfFirst { railLetter(it.title) == letter }.takeIf { it >= 0 }
            ?: NixieLibraryPaging.nearestLetter(letter, descending, items.size) { railLetter(items[it].title) }
    }

    private suspend fun genres(reader: SiloCatalogReader, query: LibraryQuery): List<MediaItem> {
        val ids = reader.mapper.ids
        return filtersOf(reader, query)?.genres.orEmpty()
            .filter { it.isNotBlank() }
            .distinct()
            .take(LOCAL_MOST)
            .map { name -> genreItem(ids.remember(SiloIdKind.Genre, name), name) }
    }

    /**
     * Silo's collections for [query]: one library's Collections tab (`library/{id}/collections`: every curated collection,
     * and the personal ones it shows); else every library's of the kind (`collections/server`, a library whose shelf
     * shows fewer than it holds read whole from its tab), and on the top bar's Collections page the profile's own too.
     * As desktop's: what was read is kept when one list, one tab or one card fails; it fails only when nothing could be
     * read. Collections can't be favourites on Silo: the heart toggle lists none. TV 1.5.4 (parity with desktop 1.23.8):
     * nothing found while a part failed is that failure, never "no collections"; [onMissed] hears of a part that failed.
     */
    private suspend fun collections(
        reader: SiloCatalogReader,
        query: LibraryQuery,
        onMissed: (SiloError) -> Unit = {},
    ): List<MediaItem> = coroutineScope {
        if (query.favoritesOnly) return@coroutineScope emptyList()
        val found = Found(reader)
        val library = query.libraryId?.let {
            reader.mapper.ids.toNative(it, SiloIdKind.Library) ?: return@coroutineScope emptyList()
        }
        if (library != null) {
            found.add(tab(reader, library), library)
            return@coroutineScope found.items
        }
        // TV 1.2 (queue 1): the profile's own collections are read beside the server's, not after them
        val own = if (query.nixieAllCollections) async { ownCollections(reader) } else null
        val shelves = shelves(reader, query, found)
        if (own == null) {
            shelves.getOrThrow()
            return@coroutineScope found.itemsOrMissed().also { found.missed?.let(onMissed) }
        }
        own.await().onSuccess { found.add(it, null, personal = true) }.onFailure { e ->
            shelves.getOrThrow() // nothing could be read: the server's failure
            val error = e as SiloError
            Log.i(TAG, "The profile's collections couldn't be read (${error.failure} ${error.status})")
            if (error.status !in NO_LISTS) found.missed = error
        }
        shelves.onFailure { found.missed = it as SiloError }
        found.itemsOrMissed().also { found.missed?.let(onMissed) }
    }

    // the profile's own collections; a refusal as a failure, anything else thrown
    private suspend fun ownCollections(reader: SiloCatalogReader): Result<List<SiloCollectionCard>> = try {
        Result.success(cardsOf(reader.get(OWN_COLLECTIONS).obj()["items"]))
    } catch (e: SiloError) {
        Result.failure(e)
    }

    /**
     * The server's collections into [found]: every library's on the top bar's page, a kind's own libraries' on its
     * Collections tab; a shelf that shows fewer than it holds, its tab (failing that, what the shelf shows). TV 1.2
     * (queue 1): the tabs are read side by side, [TABS_AT_ONCE] at most, and added in the shelves' order.
     */
    private suspend fun shelves(
        reader: SiloCatalogReader,
        query: LibraryQuery,
        found: Found,
    ): Result<Unit> = coroutineScope {
        val kinds = if (query.nixieAllCollections) null else async { libraryKinds(reader) }
        val shelves = try {
            reader.get(SERVER_COLLECTIONS).obj()["libraries"].elements().mapNotNull(::shelfOf)
        } catch (e: SiloError) {
            kinds?.cancel()
            return@coroutineScope Result.failure(e)
        }
        val ofKind = kinds?.await()
        val listed = shelves.filter { ofKind == null || ofKind[it.libraryId] == query.kind }
        val gate = Semaphore(TABS_AT_ONCE)
        val tabs = listed.map { shelf ->
            async {
                if (shelf.total <= shelf.collections.size) return@async null
                gate.withPermit { partial(found) { tab(reader, shelf.libraryId) } }
            }
        }.awaitAll()
        listed.zip(tabs).forEach { (shelf, cards) -> found.add(cards ?: shelf.collections, shelf.libraryId) }
        Result.success(Unit)
    }

    private suspend fun <T> partial(found: Found, read: suspend () -> T): T? = try {
        read()
    } catch (e: SiloError) {
        found.missed = e
        Log.i(TAG, "A library's collections couldn't be read (${e.failure} ${e.status}); its shelf is listed")
        null
    }

    // the collections a list has found, each once, at most LOCAL_MOST
    private class Found(private val reader: SiloCatalogReader) {
        private val byId = LinkedHashMap<String, MediaItem>()
        val items: List<MediaItem> get() = byId.values.toList()

        /** TV 1.5.4: a part of the list that couldn't be read (the last one). */
        @Volatile
        var missed: SiloError? = null

        fun itemsOrMissed(): List<MediaItem> = items.also { if (it.isEmpty()) missed?.let { e -> throw e } }

        fun add(
            cards: List<SiloCollectionCard>,
            library: String?,
            personal: Boolean = false,
        ) = cards.forEach { card ->
            if (byId.size < LOCAL_MOST && card.id !in byId) {
                val source = if (personal || card.creatorProfileId != null) USER else LIBRARY
                byId[card.id] = collectionItem(reader, card, source, card.libraryId ?: library)
            }
        }
    }

    // each library's kind, by Silo's own library id
    private suspend fun libraryKinds(reader: SiloCatalogReader): Map<String, LibraryKind> =
        libraries(reader).associate { (library, own) -> own.id to library.kind }

    // a library's tab: its curated collections, then the cards of its groups (a card that doesn't fit is left out)
    private suspend fun tab(reader: SiloCatalogReader, library: String): List<SiloCollectionCard> {
        val tab = reader.get("/api/v2/library/${segment(library)}/collections").obj()
        val grouped = tab["groups"].elements().flatMap { (it as? JsonObject)?.get("collections").elements() }
        val ungrouped = (tab["ungrouped"] as? JsonObject)?.get("collections")
        return cardsOf(tab["collections"]) + cardsOf(JsonArray(grouped)) + cardsOf(ungrouped)
    }

    companion object {
        private const val NANOS_PER_MS = 1_000_000L
        private const val PAGERS_MOST = 32
        private const val LETTERS_MOST = 32
        private const val LOCALS_MOST = 8
        private const val TAG = "SiloBrowse"
        private const val FILTERS = "/api/v2/catalog/filters"

        /** Reads a page makes while this TV hides titles Silo's rules missed: a few, more while it has none to show. */
        private const val FILL_READS = 5
        private const val FILL_MOST = 50

        /** Page ends kept for one list. */
        private const val ENDS_MOST = 512

        /** The answers of a server that has no `catalog/letters`. */
        private val NO_LETTERS = setOf(404, 405, 501)

        /** TV 1.5.4: a Silo without the profile's own collections, or a profile that may not have any: none, no failure. */
        private val NO_LISTS = setOf(403, 404, 405, 501)

        /** TV 1.5.4: failures that pass by themselves. */
        private val PASSING = setOf(SiloFailure.Busy, SiloFailure.Unreachable)

        /** A list's first page reads its genres or collections again unless they were read this recently. */
        private const val LOCAL_FRESH_MS = 3_000L

        /** TV 1.2 (the review): a kept list shows at once only while its pictures have this long to go ([showable]). */
        internal const val PICTURE_MARGIN_MS = 15 * 60_000L

        /** TV 1.2 (the review): a kept list whose pictures' signatures can't be read shows at once this long at most. */
        internal const val SIGNED_UNREAD_KEPT_MS = 5 * 60_000L

        /** The most genres or collections listed (desktop's 5,000). */
        const val LOCAL_MOST = 5_000

        /** The most ids [ids] gives (five bulk pages). */
        const val IDS_MOST = 1_000

        /** The most titles of a collection or box set listed (five bulk pages). */
        const val MEMBERS_MOST = 1_000

        /** Favourites listed: films and shows (as Glacier's 600), and episodes. */
        const val FAVORITES_MOST = 600
        const val FAVORITE_EPISODES_MOST = 200

        /** How long the libraries (and which have box sets) are kept, as desktop. */
        private const val LIBRARIES_KEPT_MS = 5 * 60_000L

        /** The prefix of a box set's native id in the id map (desktop's, as SiloMapper.boxSetId writes it). */
        const val BOX_SET = "boxset:"

        internal const val LIBRARY = "library"
        internal const val USER = "user"
        internal const val BOXSET = "boxset"

        private const val SEEN_MOST = 4_096

        /** TV 1.2 (queue 1): the libraries' Collections tabs read at once for the Collections page. */
        const val TABS_AT_ONCE = 4

        // TV 1.2 (queue 1): see relisted
        private val relistedFlow = MutableSharedFlow<LibraryQuery>(
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        /**
         * TV 1.2 (queue 1): a list shown from what was kept and read again behind it ([local]) came back different: its
         * query, so the page showing the same list ([sameList]) loads it again in place.
         */
        val relisted: SharedFlow<LibraryQuery> = relistedFlow.asSharedFlow()

        /** [relisted], for the list a page shows now ([shown]: its query then) only. */
        fun relistedAs(shown: () -> LibraryQuery): Flow<LibraryQuery> = relisted.filter { sameList(it, shown()) }

        /** Whether [a] and [b] list the same genres or collections (as [localKey] keeps them), whatever their order. */
        fun sameList(a: LibraryQuery, b: LibraryQuery): Boolean =
            a.kind == b.kind && a.libraryId == b.libraryId && a.scope == b.scope &&
                a.nixieAllCollections == b.nixieAllCollections && a.favoritesOnly == b.favoritesOnly
        private const val SERVER_COLLECTIONS = "/api/v2/collections/server"
        private const val OWN_COLLECTIONS = "/api/v2/collections"

        private val seen = ConcurrentHashMap<UUID, SiloSeenCollection>()
        private val libraryCache = ConcurrentHashMap<String, Pair<Long, List<Pair<Library, SiloUserLibrary>>>>()

        /** Tests: nothing kept from another test. */
        internal fun forgetAll() {
            seen.clear()
            libraryCache.clear()
        }

        /** A collection seen in a list (C's details can show it without a request); null when not seen this run. */
        fun seenCollection(id: UUID): SiloSeenCollection? = seen[id]

        private fun see(id: UUID, collection: SiloSeenCollection) {
            if (seen.size >= SEEN_MOST) seen.clear()
            seen[id] = collection
        }

        private fun segment(text: String) = SiloPager.escape(text)

        /** One card of a catalog list as Glacier's model; null when it isn't a card (counted all the same). */
        internal fun card(
            e: JsonElement,
            mapper: SiloMapper,
            query: LibraryQuery?,
        ): MediaItem? {
            val card = runCatching { e.siloAs(SiloCard.serializer()) }.getOrNull() ?: return null // Malformed
            val item = mapper.item(card)
            if (query == null || !query.grouped) return item
            val entry = IndexEntry(
                id = item.id,
                name = item.title,
                addedMonth = monthOf((e as? JsonObject)?.text("added_at")),
                year = item.year,
                rating = item.communityRating,
                runtimeMs = item.runtimeMs,
            )
            return item.copy(group = ListArrangement.group(entry, query.sort))
        }

        /** "2026-11-28T12:08:12Z" as year * 12 + month - 1 (IndexEntry.addedMonth); null when it isn't a date. */
        internal fun monthOf(text: String?): Int? {
            val t = text?.trim()?.takeIf { it.length >= MONTH_CHARS && it[YEAR_CHARS] == '-' } ?: return null
            val year = t.substring(0, YEAR_CHARS).toIntOrNull() ?: return null
            val month = t.substring(YEAR_CHARS + 1, MONTH_CHARS).toIntOrNull()?.takeIf { it in 1..MONTHS }
            month ?: return null
            return year * MONTHS + month - 1
        }

        private const val YEAR_CHARS = 4
        private const val MONTH_CHARS = 7
        private const val MONTHS = 12

        /** A list entry that is only a name ([SiloMade]). */
        internal fun plainItem(id: UUID, name: String): MediaItem = genreItem(id, name)

        private fun genreItem(id: UUID, name: String) = MediaItem(
            id = id,
            kind = ItemKind.Genre,
            title = name,
            sortName = null,
            year = null,
            communityRating = null,
            officialRating = null,
            runtimeMinutes = null,
            genres = emptyList(),
            overview = null,
            parentTitle = null,
            seasonNumber = null,
            episodeNumber = null,
            progress = null,
            remainingMinutes = null,
            unwatchedCount = null,
            isFavorite = false,
            played = false,
            childCount = null,
            quality = null,
            posterUrl = null,
            thumbUrl = null,
            backdropUrl = null,
        )

        /** A collection's card as Glacier's model, kept as seen ([seenCollection]) with its [source] and [library]. */
        internal fun collectionItem(
            reader: SiloCatalogReader,
            card: SiloCollectionCard,
            source: String,
            library: String?,
        ): MediaItem {
            val id = if (source == BOXSET) reader.mapper.boxSetId(card.id) else reader.mapper.collectionId(card.id)
            val poster = SiloImages.resolve(reader.siloUrl, card.posterUrl)
            val backdrop = SiloImages.resolve(reader.siloUrl, card.backdropUrl)
            val item = genreItem(id, card.title ?: card.name ?: "").copy(
                kind = ItemKind.Collection,
                year = card.firstYear,
                overview = (card.overview ?: card.description)?.takeIf { it.isNotBlank() },
                childCount = card.itemCount ?: card.movieCount,
                posterUrl = poster,
                thumbUrl = backdrop,
                backdropUrl = backdrop,
            )
            see(id, SiloSeenCollection(source, library, item))
            return item
        }

        // ---- libraries

        internal suspend fun libraries(reader: SiloCatalogReader): List<Pair<Library, SiloUserLibrary>> {
            val now = System.nanoTime() / NANOS_PER_MS
            libraryCache[reader.owner]?.takeIf { now - it.first <= LIBRARIES_KEPT_MS }?.let { return it.second }
            val read = reader.get("/api/v2/user/libraries").siloAs(SiloUserLibraries.serializer()).items
                .sortedBy { it.sortOrder }
                .mapNotNull { l ->
                    reader.mapper.library(SiloLibrary(l.id, l.name, l.type, l.posterUrl, l.sortOrder))?.let { it to l }
                }
            libraryCache[reader.owner] = now to read
            return read
        }

        /**
         * The profile's libraries (`user/libraries`) in Silo's order, as Glacier's models (books, audiobooks, manga and
         * podcasts left out), kept five minutes. For stream B's views hook.
         */
        suspend fun libraries(silo: SiloSession): List<Library> = libraries(SiloCatalogReader.of(silo)).map { it.first }

        // ---- counts (HomeRepository's)

        /**
         * A library's titles: the catalog's total of a one-title read when Silo says it's exact ([SiloCountUnknown]
         * otherwise: no count); 0 for a kind Silo has none of on TV.
         */
        suspend fun count(
            silo: SiloSession,
            libraryId: UUID,
            kind: LibraryKind,
        ): Int = count(SiloCatalogReader.of(silo), libraryId, kind)

        internal suspend fun count(
            reader: SiloCatalogReader,
            libraryId: UUID,
            kind: LibraryKind,
        ): Int {
            val type = SiloCatalogQuery.type(kind) ?: return 0
            val library = reader.mapper.ids.toNative(libraryId, SiloIdKind.Library) ?: return 0
            var path = SiloPager.param(SiloCatalogQuery.CATALOG, "library_id", library)
            path = SiloPager.param(path, "type", type)
            return exactTotalOf(reader, path) ?: throw SiloCountUnknown()
        }

        /** The catalog's total of [path] (one title read), when Silo says it's exact; null for an estimate. */
        internal suspend fun exactTotalOf(reader: SiloCatalogReader, path: String): Int? {
            val root = reader.get(SiloPager.param(path, "limit", "1")).obj()
            if ((root["total_exact"] as? JsonPrimitive)?.booleanOrNull != true) return null
            return (root["total"] as? JsonPrimitive)?.content?.toLongOrNull()
                ?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt()
        }

        // ---- favourites (FavoritesRepository's)

        /** The favourites page: films and shows, and episodes, each by title (Silo has no music on TV). */
        suspend fun favorites(silo: SiloSession, ageFilter: AgeFilter?): Favorites =
            favorites(SiloCatalogReader.of(silo), ageFilter)

        internal suspend fun favorites(reader: SiloCatalogReader, ageFilter: AgeFilter?): Favorites {
            suspend fun read(type: String, most: Int): List<MediaItem> {
                var path = SiloPager.param(SiloCatalogQuery.CATALOG, "source", "favorites")
                path = SiloPager.param(path, "type", type)
                path = SiloPager.param(path, "sort", "title")
                path = SiloPager.param(path, "image_size", SiloCatalogQuery.IMAGE_SIZE)
                return SiloPager(reader::get, path, SiloPager.BULK_PAGE)
                    .read(0, most, withTotal = false) { card(it, reader.mapper, null) }.items
            }
            val all = read("video", FAVORITES_MOST) + read("episode", FAVORITE_EPISODES_MOST)
            val items = ageFilter?.screen(all) ?: all
            return Favorites(
                movies = items.filter { it.kind == ItemKind.Movie },
                shows = items.filter { it.kind == ItemKind.Series },
                episodes = items.filter { it.kind == ItemKind.Episode },
            )
        }

        // ---- a collection's titles (DetailRepository.collectionItems)

        /** The titles of the collection or box set [id] in release order (a box set: its own), at most [MEMBERS_MOST]. */
        suspend fun collectionItems(
            silo: SiloSession,
            id: UUID,
            ageFilter: AgeFilter?,
        ): List<MediaItem> {
            val reader = SiloCatalogReader.of(silo)
            val screen: suspend (List<MediaItem>) -> List<MediaItem> = { ageFilter?.screen(it) ?: it }
            val native = silo.ids.toNative(id, SiloIdKind.Collection)
            native?.let { SiloMade.members(reader, it, screen) }?.let { return it }
            return screen(collectionItems(reader, id))
        }

        internal suspend fun collectionItems(reader: SiloCatalogReader, id: UUID): List<MediaItem> {
            val native = reader.mapper.ids.toNative(id, SiloIdKind.Collection) ?: return emptyList()
            if (native.startsWith(BOX_SET)) return boxSetItems(reader, id, native.removePrefix(BOX_SET))
            val sources = when (seen[id]?.source) {
                USER -> listOf("user_collection")
                LIBRARY -> listOf("library_collection")
                else -> listOf("library_collection", "user_collection")
            }
            for (source in sources) {
                var path = SiloPager.param(SiloCatalogQuery.CATALOG, "source", source)
                path = SiloPager.param(path, "collection_id", native)
                path = SiloPager.param(path, "sort", "release_date")
                path = SiloPager.param(path, "image_size", SiloCatalogQuery.IMAGE_SIZE)
                try {
                    return SiloPager(reader::get, path, SiloPager.BULK_PAGE)
                        .read(0, MEMBERS_MOST, withTotal = false) { card(it, reader.mapper, null) }.items
                } catch (e: SiloError) {
                    if (e.status != NOT_FOUND || source == sources.last()) throw e // not of this source: the next
                }
            }
            return emptyList()
        }

        /**
         * A box set's movies (`catalog/box-sets/{id}`, which needs its library): the library it was seen in, else each
         * movie library with box sets on until one has it. None when no library has it (a 404).
         */
        private suspend fun boxSetItems(
            reader: SiloCatalogReader,
            id: UUID,
            boxSet: String,
        ): List<MediaItem> {
            val known = seen[id]?.libraryId
            known?.let { library -> boxSetIn(reader, boxSet, library)?.let { return it } }
            val others = libraries(reader)
                .filter { (library, own) ->
                    library.kind == LibraryKind.Movies && own.boxSetsEnabled && own.id != known
                }
            for ((_, library) in others) boxSetIn(reader, boxSet, library.id)?.let { return it }
            return emptyList()
        }

        // a box set's movies in [library]; null when that library has no such box set (a 404)
        private suspend fun boxSetIn(
            reader: SiloCatalogReader,
            boxSet: String,
            library: String,
        ): List<MediaItem>? {
            val path = "/api/v2/catalog/box-sets/${segment(boxSet)}?library_id=${segment(library)}" +
                "&image_size=${SiloCatalogQuery.IMAGE_SIZE}"
            return try {
                reader.get(path).siloAs(SiloBoxSetDetail.serializer()).items.take(MEMBERS_MOST).map(reader.mapper::item)
            } catch (e: SiloError) {
                if (e.status != NOT_FOUND) throw e
                null
            }
        }

        /**
         * Box sets whose name (or two of whose movies) match [q] (`catalog/box-sets?q=`, at most 20), as collections that
         * open by [collectionItems]. Silo lists box sets only this way. For stream C's search.
         */
        suspend fun boxSets(
            silo: SiloSession,
            q: String,
            libraryId: UUID? = null,
            limit: Int = BOX_SETS_MOST,
        ): List<MediaItem> = boxSets(SiloCatalogReader.of(silo), q, libraryId, limit)

        internal suspend fun boxSets(
            reader: SiloCatalogReader,
            q: String,
            libraryId: UUID?,
            limit: Int,
        ): List<MediaItem> {
            val text = q.trim().take(Q_MOST).takeIf { it.isNotEmpty() } ?: return emptyList()
            var path = SiloPager.param("/api/v2/catalog/box-sets", "q", text)
            libraryId?.let {
                val library = reader.mapper.ids.toNative(it, SiloIdKind.Library) ?: return emptyList()
                path = SiloPager.param(path, "library_id", library)
            }
            path = SiloPager.param(path, "limit", limit.coerceIn(1, BOX_SETS_MOST).toString())
            return reader.get(path).siloAs(SiloBoxSetList.serializer()).items.map { set ->
                reader.mapper.boxSet(set).also { see(it.id, SiloSeenCollection(BOXSET, set.libraryId, it)) }
            }
        }

        private const val NOT_FOUND = 404
        private const val BOX_SETS_MOST = 20
        private const val Q_MOST = 200
    }
}
