// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// ReturnCount: each read's early ways out (no session, no id Silo knows) are the rule, not the exception.
// SwallowedException: a date that does not parse is no date, by design.
// LargeClass: Home's two rows on Silo are one read and its rules, kept together (TV 1.2 added See all's flags).
@file:Suppress("TooManyFunctions", "MagicNumber", "ReturnCount", "SwallowedException", "LargeClass")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.Protection
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeScreenContent
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeScreenTitle
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.Library
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.spotlightPool
import io.github.glacier_jellyfin.androidtv.core.data.settings.HomeSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.SpotlightSource
import io.github.glacier_jellyfin.androidtv.core.data.settings.SpotlightType
import io.github.glacier_jellyfin.androidtv.core.jellyfin.runSuspendCatching
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.ContinueWatchingRules
import io.github.mbustos27.nixie.tv.data.HomeViews
import io.github.mbustos27.nixie.tv.data.ResumeSnapshot
import io.github.mbustos27.nixie.tv.data.RowFacts
import io.github.mbustos27.nixie.tv.data.RowTitles
import io.github.mbustos27.nixie.tv.data.TidyNames
import io.github.mbustos27.nixie.tv.data.localNow
import io.github.mbustos27.nixie.tv.data.watchnext.WatchNextRules
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.jellyfin.sdk.Jellyfin

/** A home section (`Section`): its cards, and whether it holds more than were sent (`has_more`). */
@Serializable
internal data class SiloSection(
    val id: String = "",
    @SerialName("section_type") val sectionType: String = "",
    val items: List<SiloCard> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
    /** The most cards it answers: its own limit (a setting on the server or the profile), or item_limit's if lower. */
    @SerialName("item_limit") val itemLimit: Int = 0,
) {
    /**
     * TV 1.2 (checks, queue 2): it may hold more than it sent. `has_more` says so only when the request's item_limit cut
     * it; a section cut at its own limit sends no `has_more` and a `total_count` no bigger than its cards (the QA
     * server, 2026-12-08), so one that came back full is read on too. 1.1.0's launcher row went from 34 to 20 by it.
     */
    val holdsMore: Boolean get() = hasMore || itemLimit in 1..items.size
}

/** The home's sections (`SectionCollection`), read for their ids only. */
@Serializable
internal data class SiloSectionHeads(val sections: List<Head>) {
    @Serializable
    data class Head(val id: String = "", @SerialName("section_type") val sectionType: String = "")
}

/** One title of the progress list (`ProgressEntry`). */
@Serializable
internal data class SiloProgressEntry(
    @SerialName("media_item_id") val mediaItemId: String = "",
    @SerialName("updated_at") val updatedAt: String? = null,
)

/** `sync/progress`'s answer (`ProgressSyncBatchResult`): one result per position, in order. */
@Serializable
internal data class SiloSyncAnswer(val items: List<Result> = emptyList()) {
    @Serializable
    data class Result(val status: String = "", val failure: JsonObject? = null)
}

/**
 * Continue watching's cards of one read: under way (`in_progress`) and up next (`next_up`), in Silo's order. TV 1.2
 * (F5): [moreInProgress] and [moreNextUp]: Silo holds more of that row than the read kept (See all).
 */
class SiloRowCards(
    val inProgress: List<SiloCard>,
    val nextUp: List<SiloCard>,
    val moreInProgress: Boolean = false,
    val moreNextUp: Boolean = false,
)

/**
 * TV 1.1 (B, the review's Minor 5): what Up next follows besides Silo's own rules, as Settings › Home says and as the
 * Jellyfin path asks its server: shows being watched again ([rewatching]; Silo lists none, the QA server 2026-12-04)
 * and nothing last watched more than [ContinueWatchingRules.NEXT_UP_DAYS] days before [nowMs] (Silo names no such
 * cutoff).
 */
data class UpNextRules(val rewatching: Boolean, val nowMs: Long = System.currentTimeMillis()) {
    val cutoffMs: Long get() = nowMs - ContinueWatchingRules.NEXT_UP_DAYS * DAY_MS

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}

/**
 * TV 1.1 (B): Home's two rows on a Silo session (HomeStart through `HomeParts.nixieSiloRows`): Continue watching and
 * Up next share one read of the Continue watching section ([SiloHome.rowCards]), asked once whichever row asks first.
 * The cards go through Home's own rules ([facts]: [SiloUserData.rowFacts]) and become Glacier's cards through
 * [SiloMapper]; [screen] is the profile's age limit (AgeFilter).
 */
class SiloRowTitles(
    private val silo: SiloSession,
    private val screen: suspend (List<MediaItem>) -> List<MediaItem>,
    private val rules: UpNextRules? = null,
    // TV 1.2 (F5): See all reads the two rows past Home's
    private val continueMost: Int = SiloHome.CONTINUE_MOST,
    private val nextUpMost: Int = SiloHome.NEXT_UP_MOST,
) : RowTitles<SiloCard> {
    private val mapper = SiloMapper(silo.siloUrl, silo.ids)
    private val lock = Mutex()
    private var read: Result<SiloRowCards>? = null

    // the one read the two rows share; a failure is shared too (a second request would only fail the same way)
    private suspend fun cards(): SiloRowCards = lock.withLock {
        read ?: runSuspendCatching { SiloHome.rowCards(silo, continueMost, nextUpMost, rules) }.also { read = it }
    }.getOrThrow()

    override suspend fun resume(): List<SiloCard> = cards().inProgress

    override suspend fun nextUp(): List<SiloCard> = cards().nextUp

    override suspend fun nixieMore(): Pair<Boolean, Boolean> = cards().let { it.moreInProgress to it.moreNextUp }

    override suspend fun items(titles: List<SiloCard>): List<MediaItem> = screen(titles.map(mapper::item))

    override fun facts(title: SiloCard): RowFacts = SiloHome.facts(mapper, title)
}

