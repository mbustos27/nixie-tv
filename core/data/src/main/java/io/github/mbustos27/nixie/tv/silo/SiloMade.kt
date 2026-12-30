// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("TooManyFunctions")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.jellyfin.runSuspendCatching
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.NixieHoliday
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.IsoFields
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray

/** The kinds of "Made by Nixie" collections the TV makes; [key] is saved in the id map, so it never changes. */
enum class NixieMadeKind(val key: String) {
    /** The unwatched rest of a box set a watched film is in; its argument is that film. */
    NextIn("next"),

    /** Silo's titles like one watched lately; its argument is that title. */
    MoreLike("like"),

    /** An open holiday's picks; its argument is the holiday's key. */
    Seasonal("season"),
    Acclaimed("acclaimed"),
    Short("short"),
    Unfinished("unfinished"),

    /** One of [NixieMadeCatalog]; its argument is the category's id. */
    Category("category"),
}

/** The names of the collections, in the app's language (the app installs its strings: [SiloMade.words]). */
interface NixieMadeWords {
    /** [name]: the title or box set it is about, the holiday's key or the category's id; "" for the others. */
    fun title(kind: NixieMadeKind, name: String): String

    /** What the collection is made by, as a fact. */
    fun reason(kind: NixieMadeKind, name: String): String
}

/** A history entry's play (`/api/v2/history`: a catalog card with `watch`). */
@Serializable
internal data class SiloHistoryFacts(val watch: Watch? = null) {
    @Serializable
    data class Watch(@SerialName("watched_at") val watchedAt: String? = null)
}

/**
 * TV: desktop's "Made by Nixie" collections on a Silo profile, a tab of the Collections page. Desktop makes them from
 * its index of the whole library, which the TV doesn't read; here Silo filters and sorts, with a few small lists a day:
 * - **What was watched** ([history]) is one page of the profile's own history: what Next in and More like start from,
 *   the unfinished series, and the genres the categories are picked by.
 * - **The lineup** ([lineup]) is made once a day for a profile and its age limit, at most [AT_ONCE] requests at once,
 *   and kept for the day; it is made to its end when the tab is left meanwhile. When the pictures' addresses run out,
 *   only the tiles' own titles are read again. The categories change by the week. A collection that can't be read is
 *   left out alone; a history that can't be, or nothing made with something unread, fails the tab.
 * - **A collection's titles** ([members]) are read again when it opens, so what was watched meanwhile shows. One that
 *   left the list since the lineup was made is read by itself and keeps its place, shown as it is now.
 * - Each is a Collection to the rest of the app, its id kept in the id map as `nixie-made:<kind>:<argument>`, so it
 *   opens again after a restart. Nothing is written to Silo, and nothing about it leaves the TV.
 */
object SiloMade {
    const val PREFIX = "nixie-made:"

    /** Requests under way at once. */
    const val AT_ONCE = 3

    /** Titles of a pick (Acclaimed, Under 90 minutes), desktop's most, and of any other collection. */
    const val PICKS_MOST = 20
    const val TITLES_MOST = 40

    /** The fewest titles: a pick, More like, a category. Next in needs one. */
    const val PICKS_FEWEST = 3
    const val LIKE_FEWEST = 5
    const val CATEGORY_FEWEST = 8

    const val LIKES_MOST = 3
    const val NEXT_MOST = 2
    const val CATEGORIES_MOST = 6

    /** What is tried for them at most, so a small library doesn't cost a request for every category. */
    const val ANCHORS_TRIED = 6
    const val CATEGORIES_TRIED = 15

    /** Acclaimed: this rating or more. */
    const val ACCLAIMED = 7.5
    const val SHORT_FROM = 60
    const val SHORT_UNDER = 90

    /** Unfinished: this many episodes watched, none for so many days, and less than this share of the show. */
    const val STARTED_EPISODES = 3
    const val LEFT_DAYS = 30L
    const val NEARLY_ALL = 0.9

    /** A rating with nothing behind it (no critics' score, fewer tags than this) counts this much less. */
    const val TAGS_BACKING = 5
    const val UNBACKED = 1.5

