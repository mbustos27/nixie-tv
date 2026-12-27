// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// ReturnCount: each read's early ways out (no window open, a route this Silo hasn't) are the rule, not the exception.
@file:Suppress("ReturnCount", "TooManyFunctions")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.jellyfin.runSuspendCatching
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.NixieExtrasAnswer
import io.github.mbustos27.nixie.tv.data.NixieForYouAgain
import io.github.mbustos27.nixie.tv.data.NixieForYouRow
import io.github.mbustos27.nixie.tv.data.NixieHoliday
import io.github.mbustos27.nixie.tv.data.NixieSeasonalRow
import io.github.mbustos27.nixie.tv.data.NixieWatchlistRow
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The holidays Silo's Seasonal Picks rows can follow (`SeasonalThemeCatalog`), read for Nixie's three. */
@Serializable
internal data class SiloSeasonalThemes(val themes: List<Theme> = emptyList()) {
    @Serializable
    data class Theme(
        val key: String = "",
        val name: String? = null,
        val vibes: List<Vibe> = emptyList(),
    )

    @Serializable
    data class Vibe(
        val key: String? = null,
        val name: String? = null,
        val title: String? = null,
    )
}

/** The profile's Home rows as it sees them (`ProfileSectionSettingCollection`), read for the Seasonal Picks ones. */
@Serializable
internal data class SiloSectionSettings(val items: List<Row> = emptyList()) {
    @Serializable
    data class Row(
        val id: String = "",
        @SerialName("section_type") val sectionType: String = "",
        val hidden: Boolean = false,
    )
}

/** A Seasonal Picks row's cards (`Section`), with what names its holiday. */
@Serializable
internal data class SiloSeasonalSection(
    val id: String = "",
    val title: String? = null,
    @SerialName("title_key") val titleKey: String? = null,
    val items: List<SiloCard> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("total_count") val totalCount: Int? = null,
)

/**
 * TV 1.2 (rows): Home past its two rows on Silo's own API (desktop 1.12's `SiloClient.Watchlist.cs` and
 * `SmartCollections/SiloSeasonal.cs`, docs/SILO-NATIVE.md "The watchlist" and "Seasonal picks"), through the profile's
 * [SiloSession] like every Home read: the account's budget, a short pause waited out, a refused session failing.
 * - **The watchlist row** ([watchlist]): `GET watchlist`, the newest entry first (Silo leaves out a show watched to the
 *   end, and titles the profile may not see), its first [ROW_MOST] films and shows, [WATCHLIST_PAGE] a page and at
 *   most [WATCHLIST_PAGES_MOST] pages. Only the library's titles: a title the library doesn't have
 *   (`watchlist/titles`) shows here once the library gets it, as on desktop.
 * - **The seasonal rows** ([seasonal]): only while one of Nixie's holiday windows is open on the TV's date
 *   ([NixieHoliday]); the rest of the year nothing is asked. Silo's holidays (`sections/seasonal-themes`), the profile's
 *   Seasonal Picks rows it shows (`profile/sections/settings`, at most [SECTIONS_MOST]), then each row's cards
 *   (`home/sections/{id}/items`): its holiday from its `title_key`, else its title. A holiday whose window is open gets
 *   a row with at least [FEWEST] titles, in Nixie's order ([nixieOrder]). Home reads them once a day for each profile
 *   (as desktop does) and keeps them for its reloads that day. The TV keeps no index, so unlike desktop it keeps no
 *   picks from last season: a holiday's row comes once Silo's own row is on it.
 * - **See all** ([allOfWatchlist], [allOfHoliday]): a row read on past Home's, at most [SEE_ALL_MOST] titles.
 * A route this Silo hasn't, or one the profile may not use (404, 403), is "none". Nothing is written.
 */
object SiloRows {
    /** The cards of a row on Home (as Home's other rows). */
    const val ROW_MOST = 16

    /** The most titles See all reads. */
    const val SEE_ALL_MOST = 200

    /** A page of the watchlist (Silo's most is 200). */
    const val WATCHLIST_PAGE = 100

    /** Pages of the watchlist read at most, for Home's row and for See all: one of mostly books ends there. */
    const val WATCHLIST_PAGES_MOST = 3

    /** Seasonal Picks rows read at most (a server's row and the profile's own). */
    const val SECTIONS_MOST = 4

    /** A holiday's row needs this many titles (desktop's SeasonalBuilder.Fewest). */
    const val FEWEST = 3