/**
 * TV 1.1 (B): Home, the user data and the launcher's rows on Silo's own API (`/api/v2`), as desktop 1.11 learned them
 * (fluentfin-mpv `SiloClient.Home.cs` and its review). Every request goes through the profile's [SiloSession]
 * (refreshed when due, a 401 refreshed and replayed once, held by the account's pauses: the budget), and every answer
 * becomes Glacier's models through [SiloMapper] and [SiloIds].
 * - **Continue watching and Up next** are one read: the profile's `continue_watching` section, whose cards are
 *   `in_progress` (Continue watching) or `next_up` (Up next). A section with more cards (`has_more`, or full at its own
 *   `item_limit`: [SiloSection.holdsMore]) is paged on
 *   (`catalog?source=section`) until both rows are full, so titles under way never crowd out Up next. The section's id
 *   is found once among `home/sections` (a 404 finds it again). A server with no home sections lists Continue watching
 *   from `progress?status=in_progress`.
 * - **Writes:** favourites (`favorites/{id}`, which Silo lets be repeated: a short pause is waited out), watched
 *   (`watched/{id}`), a resume point's removal (`DELETE progress/{id}/position`: Remove from Continue watching, never a
 *   home dismissal, which would hide the whole show and may tell a connected watch service it was dropped), and
 *   positions (`sync/progress`, in ms, at most [SYNC_MOST] a request, with no `updated_at`: Silo dates a write made now
 *   itself, so this TV's clock can't date an Undo before the removal it undoes). Those are sent once.
 * - **An id Silo can't be asked by** (no native id known for it) fails at once with nothing sent ([notNamed]).
 * Nothing here logs a token, a picture address or a title.
 */
object SiloHome {
    /** The most Continue watching cards (the Jellyfin path's row asks 16). */
    const val CONTINUE_MOST = 16

    /** The most Up next cards. */
    const val NEXT_UP_MOST = 16

    /** The most cards a home section is asked for (the contract's most). */
    const val SECTION_CARDS = 100

    /** The most further pages of the section read for the two rows. */
    const val SECTION_PAGES_MOST = 5

    /** A "New in" row, as the Jellyfin path asks. */
    const val ROW_MOST = 16

    /** The favourites row, as the Jellyfin path asks. */
    const val FAVORITES_MOST = 40

    /** Each of the launcher's rows, as the Jellyfin path asks. */
    const val LAUNCHER_MOST = 20

    /** Most positions one `sync/progress` request carries (the contract's `maxItems`). */
    const val SYNC_MOST = 100

    /** The spotlight's Random source: Silo has no random sort (the QA server refused it), so a pick of this many. */
    const val RANDOM_POOL = 100

    /** Writes asked at once (a WatchedUndo of a whole show). */
    private const val WRITES_AT_ONCE = 6

    /** Home's pictures: cards at the list size, backdrops wide enough for the hero. */
    internal const val PICTURES = "image_size=medium&backdrop_width=1920"

    private const val TAG = "SiloHome"
    private const val TICKS_PER_MS = 10_000L
    private val SHOWN = setOf(ItemKind.Movie, ItemKind.Series, ItemKind.Season, ItemKind.Episode)
    private val WATCHABLE = setOf(ItemKind.Movie, ItemKind.Series, ItemKind.Season, ItemKind.Episode)

    // per server and profile: the Continue watching section's id; per server: it refused item_limit (an older one)
    private val sections = ConcurrentHashMap<String, String>()
    private val noItemLimit: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Tests: what was learned of the servers is forgotten. */
    internal fun forget() {
        sections.clear()
        noItemLimit.clear()
        rewatchNext.clear()
    }

    private fun mapper(silo: SiloSession) = SiloMapper(silo.siloUrl, silo.ids)

    /** What Home's rules read of a card ([SiloUserData.rowFacts]), under the ids the mapper gives it. */
    internal fun facts(mapper: SiloMapper, card: SiloCard): RowFacts = SiloUserData.of(card)
        .rowFacts(mapper.idOf(card), card.seriesId?.let { mapper.ids.remember(SiloIdKind.Item, it) })

    /** A catalog read's path: [query], then the list's paging and Home's pictures. */
    private fun catalog(query: String, limit: Int) = "/api/v2/catalog?$query&limit=$limit&skip_total=true&$PICTURES"

    private fun homeKey(silo: SiloSession) = "${silo.serverId}/${silo.userId}"

    /** A card TV shows (films, shows, seasons, episodes; not books, music or podcasts). */
    private fun shown(card: SiloCard) = SiloMapper.kindOf(card.type) in SHOWN

    // ---- Home's rows

    /**
     * Continue watching and Up next, one read: the Continue watching section's cards, each once, `in_progress` ones
     * (at most [continueMost]) and `next_up` ones (at most [nextUpMost]) in the section's order (newest activity
     * first). More of the section is read while it says it has more and a row isn't full.
     */
    suspend fun rowCards(
        silo: SiloSession,
        continueMost: Int = CONTINUE_MOST,
        nextUpMost: Int = NEXT_UP_MOST,
        rules: UpNextRules? = null,
    ): SiloRowCards {
        val found = continueSection(silo)
        if (found !is Lookup.Found) {
            // no Continue watching section (none on this server, or none on the profile's home): the progress lists
            val why = (found as? Lookup.NoHome)?.let { "no home sections (${it.status})" } ?: "no such section"
            Log.i(TAG, "Continue watching from the progress lists: $why")
            return fromProgress(silo, continueMost, nextUpMost, rules)
        }
        val rows = Rows(continueMost, nextUpMost)
        rows.add(found.section.items)
        // TV 1.2 (F5): what of the section is left unread once both rows are full
        val unread = found.section.holdsMore && (rows.full || moreOfSection(silo, found.id, rows))
        val cards = SiloRowCards(
            rows.inProgress,
            rows.nextUp,
            moreInProgress = rows.inProgressCut || (unread && rows.inProgress.size >= continueMost),
            moreNextUp = rows.nextUpCut || (unread && rows.nextUp.size >= nextUpMost),
        )
        SiloHides.note(silo, cards.inProgress) // TV 1.2 (B8): each card's progress_updated_at, for its hide
        return rules?.let { withRules(silo, cards, it, nextUpMost) } ?: cards
    }