    private const val HISTORY_MOST = 200
    private const val HISTORY_LESS = 100
    private const val UNPROCESSABLE = 422
    private const val CATALOG_READ = 100
    private const val SIMILAR_READ = 50
    private const val WEEK_SWAY = 0.15
    private const val TAG = "SiloMade"

    /** A lineup with something unread, before it is made again: long, for a server that is having a bad day. */
    private const val PARTIAL_KEPT_MS = 60 * 60_000L

    /** Tiles' pictures: read again this near their addresses' end, and never sooner than this after the last time. */
    private const val PICTURES_LEFT_MS = 60_000L
    private const val PICTURES_EVERY_MS = 5 * 60_000L

    /** Titles that left a list, read by themselves when it opens; past these they are let go. */
    private const val LEFT_READ = 9
    private const val OWNERS_KEPT = 4
    private const val NANOS_PER_MS = 1_000_000L
    private const val HASH_STEPS = 1_000
    private const val CATALOG = SiloCatalogQuery.CATALOG
    private const val PICTURES = "image_size=${SiloCatalogQuery.IMAGE_SIZE}"

    /** Silo's answers that mean "none here", not "try again". */
    private val NONE = setOf(400, 403, 404, 405, 422, 501)

    /** Kinds whose titles are all unwatched: watched ones don't count to the fewest. */
    private val UNWATCHED = setOf(
        NixieMadeKind.NextIn,
        NixieMadeKind.MoreLike,
        NixieMadeKind.Acclaimed,
        NixieMadeKind.Short,
    )

    /** The app's names; English kinds until the app sets its own (and in tests). */
    @Volatile
    var words: NixieMadeWords = object : NixieMadeWords {
        override fun title(kind: NixieMadeKind, name: String) = "${kind.key} $name".trim()

        override fun reason(kind: NixieMadeKind, name: String) = ""
    }

    /** The clock (ms since 1970); tests set their own. */
    internal var now: () -> Long = System::currentTimeMillis

    /** Which collection: its kind and what it is about. */
    internal data class Key(val kind: NixieMadeKind, val argument: String = "") {
        val native: String get() = "$PREFIX${kind.key}:$argument"

        companion object {
            fun of(native: String): Key? {
                if (!native.startsWith(PREFIX)) return null
                val rest = native.removePrefix(PREFIX)
                val kind = NixieMadeKind.entries.firstOrNull { it.key == rest.substringBefore(':') } ?: return null
                return Key(kind, rest.substringAfter(':', ""))
            }
        }
    }

    /** A collection made: the name it is about, and its titles. */
    private class Made(
        val key: Key,
        val name: String,
        val items: List<MediaItem>,
    )

    private class Lineup(
        val day: LocalDate,
        val made: List<Made>,
        val goodUntil: Long,
        val madeAt: Long,
    ) {
        /** Each collection's face: its title whose pictures the tile shows; read again as their addresses run out. */
        @Volatile
        var faces: Map<Key, MediaItem> = emptyMap()

        @Volatile
        var facesAt: Long = madeAt
    }

    private class Watched(val card: SiloCard, val at: Instant?)

    private val lineups = ConcurrentHashMap<String, Lineup>()
    private val ids: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
    private val making = Mutex()
    private val makings = ConcurrentHashMap<String, Deferred<Lineup?>>()
    private val facing = Mutex()

    /** Where a lineup is made: leaving the tab doesn't throw away what the server already answered. */
    private val behind = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Tests: nothing kept. */
    internal fun forget() {
        makings.values.forEach { it.cancel() }
        makings.clear()
        lineups.clear()
        ids.clear()
        now = System::currentTimeMillis
    }

    /** Tests: every making under way is over. */
    internal suspend fun settle() = makings.values.forEach { it.join() }

    /** Whether [id] is one of these: its page has no favorite and no mark-all, and its titles no release order. */
    fun isMade(id: UUID): Boolean = id in ids

    // ---- the hooks' entry points

    /** Today's collections for the reader's profile, in their order; [limitNow] is the age limit [screen] goes by. */
    internal suspend fun lineup(
        reader: SiloCatalogReader,
        limitNow: suspend () -> Any?,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): List<MediaItem> {
        val lineup = today(reader, limitNow, screen)
        freshFaces(reader, lineup)
        return lineup.made.map { tile(reader, it.key, it.name, it.items, lineup.faces[it.key]) }
    }