    /** Silo's key of a seasonal row's in-season title: `home.section.seasonal.<theme>.<vibe>`. */
    const val TITLE_KEY_PREFIX = "home.section.seasonal."

    private const val SEASONAL_SECTION = "seasonal_themed"
    private const val TAG = "SiloRows"
    private const val FORBIDDEN = 403
    private const val NOT_FOUND = 404
    private const val UNPROCESSABLE = 422
    internal const val SECTION_CARDS = 100

    /** Home's extras: the watchlist row and the seasonal rows open on [today], each failing on its own (null). */
    suspend fun extras(
        silo: SiloSession,
        today: LocalDate,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): NixieExtrasAnswer = withContext(Dispatchers.IO) {
        val watchlist = async {
            runCatching { watchlist(silo, screen) }
                .onFailure { Log.w(TAG, "The watchlist row couldn't be read (${why(it)})") }.getOrNull()
        }
        val seasonal = async {
            runCatching { seasonalOfTheDay(silo, today, screen) }
                .onFailure { Log.w(TAG, "The seasonal rows couldn't be read (${why(it)})") }.getOrNull()
        }
        NixieExtrasAnswer(watchlist.await(), seasonal.await())
    }

    /** TV 1.5: Home's For you rows ([SiloForYou]), an answer of their own; null when they couldn't be read. */
    suspend fun forYou(
        silo: SiloSession,
        today: LocalDate,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): List<NixieForYouRow>? = withContext(Dispatchers.IO) {
        runSuspendCatching { SiloForYou.rows(silo, today, screen) }
            .onFailure { Log.w(TAG, "The For you rows couldn't be read (${why(it)})") }.getOrNull()
    }

    /** TV 1.5.0: Home's For you rows ranked anew ([SiloForYou.again]); null when they couldn't be read. */
    suspend fun forYouAgain(
        silo: SiloSession,
        today: LocalDate,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): NixieForYouAgain? = withContext(Dispatchers.IO) {
        runSuspendCatching { SiloForYou.again(silo, today, screen) }
            .onFailure { Log.w(TAG, "The For you rows couldn't be ranked again (${why(it)})") }.getOrNull()
    }

    /** What the log says of a failed read: its kind and status, never its message, which can quote a title. */
    fun why(e: Throwable): String = (e as? SiloError)?.let { "${it.failure} ${it.status}" } ?: e.javaClass.simpleName

    // ---- the watchlist (B6)

    /** Home's watchlist row: its newest [ROW_MOST] titles, and whether there are more (See all). */
    suspend fun watchlist(silo: SiloSession, screen: suspend (List<MediaItem>) -> List<MediaItem>): NixieWatchlistRow {
        val (cards, more) = watchlistCards(silo, ROW_MOST) ?: return NixieWatchlistRow(emptyList(), more = false)
        Log.d(TAG, "The watchlist row: ${cards.size} titles${if (more) ", more on Silo" else ""}")
        return NixieWatchlistRow(screen(cards.map(SiloMapper(silo.siloUrl, silo.ids)::item)), more)
    }

    // the watchlist's newest [most] cards (films and shows), [WATCHLIST_PAGE] a page and at most [WATCHLIST_PAGES_MOST]
    // pages, and whether Silo holds more (a card past [most], or a page left unread); null for a Silo that has no
    // watchlist, or one the profile may not use
    private suspend fun watchlistCards(silo: SiloSession, most: Int): Pair<List<SiloCard>, Boolean>? {
        val found = mutableListOf<SiloCard>()
        val seen = HashSet<String>()
        var cursor: String? = null
        var pages = 0
        var cut = false
        do {
            val after = cursor?.let { "&cursor=${segment(it)}" }.orEmpty()
            val path = "/api/v2/watchlist?limit=$WATCHLIST_PAGE&${SiloHome.PICTURES}$after"
            val answer = try {
                silo.get(path).siloAs(SiloPage.serializer(SiloCard.serializer()))
            } catch (e: SiloError) {
                if (found.isEmpty() && none(e)) return null
                throw e
            }
            answer.items.filter { shown(it) && seen.add(it.contentId) }.forEach {
                if (found.size < most) found += it else cut = true
            }
            cursor = answer.page?.takeIf { it.hasMore }?.nextCursor
        } while (cursor != null && found.size < most && ++pages < WATCHLIST_PAGES_MOST)
        return found to (cut || cursor != null)
    }