    /** The two rows as one read fills them: each card once, by its `item_source`. */
    private class Rows(val continueMost: Int, val nextUpMost: Int) {
        val inProgress = mutableListOf<SiloCard>()
        val nextUp = mutableListOf<SiloCard>()
        private val seen = HashSet<String>()

        /** Cards read so far (where the next page of the section starts). */
        var read = 0
            private set

        val full get() = inProgress.size >= continueMost && nextUp.size >= nextUpMost

        /** TV 1.2 (F5): a card of the row came after it was full. */
        var inProgressCut = false
            private set
        var nextUpCut = false
            private set

        fun add(cards: List<SiloCard>) {
            read += cards.size
            for (card in cards) {
                if (!seen.add(card.contentId) || SiloMapper.kindOf(card.type) !in SHOWN) continue
                val source = card.itemSource ?: if (card.positionSeconds != null) IN_PROGRESS else NEXT_UP
                val next = source == NEXT_UP
                val row = if (next) nextUp else inProgress
                when {
                    row.size < (if (next) nextUpMost else continueMost) -> row += card
                    next -> nextUpCut = true
                    else -> inProgressCut = true
                }
            }
        }
    }

    private const val IN_PROGRESS = "in_progress"
    private const val NEXT_UP = "next_up"

    private sealed interface Lookup {
        data class Found(val section: SiloSection, val id: String) : Lookup

        data object Empty : Lookup

        data class NoHome(val status: Int) : Lookup
    }

    // the section's cards and its id: by its id once known (a 404: the profile's home was laid out again, found again),
    // else found among the home's sections
    private suspend fun continueSection(silo: SiloSession): Lookup {
        val key = homeKey(silo)
        sections[key]?.let { known ->
            try {
                return Lookup.Found(readSection(silo, known), known)
            } catch (e: SiloError) {
                if (e.status != NOT_FOUND) throw e
                sections.remove(key, known)
            }
        }
        val heads = try {
            homeRead(silo, "/api/v2/home/sections?image_size=small", 1).siloAs(SiloSectionHeads.serializer())
        } catch (e: SiloError) {
            if (noSections(e)) return Lookup.NoHome(e.status)
            throw e
        }
        val id = heads.sections.firstOrNull { it.sectionType == CONTINUE_SECTION && it.id.isNotEmpty() }?.id
            ?: return Lookup.Empty
        sections[key] = id
        return Lookup.Found(readSection(silo, id), id)
    }

    private const val CONTINUE_SECTION = "continue_watching"
    private const val NOT_FOUND = 404
    private const val UNPROCESSABLE = 422

    // a server with no home sections: 404 or 501, or 503 not_configured / unsupported
    private fun noSections(e: SiloError) = e.status == NOT_FOUND || e.status == 501 ||
        (e.status == 503 && (e.code == "not_configured" || e.code == "unsupported"))

    private suspend fun readSection(silo: SiloSession, id: String): SiloSection =
        homeRead(silo, "/api/v2/home/sections/${segment(id)}/items?$PICTURES", SECTION_CARDS)
            .siloAs(SiloSection.serializer())

    // a home read with item_limit; a server that refuses the parameter (422) is asked without it from then on
    private suspend fun homeRead(
        silo: SiloSession,
        path: String,
        itemLimit: Int,
    ): JsonElement {
        if (silo.serverId !in noItemLimit) {
            try {
                return silo.get("$path&item_limit=$itemLimit")
            } catch (e: SiloError) {
                if (e.status != UNPROCESSABLE) throw e
                noItemLimit += silo.serverId
                Log.i(TAG, "This server takes no item_limit; its home sections are read whole")
            }
        }
        return silo.get(path)
    }

    // the rest of a section that has more than one read gives: the catalog pages it from where the read ended, until
    // both rows are full; what came before a page that fails stands. TV 1.2 (F5): whether some of it is left unread.
    private suspend fun moreOfSection(
        silo: SiloSession,
        sectionId: String,
        rows: Rows,
    ): Boolean {
        val query = catalog("source=section&scope=home&section_id=${segment(sectionId)}", SECTION_CARDS)
        var cursor: String? = null
        var pages = 0
        var more = true
        try {
            while (more && pages++ < SECTION_PAGES_MOST && !rows.full) {
                val path = cursor?.let { "$query&cursor=${segment(it)}" } ?: "$query&seek=${rows.read}"
                val page = silo.get(path).siloAs(SiloPage.serializer(SiloCard.serializer()))
                rows.add(page.items)
                cursor = page.page?.takeIf { it.hasMore }?.nextCursor
                more = cursor != null
            }
        } catch (e: SiloError) {
            Log.w(TAG, "More of Continue watching failed (${e.failure} ${e.status} ${e.code.orEmpty()})")
        }
        return more
    }