    /** The card of the collection [native] for its page; null when it isn't one of these. */
    internal suspend fun card(reader: SiloCatalogReader, native: String): MediaItem? {
        val key = Key.of(native) ?: return null
        val name = kept(reader)?.firstOrNull { it.key == key }?.name ?: nameOf(reader, key)
        return tile(reader, key, name, emptyList(), null)
    }

    /** The titles of the collection [native] now; null when it isn't one of these. */
    internal suspend fun members(
        reader: SiloCatalogReader,
        native: String,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): List<MediaItem>? {
        val key = Key.of(native) ?: return null
        val before = kept(reader)?.firstOrNull { it.key == key }?.items
        val live = read(reader, key)?.second?.distinctBy { it.id }.orEmpty()
        if (before == null) return screen(live).take(most(key.kind))
        val here = live.mapTo(HashSet()) { it.id }
        val left = titles(reader, before.map { it.id }.filter { it !in here }.take(LEFT_READ))
        return screen(settled(before, live, left, most(key.kind)))
    }

    /**
     * [live] with the places the titles had [before] (a card the user left from is where it was): one that [left] the
     * list since (watched, started) is shown as it is now, one the server no longer gives goes, new ones come after.
     */
    private fun settled(
        before: List<MediaItem>,
        live: List<MediaItem>,
        left: List<MediaItem>,
        most: Int,
    ): List<MediaItem> {
        val byId = (live + left).associateBy { it.id }
        val known = before.mapNotNull { byId[it.id] }
        val had = known.mapTo(HashSet()) { it.id }
        return known + live.filter { it.id !in had }.take((most - known.size).coerceAtLeast(0))
    }

    /** These titles as Silo has them now, a few at once; one it doesn't give, or marked Not interested, is left out. */
    @Suppress("TooGenericExceptionCaught") // a title that can't be read is left out, the others stay
    private suspend fun titles(reader: SiloCatalogReader, ids: List<UUID>): List<MediaItem> = coroutineScope {
        val gate = Semaphore(AT_ONCE)
        ids.mapNotNull { reader.mapper.ids.toNative(it, SiloIdKind.Item) }.map { contentId ->
            async {
                try {
                    gate.withPermit { cardOf(reader.get("$CATALOG/items/${SiloPager.escape(contentId)}?$PICTURES")) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.i(TAG, "A title couldn't be read again (${SiloRows.why(e)})")
                    null
                }
            }
        }.awaitAll().filterNotNull().filter { it.userState?.notInterested != true }.map(reader.mapper::item)
    }

    private fun most(kind: NixieMadeKind) =
        if (kind == NixieMadeKind.Acclaimed || kind == NixieMadeKind.Short) PICKS_MOST else TITLES_MOST

    // ---- the day's lineup

    private fun date(): LocalDate = Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault()).toLocalDate()

    // the profile's lineup of today, whatever the age limit it was made under (its titles are screened again)
    private fun kept(reader: SiloCatalogReader): List<Made>? =
        lineups.entries.firstOrNull { (key, lineup) -> key.startsWith(reader.owner + "\n") && lineup.day == date() }
            ?.value?.made

    private suspend fun today(
        reader: SiloCatalogReader,
        limitNow: suspend () -> Any?,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): Lineup {
        val limit = limitNow()
        val key = "${reader.owner}\n$limit"
        fun good() = lineups[key]?.takeIf { it.day == date() && it.goodUntil > now() }
        good()?.let { return it }
        val made = making.withLock {
            good()?.let { return it }
            makings[key]?.takeIf { it.isActive } ?: behind.async {
                val same = SameLimit(limit, limitNow, screen)
                // a making that failed says nothing once the limit changed: made again too
                val lineup = runSuspendCatching { make(reader, same::screen) }
                    .getOrElse { if (same.changed || limitNow() != limit) null else throw it }
                lineup?.takeIf { !same.changed }?.also {
                    if (lineups.size >= OWNERS_KEPT) lineups.clear()
                    lineups.keys.removeAll { kept -> kept.startsWith(reader.owner + "\n") }
                    lineups[key] = it
                }
            }.also { makings[key] = it }
        }
        // null: the limit changed meanwhile, so it is made again under the one now
        return made.await() ?: today(reader, limitNow, screen)
    }