    // ---- the seasonal rows (B7)

    /**
     * The seasonal rows open on [today], in Nixie's order: each holiday whose window is open and that Silo's Seasonal
     * Picks rows are on now, with at least [FEWEST] titles. None, and nothing asked, outside every window.
     */
    suspend fun seasonal(
        silo: SiloSession,
        today: LocalDate,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): List<NixieSeasonalRow> = rowsOf(silo, picksOn(silo, today), screen)

    /**
     * Home's seasonal rows ([seasonal]): Silo's picks are read once a day for each profile, as desktop reads them, and
     * kept for Home's reloads that day (back from the player, Retry); each reload screens them again for the age limit.
     * A read that fails is not kept.
     */
    private suspend fun seasonalOfTheDay(
        silo: SiloSession,
        today: LocalDate,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): List<NixieSeasonalRow> {
        val profile = "${silo.serverId}/${silo.userId}"
        val picks = seasonalKept[profile]?.takeIf { it.first == today }?.second
            ?: picksOn(silo, today).also {
                if (seasonalKept.size >= KEPT_MOST) seasonalKept.clear()
                seasonalKept[profile] = today to it
            }
        return rowsOf(silo, picks, screen)
    }

    /** One holiday's picks as Silo had them: its cards in Nixie's order, Silo's rows on it, whether they hold more. */
    internal class HolidayPicks(
        val holiday: NixieHoliday,
        val cards: List<SiloCard>,
        val sections: List<String>,
        val more: Boolean,
    )

    // per server and profile: the day the seasonal picks were read, and what they were
    private val seasonalKept = ConcurrentHashMap<String, Pair<LocalDate, List<HolidayPicks>>>()

    /** Profiles whose seasonal picks are kept at most. */
    private const val KEPT_MOST = 8

    /** Tests: the seasonal picks kept are forgotten. */
    internal fun forget() = seasonalKept.clear()

    // Silo's picks for the holidays open on [today], in Nixie's order; none outside every window (nothing asked)
    private suspend fun picksOn(silo: SiloSession, today: LocalDate): List<HolidayPicks> {
        val open = NixieHoliday.inSeason(today)
        if (open.isEmpty()) return emptyList()
        val picks = seasonalPicks(silo, open, SECTION_CARDS) ?: return emptyList()
        return open.mapNotNull { holiday ->
            picks[holiday]?.let {
                // TV 1.4 (speed): kept all day, so never more than Silo can send for its rows (SECTION_CARDS each); a
                // server that ignores item_limit (the box's fake sent 25,000) kept ~140 MB of a 384 MB heap. The best
                // first, so Home's row is the one it was.
                val ordered = nixieOrder(it.cards)
                val more = it.more || ordered.size > KEPT_CARDS
                HolidayPicks(holiday, ordered.take(KEPT_CARDS), it.sections.toList(), more)
            }
        }
    }

    /** A holiday's cards kept for the day at most: the most [SECTIONS_MOST] rows of [SECTION_CARDS] can hold. */
    internal const val KEPT_CARDS = SECTION_CARDS * SECTIONS_MOST

    /** Tests: the seasonal cards kept for the day, all profiles. */
    internal fun keptCards(): Int = seasonalKept.values.sumOf { (_, picks) -> picks.sumOf { it.cards.size } }

    // the rows of [picks] with at least [FEWEST] titles the profile may see
    private suspend fun rowsOf(
        silo: SiloSession,
        picks: List<HolidayPicks>,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): List<NixieSeasonalRow> {
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        return picks.mapNotNull { found ->
            val titles = screen(found.cards.map(mapper::item))
            if (titles.size < FEWEST) return@mapNotNull null
            NixieSeasonalRow(
                found.holiday,
                titles.take(ROW_MOST),
                found.sections,
                more = titles.size > ROW_MOST || found.more,
            )
        }.also { rows ->
            val shown = rows.joinToString { "${it.holiday.key} ${it.items.size}" }.ifEmpty { "none" }
            Log.i(TAG, "Seasonal rows: ${picks.joinToString { it.holiday.key }.ifEmpty { "no picks" }}; $shown")
        }
    }

    /** One holiday's picks: Silo's cards on it (each once, in Silo's order), its rows' ids, and whether they hold more. */
    private class Picks {
        val cards = mutableListOf<SiloCard>()
        val sections = mutableListOf<String>()
        var more = false
        private val seen = HashSet<String>()