    // the two rows with no Continue watching section (the review's Minor 4): the newest progress under way, each title
    // read; Up next from the shows finished last, each show's next episode its play_content_id (a fresh read)
    private suspend fun fromProgress(
        silo: SiloSession,
        continueMost: Int,
        nextUpMost: Int,
        rules: UpNextRules?,
    ): SiloRowCards {
        // TV 1.2 (F5): each title is read on its own, so See all reads at most PROGRESS_MOST, a few at once
        val asked = minOf(continueMost, PROGRESS_MOST)
        val entries = silo.get("/api/v2/progress?status=in_progress&limit=$asked").obj()["items"]
            ?.siloAs(ListSerializer(SiloProgressEntry.serializer())).orEmpty()
        val ids = entries.map { it.mediaItemId }.filter { it.isNotEmpty() }.distinct().take(asked)
        val underWay = titleCards(silo, ids).filter(::shown)
        // TV 1.2 (F5): a full page may have more behind it
        val more = entries.size >= asked
        val finished = try {
            completions(silo, rules?.cutoffMs)
        } catch (e: SiloError) {
            Log.w(TAG, "The finished titles couldn't be read (${e.failure} ${e.status}); no Up next")
            return SiloRowCards(underWay, emptyList(), moreInProgress = more)
        }
        val going = underWay.mapNotNullTo(HashSet()) { it.seriesId }
        val shows = finished.shows().filter { it !in going }.take(minOf(nextUpMost, FALLBACK_SHOWS))
        val nextUp = shows.mapNotNull { show ->
            val series = titleCard(silo, show, "image_size=small") ?: return@mapNotNull null
            nextOf(series)?.let { titleCard(silo, it) }?.copy(itemSource = NEXT_UP)
        }
        return SiloRowCards(underWay, nextUp, moreInProgress = more)
    }

    // TV 1.2 (F5): titles' pages as cards, in [ids]' order, [TITLES_AT_ONCE] asked at once; the ones gone since left out
    private suspend fun titleCards(silo: SiloSession, ids: List<String>): List<SiloCard> = coroutineScope {
        ids.chunked(TITLES_AT_ONCE).flatMap { chunk ->
            chunk.map { async { titleCard(silo, it) } }.awaitAll().filterNotNull()
        }
    }

    // a title's page as a card; null for one gone since (404)
    private suspend fun titleCard(
        silo: SiloSession,
        contentId: String,
        query: String = PICTURES,
    ): SiloCard? = try {
        silo.get("/api/v2/catalog/items/${segment(contentId)}?$query").siloAs(SiloCard.serializer())
    } catch (e: SiloError) {
        if (e.status == NOT_FOUND) null else throw e
    }

    /**
     * The episode a show plays next: its `play_content_id`, unless that is the show itself, or the show was watched to
     * the end and nothing of it is under way again (desktop's `NextOf`).
     */
    internal fun nextOf(series: SiloCard): String? {
        val next = series.playContentId?.takeIf { it.isNotEmpty() && it != series.contentId } ?: return null
        val finished = series.userState?.played ?: series.userData?.played ?: false
        val underWay = (series.userData?.inProgressCount ?: 0) > 0
        return next.takeUnless { finished && !underWay }
    }

    /** Shows read for Up next with no Continue watching section (two reads each). */
    private const val FALLBACK_SHOWS = 8

    /** TV 1.2 (F5): titles under way read at most with no Continue watching section (one read each; See all's most). */
    private const val PROGRESS_MOST = 48

    /** TV 1.2 (F5): titles' pages asked at once with no Continue watching section. */
    private const val TITLES_AT_ONCE = 4

    /** Shows looked at for being watched again (each read once per finished episode for the run). */
    private const val REWATCH_SHOWS = 3

    /** Pages of the finished titles read for the year's cutoff. */
    private const val COMPLETED_PAGES_MOST = 3

    /** The titles finished, newest first, back to [cutoffMs] (all of the first page when null). */
    private class Completions(
        /** Finished episodes (content id, when), newest first, all after the cutoff. */
        val episodes: List<Pair<String, Long>>,
        /** The read went back past the cutoff: a show not in [episodes] was last finished before it. */
        val reachedCutoff: Boolean,
    ) {
        /** Each show once, newest first (only the ones whose episodes' ids name them). */
        fun shows(): List<String> = episodes.mapNotNull { (id, _) -> EpisodeId.of(id)?.series }.distinct()

        fun finishedSince(series: String): Boolean = episodes.any { (id, _) -> EpisodeId.of(id)?.series == series }
    }

    /** A packed episode id (`episode-tvdb-73587-1-2`) and what it names: its show, its season, its number. */
    internal data class EpisodeId(
        val series: String,
        val season: String,
        val seasonNumber: Int,
        val number: Int,
    ) {
        companion object {
            private val PACKED = Regex("^episode-([a-z]+)-([^-]+)-(\\d+)-(\\d+)$")

            fun of(id: String): EpisodeId? {
                val parts = PACKED.matchEntire(id)?.groupValues ?: return null
                val show = "${parts[1]}-${parts[2]}"
                return EpisodeId("series-$show", "season-$show-${parts[3]}", parts[3].toInt(), parts[4].toInt())
            }
        }
    }

    private suspend fun completions(silo: SiloSession, cutoffMs: Long?): Completions {
        val found = mutableListOf<Pair<String, Long>>()
        var cursor: String? = null
        var pages = 0
        var past = false
        do {
            val query = cursor?.let { "&cursor=${segment(it)}" }.orEmpty()
            val page = silo.get("/api/v2/progress?status=completed&limit=$PROGRESS_PAGE$query")
                .siloAs(SiloPage.serializer(SiloProgressEntry.serializer()))
            for (entry in page.items) {
                val at = instantMs(entry.updatedAt) ?: continue
                if (cutoffMs != null && at < cutoffMs) past = true
                if (!past && entry.mediaItemId.isNotEmpty()) found += entry.mediaItemId to at
            }
            cursor = page.page?.takeIf { it.hasMore }?.nextCursor
            val more = cutoffMs != null && cursor != null
        } while (more && !past && ++pages < COMPLETED_PAGES_MOST)
        return Completions(found, past)
    }

