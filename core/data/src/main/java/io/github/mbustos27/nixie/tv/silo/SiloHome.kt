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

/**
 * The home's sections (`SectionCollection`), read for their ids. TV 1.2.1: with each one's `title_key`, which tells
 * Continue Watching from Continue Listening and Continue Reading (all three are `continue_watching` sections), and the
 * first card listed (`item_limit=1`), which tells a video row when there is no key.
 */
@Serializable
internal data class SiloSectionHeads(val sections: List<Head>) {
    @Serializable
    data class Head(
        val id: String = "",
        @SerialName("section_type") val sectionType: String = "",
        @SerialName("title_key") val titleKey: String? = null,
        val items: List<HeadCard> = emptyList(),
    )

    /** A listed card, read for its kind only (any section's cards: no member is required). */
    @Serializable
    data class HeadCard(val type: String = "")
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
 * Home's two rows of one read, each in Silo's order. [continueWatching] is the titles under way of Silo's Continue
 * Watching row (`in_progress`); [nextUp] is Silo's own Next Up row when the profile has one (its Next Up mode
 * "separate"), else the next episodes (`next_up`) Silo's default "combined" mode puts in the Continue Watching row
 * (desktop 1.23.3; TV 1.2.1 left them in Continue watching, and Up next was empty for good on such a profile). Each
 * card keeps its `item_source`. TV 1.2 (F5): [moreContinue] and [moreNextUp]: Silo holds more of that row than the read
 * kept (See all).
 */
class SiloRowCards(
    val continueWatching: List<SiloCard>,
    val nextUp: List<SiloCard>,
    val moreContinue: Boolean = false,
    val moreNextUp: Boolean = false,
    /**
     * TV 1.4.2: a later page of the row's section could not be read, so the row may be short of titles Silo holds.
     * Home shows what it has; See all, which is asked for all of them, takes it as a read that failed.
     */
    val continueCutShort: Boolean = false,
    val nextUpCutShort: Boolean = false,
)

/**
 * TV 1.1 (B, the review's Minor 5): what Up next follows besides Silo's own rules, as Settings › Home says and as the
 * Jellyfin path asks its server: shows being watched again ([rewatching]) and nothing last watched more than
 * [ContinueWatchingRules.NEXT_UP_DAYS] days before [nowMs] (Silo names no such cutoff). Desktop 1.23.3: with
 * [rewatching] off, a next episode Silo lists marked watched (the next one of a show watched again) is left out of Up
 * next too, in either Next Up mode: Silo's rows aren't asked without them.
 */
data class UpNextRules(val rewatching: Boolean, val nowMs: Long = System.currentTimeMillis()) {
    val cutoffMs: Long get() = nowMs - ContinueWatchingRules.NEXT_UP_DAYS * DAY_MS

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}

/**
 * TV 1.1 (B): Home's two rows on a Silo session (HomeStart through `HomeParts.nixieSiloRows`): Continue watching and
 * Up next share one read of Silo's home rows ([SiloHome.rowCards]), asked once whichever row asks first.
 * The cards go through Home's own rules ([facts]: [SiloUserData.rowFacts]) and become Glacier's cards through
 * [SiloMapper]; [screen] is the profile's age limit (AgeFilter). [label] names the reader in the rows' log lines.
 */
class SiloRowTitles(
    private val silo: SiloSession,
    private val screen: suspend (List<MediaItem>) -> List<MediaItem>,
    private val rules: UpNextRules? = null,
    // TV 1.2 (F5): See all reads the two rows past Home's
    private val continueMost: Int = SiloHome.CONTINUE_MOST,
    private val nextUpMost: Int = SiloHome.NEXT_UP_MOST,
    private val label: String = "Home",
    // See all reads the combined section on as far as a section is read; Home one page more at most
    private val combinedPages: Int = SiloHome.COMBINED_PAGES_MOST,
) : RowTitles<SiloCard> {
    private val mapper = SiloMapper(silo.siloUrl, silo.ids)
    private val lock = Mutex()
    private var read: Result<SiloRowCards>? = null

    // the one read the two rows share; a failure is shared too (a second request would only fail the same way)
    private suspend fun cards(): SiloRowCards = lock.withLock {
        read ?: runSuspendCatching { SiloHome.rowCards(silo, continueMost, nextUpMost, rules, label, combinedPages) }
            .also { read = it }
    }.getOrThrow()

    override suspend fun resume(): List<SiloCard> = cards().continueWatching

    override suspend fun nextUp(): List<SiloCard> = cards().nextUp

    override suspend fun nixieMore(): Pair<Boolean, Boolean> = cards().let { it.moreContinue to it.moreNextUp }

    /** TV 1.4.2: whether a later page of Continue watching's (first) or Up next's (second) section failed. */
    suspend fun cutShort(): Pair<Boolean, Boolean> = cards().let { it.continueCutShort to it.nextUpCutShort }

    override suspend fun items(titles: List<SiloCard>): List<MediaItem> = screen(titles.map(mapper::item))

    override fun facts(title: SiloCard): RowFacts = SiloHome.facts(mapper, title)
}