        /** How many cards each row's first read gave (where See all reads it on). */
        val read = HashMap<String, Int>()

        fun add(section: SiloSeasonalSection) {
            sections += section.id
            read[section.id] = section.items.size
            addCards(section.items)
            more = more || section.hasMore || (section.totalCount ?: 0) > section.items.size
        }

        /** Cards of a row already noted; how many were new. */
        fun addCards(items: List<SiloCard>): Int {
            val before = cards.size
            items.filter { shown(it) && seen.add(it.contentId) }.forEach { cards += it }
            return cards.size - before
        }
    }

    // Silo's picks for the [open] holidays, by holiday; null when Silo has none of Nixie's holidays or no such route
    private suspend fun seasonalPicks(
        silo: SiloSession,
        open: List<NixieHoliday>,
        cards: Int,
    ): Map<NixieHoliday, Picks>? {
        // 1. the holidays Silo's rows can follow: their names and vibes' titles (how a row titled by hand is placed)
        val themes = orNone { silo.get("/api/v2/sections/seasonal-themes").siloAs(SiloSeasonalThemes.serializer()) }
            ?: return null
        val titles = titlesOf(themes)
        if (titles.values.none { it in open }) return null
        // 2. the profile's Seasonal Picks rows it shows, in the page's order
        val settings = orNone { silo.get("/api/v2/profile/sections/settings").siloAs(SiloSectionSettings.serializer()) }
            ?: return null
        val rows = settings.items.filter { it.sectionType == SEASONAL_SECTION && !it.hidden && it.id.isNotEmpty() }
            .map { it.id }.distinct().take(SECTIONS_MOST)
        // 3. each row's cards, under the holiday it is on now
        // (a row removed since follows nothing now; one out of season, or on a holiday Nixie has no row for, neither)
        val picks = LinkedHashMap<NixieHoliday, Picks>()
        rows.mapNotNull { id -> orNone { section(silo, id, cards) } }.forEach { section ->
            val holiday = holidayOf(section, titles)
            if (holiday != null && holiday in open) picks.getOrPut(holiday, ::Picks).add(section)
        }
        return picks
    }

    private suspend fun section(
        silo: SiloSession,
        id: String,
        cards: Int,
    ): SiloSeasonalSection {
        val path = "/api/v2/home/sections/${segment(id)}/items?${SiloHome.PICTURES}"
        val answer = try {
            silo.get("$path&item_limit=$cards")
        } catch (e: SiloError) {
            if (e.status != UNPROCESSABLE) throw e
            silo.get(path) // an older Silo: no item_limit
        }
        return answer.siloAs(SiloSeasonalSection.serializer())
    }

    /**
     * The holiday a Seasonal Picks row is on: from its `title_key` (`home.section.seasonal.<theme>.<vibe>`), else from
     * its title (a vibe's title or the holiday's name, as [titles] has them); null when it has no cards (out of season)
     * or is on a holiday Nixie has no row for.
     */
    internal fun holidayOf(section: SiloSeasonalSection, titles: Map<String, NixieHoliday>): NixieHoliday? {
        if (section.items.isEmpty()) return null
        section.titleKey?.takeIf { it.startsWith(TITLE_KEY_PREFIX) }?.let { key ->
            return NixieHoliday.ofKey(key.removePrefix(TITLE_KEY_PREFIX).substringBefore('.'))
        }
        return section.title?.trim()?.lowercase()?.let { titles[it] }
    }

    /** The row and vibe titles (lower case) of Silo's holidays that Nixie has rows for, to the holiday. */
    internal fun titlesOf(themes: SiloSeasonalThemes): Map<String, NixieHoliday> {
        val titles = LinkedHashMap<String, NixieHoliday>()
        for (theme in themes.themes) {
            val holiday = NixieHoliday.ofKey(theme.key) ?: continue
            val names = listOf(theme.name) + theme.vibes.flatMap { listOf(it.title, it.name) }
            names.mapNotNull { it?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }
                .forEach { titles.putIfAbsent(it, holiday) }
        }
        return titles
    }

    /**
     * Nixie's order of a holiday's titles (desktop's `Best.Ranked`): the ones not started first, then the ones started,
     * then the ones finished, each best rated first (TMDb's rating; none last); otherwise Silo's order.
     */
    internal fun nixieOrder(cards: List<SiloCard>): List<SiloCard> = cards.withIndex().sortedWith(
        compareBy<IndexedValue<SiloCard>> { stage(it.value) }
            .thenByDescending { it.value.ratingTmdb ?: Double.NEGATIVE_INFINITY }
            .thenBy { it.index },
    ).map { it.value }