    private const val PROGRESS_PAGE = 200

    /**
     * Settings › Home's rules over Silo's Up next (the review's Minor 5): a show last finished before the year's cutoff
     * goes, and with [UpNextRules.rewatching] the shows being watched again come after Silo's own (Silo lists none).
     * What can't be read leaves Silo's rows as they are.
     */
    private suspend fun withRules(
        silo: SiloSession,
        cards: SiloRowCards,
        rules: UpNextRules,
        nextUpMost: Int,
    ): SiloRowCards {
        if (cards.nextUp.isEmpty() && !rules.rewatching) return cards
        val finished = try {
            completions(silo, rules.cutoffMs)
        } catch (e: SiloError) {
            Log.w(TAG, "The finished titles couldn't be read (${e.failure} ${e.status}); Up next as Silo has it")
            return cards
        }
        val nextUp = cards.nextUp.filterNot { stale(it, finished) }
        val room = nextUpMost - nextUp.size
        val again = if (rules.rewatching && room > 0) rewatches(silo, finished, cards, room) else emptyList()
        return SiloRowCards(cards.inProgress, nextUp + again, cards.moreInProgress, cards.moreNextUp)
    }

    // a next episode of a show last finished before the cutoff (only known once the read went past it)
    private fun stale(card: SiloCard, finished: Completions): Boolean {
        val series = card.seriesId?.takeIf { it.startsWith("series-") } ?: return false
        return finished.reachedCutoff && !finished.finishedSince(series)
    }

    // the next episode of each show finished last that isn't in a row, when it was watched before (a rewatch)
    private suspend fun rewatches(
        silo: SiloSession,
        finished: Completions,
        cards: SiloRowCards,
        room: Int,
    ): List<SiloCard> {
        val shown = (cards.inProgress + cards.nextUp).mapNotNullTo(HashSet()) { it.seriesId }
        val last = finished.episodes.mapNotNull { (id, at) -> EpisodeId.of(id)?.let { Triple(id, it, at) } }
            .distinctBy { it.second.series }.filter { it.second.series !in shown }.take(REWATCH_SHOWS)
        val found = mutableListOf<SiloCard>()
        for ((id, episode, at) in last) {
            if (found.size < room) rewatchCard(silo, "${homeKey(silo)}/$id@$at", episode)?.let { found += it }
        }
        return found
    }

    // the card of the episode after [episode] when it is a rewatch ([rewatchNextOf], kept by [key] for the run)
    private suspend fun rewatchCard(
        silo: SiloSession,
        key: String,
        episode: EpisodeId,
    ): SiloCard? {
        val next = rewatchNext[key] ?: try {
            (rewatchNextOf(silo, episode) ?: "").also { remember(key, it) }
        } catch (e: SiloError) {
            Log.w(TAG, "A show's next episode couldn't be read (${e.failure} ${e.status})")
            return null
        }
        return next.takeIf { it.isNotEmpty() }?.let { titleCard(silo, it) }?.copy(itemSource = NEXT_UP)
    }

    // per finished episode (and when): the next episode when it is a rewatch, "" when none; for the run
    private val rewatchNext = ConcurrentHashMap<String, String>()

    private fun remember(key: String, next: String) {
        if (rewatchNext.size >= REWATCH_KEPT) rewatchNext.clear()
        rewatchNext[key] = next
    }

    private const val REWATCH_KEPT = 500

    // the episode after [episode] (the next season's first after a season's last) when it was watched before and isn't
    // under way: the show is being watched again; null otherwise (an unwatched next one is Silo's own to list)
    private suspend fun rewatchNextOf(silo: SiloSession, episode: EpisodeId): String? {
        val season = episodesOf(silo, episode.season)
        var next = season.filter { (it.episodeNumber ?: 0) > episode.number }.minByOrNull { it.episodeNumber ?: 0 }
        if (next == null) {
            val seasons = silo.get("/api/v2/catalog/series/${segment(episode.series)}/seasons")
                .siloAs(SiloPage.serializer(SiloSeason.serializer())).items
            val following = seasons.filter { !it.isSpecials && (it.seasonNumber ?: 0) > episode.seasonNumber }
                .minByOrNull { it.seasonNumber ?: 0 } ?: return null
            next = episodesOf(silo, following.contentId).minByOrNull { it.episodeNumber ?: 0 }
        }
        val data = next?.userData ?: return null
        return next.contentId.takeIf { data.played && (data.positionSeconds ?: 0.0) <= 0.0 }
    }

    private suspend fun episodesOf(silo: SiloSession, season: String): List<SiloEpisode> = silo.get(
        "/api/v2/catalog/items/${segment(season)}/episodes",
    ).siloAs(SiloPage.serializer(SiloEpisode.serializer()))
        .items

    // ---- the top bar's libraries, the other rows