    /**
     * The age limit a making began with. A making goes on when its page is left, and [by] screens by whoever is signed in
     * at that moment: under another limit it lets nothing through, and what was made is not kept.
     */
    private class SameLimit(
        private val limit: Any?,
        private val limitNow: suspend () -> Any?,
        private val by: suspend (List<MediaItem>) -> List<MediaItem>,
    ) {
        @Volatile
        var changed = false
            private set

        suspend fun screen(items: List<MediaItem>): List<MediaItem> {
            if (limitNow() != limit) changed = true
            val shown = if (changed) emptyList() else by(items)
            if (limitNow() != limit) changed = true
            return if (changed) emptyList() else shown
        }
    }

    private suspend fun make(reader: SiloCatalogReader, screen: suspend (List<MediaItem>) -> List<MediaItem>): Lineup =
        coroutineScope {
            val began = System.nanoTime()
            val run = Run(reader, screen)
            val history = history(reader)
            // a title over the TV's age limit names no collection
            val allowed = screen(history.map { reader.mapper.item(it.card) }).mapTo(HashSet()) { it.id }
            val anchors = history.filter { stage(it.card) > 0 || it.at != null }
                .filter { reader.mapper.idOf(it.card) in allowed }
            run.names = anchors.associate { it.card.contentId to it.card.title }
            val next = async { run.some(nextKeys(anchors), NEXT_MOST, fewest = 1) }
            val likes = async { run.some(likeKeys(anchors), LIKES_MOST, LIKE_FEWEST) }
            val seasons = NixieHoliday.inSeason(date()).map { Key(NixieMadeKind.Seasonal, it.key) }
                .map { async { run.one(it, PICKS_FEWEST) } }
            val acclaimed = async { run.one(Key(NixieMadeKind.Acclaimed), PICKS_FEWEST) }
            val short = async { run.one(Key(NixieMadeKind.Short), PICKS_FEWEST) }
            val unfinished = run.of(Key(NixieMadeKind.Unfinished), "", unfinished(reader, history), 1)
            val categories = async { run.categories(ranked(history.map { it.card }, week())) }
            val like = likes.await()
            val made = distinct(
                next.await() + like.take(1) + seasons.awaitAll() + acclaimed.await() + short.await() + like.drop(1) +
                    unfinished + categories.await(),
            )
            val took = (System.nanoTime() - began) / NANOS_PER_MS
            Log.i(TAG, "Made by Nixie: ${made.size} collections in $took ms${if (run.failed) ", some unread" else ""}")
            // nothing to show with something unread is a failure (the page's Retry), not an empty tab
            run.failure?.takeIf { made.isEmpty() }?.let { throw it }
            val until = if (run.failed) now() + PARTIAL_KEPT_MS else Long.MAX_VALUE
            Lineup(date(), made, until, now()).also { it.faces = faces(made) }
        }

    // two anchors in one box set make one Next in
    private fun distinct(made: List<Made?>): List<Made> =
        made.filterNotNull().distinctBy { it.key.kind to it.items.mapTo(HashSet()) { item -> item.id } }

    // each with its first title with a poster that no other one shows already
    private fun faces(made: List<Made>): Map<Key, MediaItem> {
        val shown = HashSet<UUID>()
        return buildMap {
            made.forEach { m ->
                val withPoster = m.items.filter { it.posterUrl != null }
                val face = withPoster.firstOrNull { it.id !in shown } ?: withPoster.firstOrNull() ?: return@forEach
                shown += face.id
                put(m.key, face)
            }
        }
    }

    /** The faces whose pictures' addresses run out, read again: the lineup itself is not made again for them. */
    private suspend fun freshFaces(reader: SiloCatalogReader, lineup: Lineup) {
        fun due() = now() - lineup.facesAt >= PICTURES_EVERY_MS
        if (!due()) return
        facing.withLock {
            if (!due()) return
            val ending = lineup.faces.values.filter { face ->
                listOfNotNull(face.posterUrl, face.thumbUrl, face.backdropUrl).any { url ->
                    val end = SiloImages.runsOutAt(url) ?: 0
                    end != Long.MAX_VALUE && end - PICTURES_LEFT_MS <= now()
                }
            }
            if (ending.isEmpty()) return
            val fresh = titles(reader, ending.map { it.id }.distinct()).associateBy { it.id }
            lineup.faces = lineup.faces.mapValues { (_, face) -> fresh[face.id] ?: face }
            lineup.facesAt = now()
        }
    }