    // 0 not started, 1 started, 2 finished
    internal fun stage(card: SiloCard): Int {
        val data = SiloUserData.of(card)
        val started = data.positionMs > 0 ||
            (card.userState?.watchedCount ?: card.userData?.watchedCount ?: 0) > 0 ||
            (card.userData?.inProgressCount ?: 0) > 0
        return when {
            data.played -> 2
            started -> 1
            else -> 0
        }
    }

    // ---- See all (F5)

    /**
     * The watchlist past Home's row: at most [SEE_ALL_MOST] titles, newest first, and whether Silo holds more than
     * were read (See all says "200+").
     */
    suspend fun allOfWatchlist(
        silo: SiloSession,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): Pair<List<MediaItem>, Boolean> {
        val (cards, more) = watchlistCards(silo, SEE_ALL_MOST) ?: return emptyList<MediaItem>() to false
        return screen(cards.map(SiloMapper(silo.siloUrl, silo.ids)::item)) to more
    }

    /**
     * A holiday's picks past Home's row: Silo's Seasonal Picks rows on it read again in full (each row's own cards,
     * then the catalog's pages of it), at most [SEE_ALL_MOST], in Nixie's order, and whether some were left unread.
     * None outside the holiday's window.
     */
    suspend fun allOfHoliday(
        silo: SiloSession,
        holiday: NixieHoliday,
        today: LocalDate,
        screen: suspend (List<MediaItem>) -> List<MediaItem>,
    ): Pair<List<MediaItem>, Boolean> {
        if (!holiday.open(today)) return emptyList<MediaItem>() to false
        val picks = seasonalPicks(silo, listOf(holiday), SECTION_CARDS)?.get(holiday)
            ?: return emptyList<MediaItem>() to false
        var unread = false
        if (picks.more) picks.sections.forEach { if (moreOfSection(silo, it, picks)) unread = true }
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        val ordered = nixieOrder(picks.cards)
        return screen(ordered.take(SEE_ALL_MOST).map(mapper::item)) to (unread || ordered.size > SEE_ALL_MOST)
    }

    // a Seasonal Picks row's cards past its first read: the catalog pages it on from where that read ended; whether
    // some of it was left unread (a page that failed, or more past what See all reads)
    private suspend fun moreOfSection(
        silo: SiloSession,
        id: String,
        picks: Picks,
    ): Boolean {
        val query = "/api/v2/catalog?source=section&scope=home&section_id=${segment(id)}&limit=$SECTION_CARDS" +
            "&skip_total=true&${SiloHome.PICTURES}"
        var cursor: String? = null
        // where the row's first read ended: its own cards (another row's on the same holiday aside)
        val start = picks.read[id] ?: 0
        var pages = 0
        var onward = false
        try {
            do {
                val path = cursor?.let { "$query&cursor=${segment(it)}" } ?: "$query&seek=$start"
                val page = silo.get(path).siloAs(SiloPage.serializer(SiloCard.serializer()))
                val added = picks.addCards(page.items)
                cursor = page.page?.takeIf { it.hasMore }?.nextCursor
                // a page that added nothing new ends it (a row that repeats itself)
                onward = cursor != null && added > 0
            } while (onward && picks.cards.size < SEE_ALL_MOST && ++pages < SEE_ALL_PAGES)
        } catch (e: SiloError) {
            Log.w(TAG, "More of a Seasonal Picks row failed (${e.failure} ${e.status})")
            return true
        }
        return onward
    }

    /** Pages of a Seasonal Picks row See all reads past its first read. */
    private const val SEE_ALL_PAGES = 4

    // ---- shared

    /** A card TV shows (films, shows, seasons, episodes; not books, music or podcasts). */
    private fun shown(card: SiloCard) = SiloMapper.kindOf(card.type) in SHOWN

    private val SHOWN = setOf(ItemKind.Movie, ItemKind.Series, ItemKind.Season, ItemKind.Episode)

    // a route this Silo hasn't, or one the profile may not use: none
    private fun none(e: SiloError) = e.status == NOT_FOUND || e.status == FORBIDDEN

    private suspend fun <T> orNone(read: suspend () -> T): T? = try {
        read()
    } catch (e: SiloError) {
        if (none(e)) null else throw e
    }
}