/**
 * TV 1.1 (B): Home, the user data and the launcher's rows on Silo's own API (`/api/v2`), as desktop 1.11 learned them
 * (fluentfin-mpv `SiloClient.Home.cs` and its review). Every request goes through the profile's [SiloSession]
 * (refreshed when due, a 401 refreshed and replayed once, held by the account's pauses: the budget), and every answer
 * becomes Glacier's models through [SiloMapper] and [SiloIds].
 * - **Continue watching and Up next** are one read of Silo's own rows. Continue watching is the titles under way
 *   (`in_progress`) of the profile's Continue Watching section, in Silo's order. Up next is the profile's own
 *   `next_up` section, which Silo lists only in its "separate" Next Up mode (Settings' year and its added shows
 *   watched again apply only then); with none listed (Silo's default, "combined"), Up next is the Continue Watching
 *   section's next episodes (`next_up` cards with no resume point), in Silo's order, each row with its own most
 *   (desktop 1.23.3). A section with more cards (`has_more`, or full at its own `item_limit`:
 *   [SiloSection.holdsMore]) is paged on (`catalog?source=section`) until its row is full, [SECTION_PAGES_MOST] pages
 *   at most; the combined section until both rows are full, and for Home and the launcher one page more at most
 *   ([COMBINED_PAGES_MOST]; See all reads on). The sections are listed at every read (`home/sections`, as
 *   Silo's own page lists them; Continue Watching by its `title_key`, so Continue Listening or Reading is never taken
 *   for it); a row Silo doesn't list is empty. Only a server with no home sections lists Continue watching from
 *   `progress?status=in_progress`. One log line per row says what was found and what was left out.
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

    /**
     * The most further pages Home and the launcher read of the section that holds both rows (Silo's "combined" Next Up
     * mode): its first read seldom fills both, and each Home load and each launcher sync would read on.
     */
    const val COMBINED_PAGES_MOST = 1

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

    /** TV 1.2.1: Continue Watching's `title_key` (the QA server and desktop 1.12.3, 2026-12-08). */
    internal const val CONTINUE_WATCHING_KEY = "home.section.continueWatching"

    /** TV 1.2.1: the `title_key`s of Silo's other `continue_watching` rows, never Continue watching's. */
    private val OTHER_CONTINUE_KEYS = setOf("home.section.continueListening", "home.section.continueReading")

    // per server: it refused item_limit (an older one)
    private val noItemLimit: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** TV 1.2.1: where the rows' lines go (one per row, at the log's normal level); tests read them. */
    @Volatile internal var logRow: (String) -> Unit = { Log.i(TAG, it) }

    /** Tests: what was learned of the servers is forgotten. */
    internal fun forget() {
        noItemLimit.clear()
        rewatchNext.clear()
        logRow = { Log.i(TAG, it) }
    }

    private fun mapper(silo: SiloSession) = SiloMapper(silo.siloUrl, silo.ids)

    /**
     * What Home's rules read of a card ([SiloUserData.rowFacts]), under the ids the mapper gives it. TV 1.2.1: a card
     * Silo lists to go on with counts as not watched, as Silo counts it: one under way with a resume point (a title
     * watched before and started again keeps Silo's watched mark), and a next episode. So Home's watched filter never
     * drops what [rowCards] kept (a next episode marked watched is left out there, when Settings say so:
     * [UpNextRules.rewatching]).
     */
    internal fun facts(mapper: SiloMapper, card: SiloCard): RowFacts {
        val data = SiloUserData.of(card)
        val facts = data.rowFacts(mapper.idOf(card), card.seriesId?.let { mapper.ids.remember(SiloIdKind.Item, it) })
        val toGoOn = when (card.itemSource) {
            IN_PROGRESS -> data.positionMs > 0
            NEXT_UP -> true
            else -> false
        }
        return if (toGoOn && facts.played) facts.copy(played = false) else facts
    }

    /** A catalog read's path: [query], then the list's paging and Home's pictures. */
    private fun catalog(query: String, limit: Int) = "/api/v2/catalog?$query&limit=$limit&skip_total=true&$PICTURES"

    private fun homeKey(silo: SiloSession) = "${silo.serverId}/${silo.userId}"

    /** A card TV shows (films, shows, seasons, episodes; not books, music or podcasts). */
    private fun shown(card: SiloCard) = video(card.type)

    private fun video(type: String) = SiloMapper.kindOf(type) in SHOWN

    // ---- Home's rows

    /**
     * Continue watching and Up next, one read of Silo's own rows. Continue watching is the Continue Watching section's
     * films and episodes, each once, at most [continueMost], in Silo's order (newest activity first). Up next is the
     * profile's own `next_up` section (Silo's "separate" mode), at most [nextUpMost], less anything already in Continue
     * watching; Settings' year and its added shows watched again ([withRules]) apply to it, and only to it.
     *
     * Desktop 1.23.3: with no `next_up` section listed (Silo's default, "combined"), the Continue Watching section's
     * next episodes are Up next, in Silo's order, and Continue watching keeps the titles under way. A next episode is
     * a card whose `item_source` is `next_up` (else one with no `position_seconds`) and that has no resume point; a
     * `next_up` card with one is under way and stays in Continue watching. Each row has its own most: a next episode
     * takes none of Continue watching's places. With [UpNextRules.rewatching] off, a next episode marked watched is
     * left out of Up next, in either mode.
     *
     * More of a section is read while it says it has more and its row isn't full, [SECTION_PAGES_MOST] pages at most.
     * The combined section is read on while either row has room, [combinedPages] pages at most: one for Home and the
     * launcher, so a Home load is never more than one request longer; See all passes [SECTION_PAGES_MOST]. When some
     * of it is left unread, an Up next that shows a card ends with See all. A section that can't be read throws, so
     * neither row is answered and Home keeps what it showed of both. [label] names the reader in the log lines.
     */
    suspend fun rowCards(
        silo: SiloSession,
        continueMost: Int = CONTINUE_MOST,
        nextUpMost: Int = NEXT_UP_MOST,
        rules: UpNextRules? = null,
        label: String = "Home",
        combinedPages: Int = COMBINED_PAGES_MOST,
    ): SiloRowCards {
        val found = homeRows(silo)
        if (found is Lookup.NoHome) {
            // a server with no home sections: the progress lists
            val why = "no home sections on this server (${found.status})"
            return fromProgress(silo, continueMost, nextUpMost, rules).also {
                val under = it.continueWatching.size
                logRow("$label's Continue watching: $why; $under under way from the progress list")
                logRow("$label's Up next: $why; ${it.nextUp.size} next episodes of shows finished last")
            }
        }
        val listed = found as Lookup.Listed
        val ids = listed.ids
        // desktop 1.23.3: no Next Up row of Silo's own, so the Continue Watching section's next episodes are Up next's
        val taken = if (ids.nextUp == null) mutableListOf<SiloCard>() else null
        val continuing = Row(continueMost, null, taken) { if (it.positionSeconds == null) NEXT_UP else IN_PROGRESS }
        // Up next's row; from the taken cards only once they are all read (a show's next episode can come before its
        // episode under way)
        val nextRow = {
            Row(nextUpMost, continuing.underWay, watchedOut = rules?.rewatching == false) { NEXT_UP }
                .also { row -> taken?.let(row::add) }
        }
        // TV 1.2 (F5): what of a section is left unread once its row is full (null: a page of it failed). The section
        // that holds both rows is read on while either has room, combinedPages at most
        val pages = if (taken != null) combinedPages else SECTION_PAGES_MOST
        val unreadContinue = readOn(silo, ids.continuing, listed.continuing, continuing, pages) {
            continuing.full && (taken == null || nextRow().full)
        }
        val next = nextRow()
        // TV 1.4.2: a page of Up next's own section failed (the combined section's is Continue watching's read)
        var nextFailed = taken != null && unreadContinue == null
        val moreNextUp = if (taken != null) {
            // what is left unread may hold next episodes too: See all reads on. Not beside an empty Up next (See all
            // may find none), and not for a page that failed
            next.cut || (unreadContinue == true && next.cards.isNotEmpty())
        } else {
            val unreadNext = readOn(silo, ids.nextUp, listed.nextUp, next, SECTION_PAGES_MOST) { next.full }
            nextFailed = unreadNext == null
            next.cut || (unreadNext != false && next.full)
        }
        val cards = SiloRowCards(
            continuing.cards,
            next.cards,
            moreContinue = continuing.cut || (unreadContinue != false && continuing.full),
            moreNextUp = moreNextUp,
            // a row that is full has all it was asked for, whatever the page behind it did
            continueCutShort = unreadContinue == null && !continuing.full,
            nextUpCutShort = nextFailed && !next.full,
        )
        SiloHides.note(silo, cards.continueWatching) // TV 1.2 (B8): each card's progress_updated_at, for its hide
        // Settings' year and its added shows watched again only beside Silo's own Next Up row (they read the finished
        // titles; the combined section's next episodes are as Silo lists them)
        val ruled = if (listed.nextUp != null && rules != null) withRules(silo, cards, rules, nextUpMost) else null
        val continueHow = listed.how(ids.continuing, listed.continuing, ids.how)
        logRow("$label's Continue watching: Silo's row $continueHow; ${continuing.line()}")
        val nextUpListed = when {
            ids.nextUp != null -> "found"
            ids.continuing == null -> "not listed, and no Continue watching row to take next episodes from"
            else -> "not listed, its cards taken from Continue watching's row (Silo lists no separate one)"
        }
        val nextUpHow = listed.how(ids.nextUp, listed.nextUp, nextUpListed)
        logRow("$label's Up next: Silo's row $nextUpHow; ${next.line()}${ruled?.line().orEmpty()}")
        return ruled?.cards ?: cards
    }

    /**
     * One of Silo's rows as its section's pages fill it, in Silo's order: films and episodes only, each title once,
     * none the other row shows ([elsewhere]: its titles and their shows), at most [most]; a card with no
     * `item_source` takes [source]'s. Desktop 1.23.3: the section's next episodes go to [taken] (Up next's, when Silo
     * lists no Next Up row of its own) and take none of this row's places; [watchedOut] leaves out a next episode
     * marked watched (Settings' shows watched again, off).
     */
    private class Row(
        val most: Int,
        private val elsewhere: Set<String>?,
        private val taken: MutableList<SiloCard>? = null,
        private val watchedOut: Boolean = false,
        private val source: (SiloCard) -> String,
    ) {
        val cards = mutableListOf<SiloCard>()

        /** The titles this row shows and their shows (Silo's ids), which the other row leaves out. */
        val shown = HashSet<String>()

        /**
         * [shown], and where this row gives its next episodes away ([taken]) the titles under way past its most too:
         * their shows are under way all the same, so their next episodes aren't Up next's.
         */
        val underWay = HashSet<String>()
        private val seen = HashSet<String>()

        /** Cards read so far (where the next page of the section starts). */
        var read = 0
            private set

        val full get() = cards.size >= most

        /** TV 1.2 (F5): a card of the row came after it was full. */
        val cut get() = over > 0

        // what was left out, for the log line
        private var notVideo = 0
        private var repeated = 0
        private var inOtherRow = 0
        private var watchedAgain = 0
        private var over = 0

        fun add(page: List<SiloCard>) {
            read += page.size
            for (card in page) {
                when {
                    !shown(card) -> notVideo++
                    !seen.add(card.contentId) -> repeated++
                    otherRowHas(card) -> inOtherRow++
                    taken != null && nextEpisode(card) -> taken += card
                    watchedOut && watchedNext(card) -> watchedAgain++
                    full -> pastMost(card)
                    else -> keep(card)
                }
            }
        }

        // a card of the row after it was full; where the row gives its next episodes away, a title under way all the same
        private fun pastMost(card: SiloCard) {
            over++
            if (taken != null) noteUnderWay(card)
        }

        private fun noteUnderWay(card: SiloCard) {
            underWay += card.contentId
            card.seriesId?.let { underWay += it }
        }

        private fun otherRowHas(card: SiloCard) =
            elsewhere != null && (card.contentId in elsewhere || card.seriesId in elsewhere)

        // an episode Silo lists to watch next, with nothing to resume. TV 1.4.2: an episode only: a film with no
        // position on a Silo that sends no item_source is no next episode, and stays in Continue watching (as in 1.4.1)
        private fun nextEpisode(card: SiloCard) = SiloMapper.kindOf(card.type) == ItemKind.Episode &&
            (card.itemSource ?: source(card)) == NEXT_UP && SiloUserData.of(card).positionMs <= 0

        // the next episode of a show watched again: marked watched, with nothing to resume
        private fun watchedNext(card: SiloCard) = SiloUserData.of(card).let { it.played && it.positionMs <= 0 }

        private fun keep(card: SiloCard) {
            val kind = card.itemSource ?: source(card)
            // where this row gives its next episodes away, a next_up card it keeps has a resume point: it is under way
            // (its press resumes, its menu has Remove, its hide is continue_watching's)
            cards += when {
                taken != null && kind == NEXT_UP -> card.copy(itemSource = IN_PROGRESS)
                card.itemSource != null -> card
                else -> card.copy(itemSource = kind)
            }
            shown += card.contentId
            card.seriesId?.let { shown += it }
            noteUnderWay(card)
        }

        /** Counts only: no title, no id, no address. */
        fun line(): String {
            val under = cards.count { it.itemSource == IN_PROGRESS }
            val next = cards.count { it.itemSource == NEXT_UP }
            val other = (cards.size - under - next).takeIf { it > 0 }?.let { ", $it other" }.orEmpty()
            val why = listOf(
                notVideo to "not a film or an episode",
                inOtherRow to "in Continue watching",
                watchedAgain to "watched again, off in Settings",
                repeated to "repeated",
                over to "past the row's $most",
            ).filter { it.first > 0 }.joinToString { "${it.first} ${it.second}" }
            val out = notVideo + inOtherRow + watchedAgain + repeated + over
            return "${cards.size} shown ($under in progress, $next up next$other), $out left out" +
                why.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
        }
    }

    private const val IN_PROGRESS = "in_progress"
    private const val NEXT_UP = "next_up"

    /**
     * Silo's two rows on a profile's home as `home/sections` lists them (it leaves out a row with no cards): Continue
     * Watching's section ([how] it was found, or why not), and the profile's own Next Up section, listed only in Silo's
     * "separate" Next Up mode. Null: not listed.
     */
    private class HomeIds(
        val continuing: String?,
        val nextUp: String?,
        val how: String,
    )

    private sealed interface Lookup {
        /** The rows' sections as read; null: not listed, or listed and gone at its read (an empty row this time). */
        class Listed(
            val ids: HomeIds,
            val continuing: SiloSection?,
            val nextUp: SiloSection?,
        ) : Lookup {
            fun how(
                id: String?,
                section: SiloSection?,
                listedHow: String,
            ) = if (id != null && section == null) "listed, then gone at its read" else listedHow
        }

        class NoHome(val status: Int) : Lookup
    }

    /**
     * TV 1.2.1: Silo's rows, listed at every read as Silo's own page lists them (desktop 1.12.3): the profile's rows,
     * their order and its Next Up mode can change while Nixie runs, and an empty row isn't listed. Its two sections are
     * then read side by side.
     */
    private suspend fun homeRows(silo: SiloSession): Lookup {
        val heads = try {
            homeRead(silo, "/api/v2/home/sections?image_size=small", 1).siloAs(SiloSectionHeads.serializer())
        } catch (e: SiloError) {
            if (noSections(e)) return Lookup.NoHome(e.status)
            throw e
        }
        val ids = idsOf(heads.sections)
        return coroutineScope {
            val nextUp = ids.nextUp?.let { async { readListed(silo, it) } }
            Lookup.Listed(ids, ids.continuing?.let { readListed(silo, it) }, nextUp?.await())
        }
    }

    // a listed section's cards; null when it is gone at its read (the profile's home laid out again meanwhile)
    private suspend fun readListed(silo: SiloSession, id: String): SiloSection? = try {
        readSection(silo, id)
    } catch (e: SiloError) {
        if (e.status != NOT_FOUND) throw e
        null
    }

    /**
     * TV 1.2.1: Home's two rows among the sections Silo lists (desktop 1.12.3's rule). Continue watching is the
     * `continue_watching` section whose `title_key` is Continue Watching's; Continue Listening and Continue Reading
     * share its `section_type`, and the setting that tells them apart isn't sent. With none (a row renamed, an older
     * Silo with no keys): the first other `continue_watching` section, not keyed as Listening or Reading, whose listed
     * cards are films or episodes. Up next is the `next_up` section, listed only when the profile's Next Up mode is
     * "separate".
     */
    private fun idsOf(heads: List<SiloSectionHeads.Head>): HomeIds {
        val listed = heads.filter { it.id.isNotEmpty() }
        val continues = listed.filter { it.sectionType == CONTINUE_SECTION }
        val nextUp = listed.firstOrNull { it.sectionType == NEXT_UP_SECTION }?.id
        continues.firstOrNull { it.titleKey == CONTINUE_WATCHING_KEY }
            ?.let { return HomeIds(it.id, nextUp, "found by its title key") }
        continues.firstOrNull { head -> head.titleKey !in OTHER_CONTINUE_KEYS && head.items.all { video(it.type) } }
            ?.let { return HomeIds(it.id, nextUp, "found by its cards (no title key)") }
        val why = if (continues.isEmpty()) {
            "not listed (off on this profile's Home, or no cards)"
        } else {
            "not listed (${continues.size} other continue rows passed over)"
        }
        return HomeIds(null, nextUp, why)
    }

    private const val CONTINUE_SECTION = "continue_watching"
    private const val NEXT_UP_SECTION = "next_up"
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

    // a listed section's first read into its row, and more of it while it holds more and isn't [done]: whether some of
    // it is left unread (null: a page of it failed); a section not listed, or gone at its read, has nothing
    private suspend fun readOn(
        silo: SiloSession,
        sectionId: String?,
        section: SiloSection?,
        row: Row,
        pagesMost: Int,
        done: () -> Boolean,
    ): Boolean? {
        if (sectionId == null || section == null) return false
        row.add(section.items)
        return when {
            !section.holdsMore -> false
            done() -> true
            else -> moreOfSection(silo, sectionId, row, pagesMost, done)
        }
    }

    // the rest of a section that has more than one read gives: the catalog pages it from where the read ended, until
    // [done] (its row is full), [pagesMost] pages at most; what came before a page that fails stands. TV 1.2 (F5):
    // whether some of it is left unread; null when a page failed (not known)
    private suspend fun moreOfSection(
        silo: SiloSession,
        sectionId: String,
        row: Row,
        pagesMost: Int,
        done: () -> Boolean,
    ): Boolean? {
        val query = catalog("source=section&scope=home&section_id=${segment(sectionId)}", SECTION_CARDS)
        var cursor: String? = null
        var pages = 0
        var more = true
        try {
            while (more && pages++ < pagesMost && !done()) {
                val path = cursor?.let { "$query&cursor=${segment(it)}" } ?: "$query&seek=${row.read}"
                val page = silo.get(path).siloAs(SiloPage.serializer(SiloCard.serializer()))
                row.add(page.items)
                cursor = page.page?.takeIf { it.hasMore }?.nextCursor
                more = cursor != null
            }
        } catch (e: SiloError) {
            Log.w(TAG, "More of a home row failed (${e.failure} ${e.status} ${e.code.orEmpty()})")
            return null
        }
        return more
    }

    // the two rows on a server with no home sections (the review's Minor 4; TV 1.2.1: a home that lists no Continue
    // Watching row has none, as on Silo's own page): the newest progress under way, each title read; Up next from the
    // shows finished last, each show's next episode its play_content_id (a fresh read)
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
        // TV 1.2.1: listed under way by Silo, so each counts as under way (SiloHome.facts), a rewatch too
        val underWay = titleCards(silo, ids).filter(::shown).map { it.copy(itemSource = IN_PROGRESS) }
        // TV 1.2 (F5): a full page may have more behind it
        val more = entries.size >= asked
        val finished = try {
            completions(silo, rules?.cutoffMs)
        } catch (e: SiloError) {
            Log.w(TAG, "The finished titles couldn't be read (${e.failure} ${e.status}); no Up next")
            return SiloRowCards(underWay, emptyList(), moreContinue = more)
        }
        val going = underWay.mapNotNullTo(HashSet()) { it.seriesId }
        val shows = finished.shows().filter { it !in going }.take(minOf(nextUpMost, FALLBACK_SHOWS))
        val nextUp = shows.mapNotNull { show ->
            val series = titleCard(silo, show, "image_size=small") ?: return@mapNotNull null
            nextOf(series)?.let { titleCard(silo, it) }?.copy(itemSource = NEXT_UP)
        }
        return SiloRowCards(underWay, nextUp, moreContinue = more)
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

    /** Up next after Settings' rules, and what they did (for the row's log line). */
    private class Ruled(
        val cards: SiloRowCards,
        val stale: Int,
        val rewatches: Int,
    ) {
        fun line() = "; Settings' rules: $stale last watched over a year ago left out, " +
            "$rewatches shows watched again added"
    }

    /**
     * Settings › Home's rules over Silo's own Next Up row (the review's Minor 5; TV 1.2.1: only in Silo's "separate"
     * Next Up mode, never over the combined section's next episodes): a show last finished before the year's cutoff
     * goes, and with [UpNextRules.rewatching] the shows being watched again come after Silo's own. What can't be read
     * leaves Silo's rows as they are.
     */
    private suspend fun withRules(
        silo: SiloSession,
        cards: SiloRowCards,
        rules: UpNextRules,
        nextUpMost: Int,
    ): Ruled {
        if (cards.nextUp.isEmpty() && !rules.rewatching) return Ruled(cards, 0, 0)
        val finished = try {
            completions(silo, rules.cutoffMs)
        } catch (e: SiloError) {
            Log.w(TAG, "The finished titles couldn't be read (${e.failure} ${e.status}); Up next as Silo has it")
            return Ruled(cards, 0, 0)
        }
        val nextUp = cards.nextUp.filterNot { stale(it, finished) }
        val room = nextUpMost - nextUp.size
        val again = if (rules.rewatching && room > 0) rewatches(silo, finished, cards, room) else emptyList()
        val ruled = SiloRowCards(
            cards.continueWatching,
            nextUp + again,
            cards.moreContinue,
            cards.moreNextUp,
            cards.continueCutShort,
            cards.nextUpCutShort,
        )
        return Ruled(ruled, cards.nextUp.size - nextUp.size, again.size)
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
        val shown = (cards.continueWatching + cards.nextUp).mapNotNullTo(HashSet()) { it.seriesId }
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
     * Continue watching then Up next as Home shows them (WatchNextRules; desktop 1.23.3: the titles under way first,
     * each a "continue" one, then the next episodes, each a "next" one, in either Next Up mode: the Jellyfin path's
     * 20 resumed and 20 next), the newest titles and the latest releases.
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
            // at most 20 under way, then at most 20 next episodes (Silo's own Next Up row, else the ones in its
            // Continue Watching row), each row with its own most: TV 1.2's checks (queue 2: 34, not 20)
            val rows = async { rowCards(silo, LAUNCHER_MOST, LAUNCHER_MOST, rules, label = "The launcher") }
            val added = async { catalogCards(silo, catalog("type=video&sort=-added_at", LAUNCHER_MOST)) }
            val releases = async {
                val today = LocalDate.now(ZoneOffset.UTC)
                // announced titles carry future dates: twice as many asked, the released ones kept
                catalogCards(silo, catalog("type=video&sort=-release_date", LAUNCHER_MOST * 2))
                    .filter { released(it, today) }.take(LAUNCHER_MOST)
            }
            val cards = rows.await()
            val continuing = WatchNextRules.titlesOf(cards.continueWatching, cards.nextUp, settings, localNow()) {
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