    /**
     * The profile's libraries as Home's top bar lists them (`user/libraries`): films and shows only (music, live TV and
     * home videos have no Silo equivalent), names tidied as the Jellyfin path tidies them, the counts Home knew kept.
     * The repository's flows follow: [kinds], [libraries], and [liveTv] (none on Silo).
     */
    suspend fun views(
        silo: SiloSession,
        libraries: MutableStateFlow<List<Library>>,
        kinds: MutableStateFlow<List<LibraryKind>>,
        liveTv: MutableStateFlow<Boolean>,
    ): HomeViews {
        val known = libraries.value.associate { it.id to it.itemCount }
        val list = libraries(silo).map { it.copy(itemCount = known[it.id]) }
        kinds.value = list.map { it.kind }.distinct().sorted()
        libraries.value = list
        liveTv.value = false
        return HomeViews(list, liveTv = false)
    }

    /** The profile's film and show libraries, in Silo's order, names tidied. */
    suspend fun libraries(silo: SiloSession): List<Library> {
        val answer = silo.get("/api/v2/user/libraries").obj()["items"]
            ?: throw SiloError(SiloFailure.Malformed, ANSWERED)
        val mapper = mapper(silo)
        val list = answer.siloAs(ListSerializer(SiloLibrary.serializer())).sortedBy { it.sortOrder }
            .mapNotNull(mapper::library)
            .filter { it.kind == LibraryKind.Movies || it.kind == LibraryKind.Shows }
        return list.zip(TidyNames.libraries(list.map { it.name })) { library, name -> library.copy(name = name) }
    }

    private const val ANSWERED = 200

    /** A library's newest titles (its catalog by `-added_at`), for its "New in" row. */
    suspend fun latest(silo: SiloSession, library: Library): List<MediaItem> {
        val native = silo.ids.toNative(library.id, SiloIdKind.Library) ?: return emptyList()
        val path = catalog("library_id=${segment(native)}&sort=-added_at", ROW_MOST)
        return catalogCards(silo, path).map(mapper(silo)::item)
    }

    /** Favourite films and shows, newest first. */
    suspend fun favorites(silo: SiloSession): List<MediaItem> =
        catalogCards(silo, catalog("source=favorites&type=video&sort=-added_at", FAVORITES_MOST))
            .map(mapper(silo)::item)

    private suspend fun catalogCards(silo: SiloSession, path: String): List<SiloCard> =
        silo.get(path).siloAs(SiloPage.serializer(SiloCard.serializer())).items.filter(::shown)

    /**
     * The spotlight as Settings › Home asks for it (HomeRepository.spotlight's rules): Continue watching's titles
     * first, then the other sources mixed; only titles with a backdrop; none chosen, none shown; nothing matching, the
     * newest titles. Silo has no random sort, so Random is a shuffled pick of the newest [RANDOM_POOL].
     */
    suspend fun spotlight(
        silo: SiloSession,
        settings: HomeSettings,
        continueWatching: List<MediaItem>,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): List<MediaItem> = coroutineScope {
        val sources = settings.spotlightSources
        if (sources.isEmpty()) return@coroutineScope emptyList()
        val count = settings.spotlightCount.count
        val type = typeOf(settings.spotlightType)
        val mapper = mapper(silo)
        suspend fun fromSilo(
            source: String?,
            unwatched: Boolean,
            most: Int,
        ): List<MediaItem> {
            val from = source?.let { "source=$it&" }.orEmpty()
            val cards = catalogCards(silo, catalog("${from}type=$type&sort=-added_at", most))
                .filter { !unwatched || it.userState?.played != true }
            return screen(cards.map(mapper::item).filter { it.backdropUrl != null })
        }
        val unwatched = settings.spotlightUnwatched
        val ask = if (unwatched) minOf(count * 3, SECTION_CARDS) else count
        val started = if (SpotlightSource.ContinueWatching in sources) {
            continueWatching.filter { it.backdropUrl != null && matches(settings.spotlightType, it.kind) }
        } else {
            emptyList()
        }
        val others = sources.filter { it != SpotlightSource.ContinueWatching }.map { source ->
            async {
                when (source) {
                    SpotlightSource.Favorites -> fromSilo("favorites", unwatched, ask)
                    SpotlightSource.Random -> fromSilo(null, unwatched, RANDOM_POOL).shuffled().take(count)
                    else -> fromSilo(null, unwatched, ask) // recently added
                }
            }
        }.awaitAll()
        spotlightPool(started, others, count, Random.Default) { it.id }
            .ifEmpty { fromSilo(null, false, count).take(count) }
    }

    /** The catalog's `type` of a spotlight's choice. */
    private fun typeOf(type: SpotlightType) = when (type) {
        SpotlightType.All -> "video"
        SpotlightType.Movies -> "movie"
        SpotlightType.Shows -> "series"
    }

    private fun matches(type: SpotlightType, kind: ItemKind) = when (type) {
        SpotlightType.All -> kind == ItemKind.Movie || kind == ItemKind.Series || kind == ItemKind.Episode
        SpotlightType.Movies -> kind == ItemKind.Movie
        SpotlightType.Shows -> kind == ItemKind.Series || kind == ItemKind.Episode
    }

    // ---- the user data

    /** A title's (or season's) content id: decoded from its UUID, else from the server's id map; null when unknown. */
    fun contentId(silo: SiloSession, id: UUID): String? =
        silo.ids.toNative(id, SiloIdKind.Item) ?: silo.ids.toNative(id, SiloIdKind.Season)

    /** An id Silo can't be asked by: nothing is sent, the caller's toggle springs back. */
    private fun notNamed() = SiloError(SiloFailure.Other, 0, code = "not_named")

    /**
     * A favourite added or removed (`PUT`/`DELETE favorites/{id}`). Silo lets it be repeated (natural idempotent), so a
     * short pause it asks for is waited out and the request asked again.
     */
    suspend fun setFavorite(
        silo: SiloSession,
        id: UUID,
        favorite: Boolean,
    ) {
        val content = contentId(silo, id) ?: throw notNamed()
        silo.send(if (favorite) "PUT" else "DELETE", "/api/v2/favorites/${segment(content)}", waitBusy = true)
    }