    /** One making of the lineup: its requests a few at once, and whether one failed for now. */
    private class Run(
        private val reader: SiloCatalogReader,
        private val screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ) {
        private val gate = Semaphore(AT_ONCE)

        /** The first collection's failure, when one couldn't be read. */
        @Volatile
        var failure: Exception? = null
        val failed: Boolean get() = failure != null

        /** The names of the titles the collections start from, by content id. */
        var names: Map<String, String> = emptyMap()

        suspend fun of(
            key: Key,
            name: String,
            items: List<MediaItem>,
            fewest: Int,
        ): Made? {
            val shown = screen(items.distinctBy { it.id }).take(most(key.kind))
            val unwatched = shown.count { !it.played }
            val counted = if (key.kind in UNWATCHED) unwatched else shown.size
            // a category says "not watched yet first": one all watched has nothing to say
            return Made(key, name, shown).takeIf { counted >= fewest && unwatched > 0 }
        }

        @Suppress("TooGenericExceptionCaught") // one collection that fails is left out, the others stay
        suspend fun one(key: Key, fewest: Int): Made? = try {
            gate.withPermit { read(reader, key) }?.let { (name, items) ->
                of(key, name.ifEmpty { names[key.argument].orEmpty() }, items, fewest)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (failure == null) failure = e
            Log.i(TAG, "A ${key.kind.key} collection couldn't be read (${SiloRows.why(e)})")
            null
        }

        /** The first [most] of [keys] that have enough titles, a few read at a time. */
        suspend fun some(
            keys: List<Key>,
            most: Int,
            fewest: Int,
        ): List<Made> = coroutineScope {
            val found = ArrayList<Made>()
            for (few in keys.chunked(AT_ONCE)) {
                if (found.size >= most) break
                found += few.map { async { one(it, fewest) } }.awaitAll().filterNotNull()
            }
            distinct(found).take(most)
        }

        /** The first [CATEGORIES_MOST] categories with enough titles, one of a family. */
        suspend fun categories(ranked: List<NixieMadeCategory>): List<Made> = coroutineScope {
            val found = LinkedHashMap<String, Made>()
            var left = ranked
            var tried = 0
            while (found.size < CATEGORIES_MOST && left.isNotEmpty() && tried < CATEGORIES_TRIED) {
                val few = left.distinctBy { it.family }.take(AT_ONCE)
                tried += few.size
                few.map { c -> async { one(Key(NixieMadeKind.Category, c.id), CATEGORY_FEWEST)?.let { c to it } } }
                    .awaitAll().filterNotNull().forEach { (c, made) -> found[c.family] = made }
                left = left.filter { it !in few && it.family !in found }
            }
            found.values.take(CATEGORIES_MOST)
        }
    }

    // ---- what each is made of

    private fun nextKeys(anchors: List<Watched>) = anchors.filter { it.card.type == "movie" }.take(ANCHORS_TRIED)
        .map { Key(NixieMadeKind.NextIn, it.card.contentId) }

    private fun likeKeys(anchors: List<Watched>) =
        anchors.take(ANCHORS_TRIED).map { Key(NixieMadeKind.MoreLike, it.card.contentId) }

    // the year's week as a number: the categories stay a week
    private fun week(): Int =
        date().let { it.get(IsoFields.WEEK_BASED_YEAR) * 100 + it.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }

    /**
     * The categories, the ones most like what was [watched] first: the share of the profile's films (or shows) with its
     * genres, swayed a little by the [week], so another one of the same taste leads next week.
     */
    internal fun ranked(watched: List<SiloCard>, week: Int): List<NixieMadeCategory> {
        val (series, films) = watched.partition { it.type == "series" }
        fun score(c: NixieMadeCategory): Double {
            val same = if (c.shows) series else films
            val share = if (same.isEmpty()) 0.0 else same.count { c.likes(it.genres) } / same.size.toDouble()
            val sway = Math.floorMod("$week ${c.id}".hashCode() * 31, HASH_STEPS) / HASH_STEPS.toDouble()
            return share + sway * WEEK_SWAY
        }
        return NixieMadeCatalog.categories.map { it to score(it) }.sortedByDescending { it.second }.map { it.first }
    }

    /** The profile's history: each film and show once, the last watched first. */
    private suspend fun history(reader: SiloCatalogReader): List<Watched> {
        val items = try {
            try {
                reader.get("/api/v2/history?limit=$HISTORY_MOST&$PICTURES")
            } catch (e: SiloError) {
                if (e.status != UNPROCESSABLE) throw e
                reader.get("/api/v2/history?limit=$HISTORY_LESS&$PICTURES") // a server with a smaller page
            }.obj()["items"].elements()
        } catch (e: SiloError) {
            if (e.status !in NONE) throw e
            emptyList()
        }
        return items.mapNotNull { e ->
            val card = runCatching { e.siloAs(SiloCard.serializer()) }.getOrNull() ?: return@mapNotNull null
            val at = runCatching { e.siloAs(SiloHistoryFacts.serializer()).watch?.watchedAt?.let(Instant::parse) }
            Watched(card, at.getOrNull())
        }.filter { it.card.type == "movie" || it.card.type == "series" }.distinctBy { it.card.contentId }
    }

    private fun unfinished(reader: SiloCatalogReader, history: List<Watched>): List<MediaItem> {
        val before = Instant.ofEpochMilli(now()).minus(LEFT_DAYS, ChronoUnit.DAYS)
        return history.filter { it.card.type == "series" && it.at != null && it.at.isBefore(before) }
            .filter { (card) ->
                val seen = card.userState?.watchedCount ?: card.userData?.watchedCount ?: 0
                val left = card.userState?.unplayedCount ?: card.userData?.unplayedCount ?: 0
                seen >= STARTED_EPISODES && left > 0 && seen < NEARLY_ALL * (seen + left)
            }
            .map { reader.mapper.item(it.card) }
    }

    private operator fun Watched.component1() = card

    /** The name [key] is about ("" when it takes another read) and its titles, from Silo; null when it has none. */
    private suspend fun read(reader: SiloCatalogReader, key: Key): Pair<String, List<MediaItem>>? = try {
        when (key.kind) {
            NixieMadeKind.NextIn -> boxSet(reader, key.argument)

            NixieMadeKind.MoreLike -> similar(reader, key.argument)?.let { "" to it }

            NixieMadeKind.Seasonal -> NixieHoliday.ofKey(key.argument)?.let { holiday ->
                key.argument to reader.holiday(holiday, date())
            }

            NixieMadeKind.Acclaimed -> "" to acclaimed(reader)

            NixieMadeKind.Short -> "" to catalog(
                reader,
                "movie",
                listOf(
                    SiloMadeRules.rule("watched", "is", false),
                    SiloMadeRules.rule("runtime", "gte", SHORT_FROM),
                    SiloMadeRules.rule("runtime", "lt", SHORT_UNDER),
                    SiloMadeRules.rule("rating_tmdb", "gte", SiloMadeRules.RATED),
                ),
            ).map(reader.mapper::item)

            NixieMadeKind.Unfinished -> "" to unfinished(reader, history(reader))

            NixieMadeKind.Category -> NixieMadeCatalog.of(key.argument)?.let { c ->
                c.id to catalog(reader, if (c.shows) "series" else "movie", c.groups())
                    .map(reader.mapper::item)
            }
        }
    } catch (e: SiloError) {
        if (e.status !in NONE) throw e
        null
    }

    // Silo's name of the title a page is about, when today's lineup hasn't it (after a restart)
    private suspend fun nameOf(reader: SiloCatalogReader, key: Key): String = when (key.kind) {
        NixieMadeKind.NextIn -> boxSet(reader, key.argument)?.first.orEmpty()
        NixieMadeKind.MoreLike -> titleOf(reader, key.argument)
        else -> key.argument
    }

    private suspend fun titleOf(reader: SiloCatalogReader, contentId: String): String =
        reader.get("$CATALOG/items/${SiloPager.escape(contentId)}?image_size=small").siloAs(SiloCard.serializer()).title

    // the box set of a film: its name and the films of it not watched yet, in its own order
    private suspend fun boxSet(reader: SiloCatalogReader, contentId: String): Pair<String, List<MediaItem>>? {
        val answer = reader.get("$CATALOG/items/${SiloPager.escape(contentId)}/box-set?$PICTURES") as? JsonObject
        val set = answer?.get("box_set") as? JsonObject ?: return null
        val name = SiloDetails.boxSetCard(reader.mapper, set.siloAs(SiloBoxSet.serializer())).title
        val films = set.siloAs(SiloBoxSetDetail.serializer()).items.filter { stage(it) < WATCHED }
        return name to films.map(reader.mapper::item)
    }

    private suspend fun similar(reader: SiloCatalogReader, contentId: String): List<MediaItem>? {
        val path = "/api/v2/recommendations/similar/${SiloPager.escape(contentId)}?limit=$SIMILAR_READ&$PICTURES"
        val cards = reader.get(path).obj()["items"].elements().mapNotNull(::cardOf)
        return cards.filter { stage(it) < WATCHED && it.userState?.notInterested != true }
            .map(reader.mapper::item).takeIf { it.isNotEmpty() }
    }

    // films and shows not started, rated high: those with a critics' score, else (a server with none) the best tagged
    private suspend fun acclaimed(reader: SiloCatalogReader): List<MediaItem> {
        val rules = listOf(
            SiloMadeRules.rule("watched", "is", false),
            SiloMadeRules.rule("rating_tmdb", "gte", ACCLAIMED),
        )
        suspend fun unstarted(rules: List<JsonObject>) = catalog(reader, "video", rules).filter { stage(it) == 0 }
        val reviewed = unstarted(rules + SiloMadeRules.rule("rating_rt_critic", "gte", 1))
        val found = if (reviewed.size >= PICKS_FEWEST) reviewed else unstarted(rules).filter(::backed)
        return found.map(reader.mapper::item)
    }

    private suspend fun catalog(
        reader: SiloCatalogReader,
        type: String,
        rules: List<JsonObject>,
    ): List<SiloCard> = catalog(reader, type, buildJsonArray { add(SiloMadeRules.group("all", rules)) })

    /** One page of the catalog by rating, in Nixie's order: not started, started, watched, each best first. */
    private suspend fun catalog(
        reader: SiloCatalogReader,
        type: String,
        groups: JsonArray,
    ): List<SiloCard> {
        val path = listOf(
            "type" to type,
            "groups" to groups.toString(),
            "sort" to "-rating_tmdb",
            "limit" to CATALOG_READ.toString(),
            "skip_total" to "true",
            "image_size" to SiloCatalogQuery.IMAGE_SIZE,
        ).fold(CATALOG) { path, (name, value) -> SiloPager.param(path, name, value) }
        return reader.get(path).obj()["items"].elements().mapNotNull(::cardOf)
            .filter { it.userState?.notInterested != true }
            .sortedWith(compareBy<SiloCard> { stage(it) }.thenByDescending { weighed(it) })
    }

    private fun cardOf(e: kotlinx.serialization.json.JsonElement): SiloCard? =
        runCatching { e.siloAs(SiloCard.serializer()) }.getOrNull()?.takeIf { it.contentId.isNotBlank() }

    private const val WATCHED = 2

    private fun stage(card: SiloCard) = SiloRows.stage(card)

    private fun backed(card: SiloCard) = card.ratingCritics != null || card.keywords.size >= TAGS_BACKING

    // a rating counts less with nothing behind it: a handful of votes makes a 10
    private fun weighed(card: SiloCard) = (card.ratingTmdb ?: 0.0) - if (backed(card)) 0.0 else UNBACKED

    // ---- as collections

    private fun tile(
        reader: SiloCatalogReader,
        key: Key,
        name: String,
        items: List<MediaItem>,
        face: MediaItem?,
    ): MediaItem {
        val id = reader.mapper.collectionId(key.native)
        ids += id
        return SiloBrowse.plainItem(id, words.title(key.kind, name)).copy(
            kind = ItemKind.Collection,
            overview = words.reason(key.kind, name).ifEmpty { null },
            childCount = items.size.takeIf { it > 0 },
            posterUrl = face?.posterUrl,
            thumbUrl = face?.thumbUrl,
            backdropUrl = face?.backdropUrl,
        )
    }
}