    /**
     * Watched or not (`POST`/`DELETE watched/{id}`; a season or show marks its episodes): sent once. A collection has
     * no watched mark on Silo: its [members] (the collection's titles) are marked one by one.
     */
    suspend fun setPlayed(
        silo: SiloSession,
        id: UUID,
        played: Boolean,
        members: suspend () -> List<MediaItem> = { emptyList() },
    ) {
        val native = silo.ids.toNative(id)
        when (native?.first) {
            SiloIdKind.Item, SiloIdKind.Season -> mark(silo, native.second, played)

            SiloIdKind.Collection -> {
                // every title named before the first write, so a mark is never half sent (the review's Minor 3)
                val titles = members().filter { it.kind in WATCHABLE }.map { it.id }
                    .map { member -> contentId(silo, member) ?: throw notNamed() }
                titles.forEach { mark(silo, it, played) }
            }

            else -> throw notNamed()
        }
    }

    private suspend fun mark(
        silo: SiloSession,
        contentId: String,
        played: Boolean,
    ) {
        silo.send(if (played) "POST" else "DELETE", "/api/v2/watched/${segment(contentId)}")
    }

    /**
     * What Silo has of a title's resume point, for Remove from Continue watching and its Undo
     * (ContinueWatchingRemovals): its detail's position, watched mark and count. No play date: Silo dates the removal
     * itself, so the date can't tell a play since (the position and the marks do).
     */
    suspend fun snapshot(silo: SiloSession, id: UUID): ResumeSnapshot {
        val content = contentId(silo, id) ?: throw notNamed()
        val card = silo.get("/api/v2/catalog/items/${segment(content)}?image_size=small").siloAs(SiloCard.serializer())
        val data = SiloUserData.of(card)
        return ResumeSnapshot(
            positionTicks = data.positionMs * TICKS_PER_MS,
            played = data.played,
            playCount = card.userState?.watchedCount ?: 0,
            lastPlayed = null,
        )
    }

    /**
     * A title's resume point: none (`DELETE progress/{id}/position`: Remove from Continue watching, never a home
     * dismissal), or this one (one `sync/progress`: its Undo). Each sent once.
     */
    suspend fun setPosition(
        silo: SiloSession,
        id: UUID,
        positionTicks: Long,
    ) {
        val content = contentId(silo, id) ?: throw notNamed()
        if (positionTicks <= 0) {
            silo.send("DELETE", "/api/v2/progress/${segment(content)}/position")
        } else {
            val failed = sync(silo, listOf(content to positionTicks / TICKS_PER_MS))
            if (failed > 0) throw SiloError(SiloFailure.Other, ANSWERED, code = "not_taken")
        }
    }

    /**
     * Resume points through `sync/progress`, at most [SYNC_MOST] a request: each written as given (`force_overwrite`)
     * with no `updated_at`, so Silo dates it now. Returns how many Silo didn't take.
     */
    suspend fun sync(silo: SiloSession, positionsMs: List<Pair<String, Long>>): Int {
        var failed = 0
        for (chunk in positionsMs.chunked(SYNC_MOST)) {
            val body = buildJsonObject {
                putJsonArray("items") {
                    chunk.forEach { (content, ms) ->
                        addJsonObject {
                            put("media_item_id", content)
                            put("position_ms", ms.coerceAtLeast(0))
                            put("duration_ms", 0) // not known here (the contract: 0 when unknown)
                            put("force_overwrite", true)
                        }
                    }
                }
            }
            val answer = silo.send("POST", "/api/v2/sync/progress", body).siloAs(SiloSyncAnswer.serializer())
            val taken = answer.items.count { it.status == "success" }
            if (taken < chunk.size) {
                val codes = answer.items.mapNotNull { it.failure?.let { f -> SiloProblem.of(f)?.code } }.distinct()
                Log.w(TAG, "Silo didn't take ${chunk.size - taken} of ${chunk.size} resume points ($codes)")
            }
            failed += chunk.size - taken
        }
        return failed
    }

    /**
     * The episodes of a show or season and what each is at, for WatchedUndo: a show's seasons
     * (`catalog/series/{id}/seasons`), then each season's episodes (`catalog/items/{season}/episodes`). No play date
     * (Silo's episode lists carry none).
     */
    suspend fun episodes(silo: SiloSession, parentId: UUID): Map<UUID, ResumeSnapshot> = coroutineScope {
        val native = silo.ids.toNative(parentId) ?: throw notNamed()
        val seasons = when (native.first) {
            SiloIdKind.Item -> silo.get("/api/v2/catalog/series/${segment(native.second)}/seasons")
                .siloAs(SiloPage.serializer(SiloSeason.serializer())).items.map { it.contentId }

            SiloIdKind.Season -> listOf(native.second)

            else -> throw notNamed()
        }
        val mapper = mapper(silo)
        seasons.chunked(WRITES_AT_ONCE).flatMap { chunk ->
            chunk.map { season ->
                async {
                    silo.get("/api/v2/catalog/items/${segment(season)}/episodes")
                        .siloAs(SiloPage.serializer(SiloEpisode.serializer())).items
                }
            }.awaitAll().flatten()
        }.associate { episode ->
            val data = SiloUserData.of(episode.userData, episode.runtime)
            mapper.ids.remember(SiloIdKind.Item, episode.contentId) to ResumeSnapshot(
                positionTicks = data.positionMs * TICKS_PER_MS,
                played = data.played,
                playCount = episode.userData?.watchedCount ?: 0,
                lastPlayed = null,
            )
        }
    }

    /**
     * WatchedUndo's episodes put back: those that weren't watched are unmarked (`DELETE watched/{id}`, a few at a
     * time), then every resume point goes back in `sync/progress` requests of at most [SYNC_MOST]. Each write is sent
     * once.
     */
    suspend fun restore(silo: SiloSession, back: Map<UUID, ResumeSnapshot>) = coroutineScope {
        val named = back.mapNotNull { (id, to) -> contentId(silo, id)?.let { it to to } }
        if (named.size < back.size) throw notNamed()
        named.filter { (_, to) -> !to.played }.chunked(WRITES_AT_ONCE).forEach { chunk ->
            chunk.map { (content, _) -> async { mark(silo, content, played = false) } }.awaitAll()
        }
        val positions = named.filter { (_, to) -> to.positionTicks > 0 }
            .map { (content, to) -> content to to.positionTicks / TICKS_PER_MS }
        if (positions.isNotEmpty() && sync(silo, positions) > 0) {
            throw SiloError(SiloFailure.Other, ANSWERED, code = "not_taken")
        }
    }

    // ---- the launcher's rows

    /**
     * The launcher's rows of a Silo profile (HomeScreenRepository.load, in the background, with no session open): its
     * Continue watching then Up next as Home shows them (WatchNextRules), the newest titles and the latest releases.
     * Null when the account has no stored session (signed out, or Silo ended it). A profile with an age limit gets no
     * titles: the launcher has no PIN, and Silo's cards carry no age Nixie can compare here, so nothing is shown rather
     * than too much.
     */
    suspend fun homeScreen(
        sessions: SiloSessions,
        jellyfin: Jellyfin,
        server: StoredServer,
        user: StoredUser,
        settings: ProfileSettings,
    ): HomeScreenContent? {
        val silo = sessions.session(server, user, jellyfin)?.silo
        if (silo == null) {
            // signed out, or Silo ended the session: none (the owner's change empties the rows)
            if (user.nixieSilo?.needsPin != true) return null
            // a PIN profile whose proof went with a replaced session (the review's Minor 2): its rows go until the PIN
            Log.i(TAG, "The launcher's rows are emptied until the profile's PIN is given again")
            return HomeScreenContent(server.id, user.userId, emptyList(), emptyList(), emptyList())
        }
        val mapper = mapper(silo)
        val rules = UpNextRules(settings.nixieHome.rewatching)
        return coroutineScope {
            val rows = async { rowCards(silo, LAUNCHER_MOST, LAUNCHER_MOST, rules) }
            val added = async { catalogCards(silo, catalog("type=video&sort=-added_at", LAUNCHER_MOST)) }
            val releases = async {
                val today = LocalDate.now(ZoneOffset.UTC)
                // announced titles carry future dates: twice as many asked, the released ones kept
                catalogCards(silo, catalog("type=video&sort=-release_date", LAUNCHER_MOST * 2))
                    .filter { released(it, today) }.take(LAUNCHER_MOST)
            }
            val cards = rows.await()
            val continuing = WatchNextRules.titlesOf(cards.inProgress, cards.nextUp, settings, localNow()) {
                facts(mapper, it)
            }
            val content = HomeScreenContent(
                serverId = server.id,
                userId = user.userId,
                continueWatching = continuing.map { title(mapper, it, nextUp = it.itemSource == NEXT_UP) },
                recentlyAdded = added.await().map { title(mapper, it, nextUp = false) },
                recentReleases = releases.await().map { title(mapper, it, nextUp = false) },
            )
            screened(silo, content, user.protection)
        }
    }

    /**
     * The launcher's rows less the titles over the profile's age limit (the review's Major 1): the launcher has no PIN,
     * so they are left out, as on Jellyfin. Stream E's SiloAgeFilter judges them (their ratings, the Silo profile's
     * own limit), with no Jellyfin request.
     */
    private suspend fun screened(
        silo: SiloSession,
        content: HomeScreenContent,
        protection: Protection,
    ): HomeScreenContent {
        if (!protection.restricts) return content
        val ages = SiloAgeFilter()
        val all = (content.continueWatching + content.recentlyAdded + content.recentReleases).map { it.item }
        ages.note(silo, all)
        val blocked = ages.blocked(
            silo,
            all.filter { it.kind in AgeFilter.Checked }.map { it.id }.distinct(),
            protection,
        )
        fun List<HomeScreenTitle>.kept() = filterNot { it.item.id in blocked }
        return content.copy(
            continueWatching = content.continueWatching.kept(),
            recentlyAdded = content.recentlyAdded.kept(),
            recentReleases = content.recentReleases.kept(),
        )
    }

    private fun title(
        mapper: SiloMapper,
        card: SiloCard,
        nextUp: Boolean,
    ): HomeScreenTitle {
        val item = mapper.item(card)
        return HomeScreenTitle(
            item = item,
            durationMs = item.runtimeMs,
            lastPlayedAt = instantMs(card.progressUpdatedAt),
            nextUp = nextUp,
        )
    }

    private fun released(card: SiloCard, today: LocalDate): Boolean {
        val text = (card.releaseDate ?: card.firstAirDate)?.take(DATE_LENGTH) ?: return false
        return try {
            !LocalDate.parse(text).isAfter(today)
        } catch (e: DateTimeParseException) {
            false
        }
    }

    private const val DATE_LENGTH = 10

    /** An RFC 3339 instant as epoch ms; null for none or not one. */
    internal fun instantMs(text: String?): Long? = text?.takeIf { it.isNotBlank() }?.let {
        try {
            OffsetDateTime.parse(it).toInstant().toEpochMilli()
        } catch (e: DateTimeParseException) {
            null
        }
    }
}
