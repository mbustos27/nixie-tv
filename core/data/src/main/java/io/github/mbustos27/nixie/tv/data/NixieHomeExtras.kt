// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// MagicNumber: the holidays' dates are the dates.
@file:Suppress("MagicNumber")

package io.github.mbustos27.nixie.tv.data

import io.github.glacier_jellyfin.androidtv.core.data.media.HomeContent
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/*
 * TV 1.2 (rows): Home past its two rows on a Silo profile (desktop 1.12's B6 and B7, desktop 1.13's F5): the watchlist
 * row, Silo's seasonal picks in Nixie's holiday rows, and See all on every row that holds more than Home shows. A
 * Jellyfin profile has none of them: its Home is as in 1.1.
 */

/**
 * TV 1.2 (B7): Nixie's holiday rows, with Nixie's own windows on the TV's own date (desktop's SeasonalBuilder, the
 * owner's dates): Halloween in October, Thanksgiving from 1 November to Thanksgiving Day, Christmas from 20 November to
 * the end of December. [key] is Silo's theme key (`SeasonalTheme.key`). The entries are in Nixie's order: in
 * Thanksgiving's last week beside Christmas, Thanksgiving comes first (it ends first).
 */
enum class NixieHoliday(val key: String) {
    Thanksgiving("thanksgiving"),
    Christmas("christmas"),
    Halloween("halloween"),
    ;

    /** Whether Nixie's window for this holiday is open on [day] (the TV's own date). */
    fun open(day: LocalDate): Boolean = when (this) {
        Halloween -> day.monthValue == 10
        Thanksgiving -> !day.isBefore(LocalDate.of(day.year, 11, 1)) && !day.isAfter(thanksgivingDay(day.year))
        Christmas -> !day.isBefore(christmasOpens(day.year)) // to 31 December
    }

    companion object {
        /** The holidays whose window is open on [day], in Nixie's order; none the rest of the year. */
        fun inSeason(day: LocalDate): List<NixieHoliday> = entries.filter { it.open(day) }

        /** The holiday of Silo's theme [key]; null for one Nixie has no row for (New Year, Valentine's...). */
        fun ofKey(key: String?): NixieHoliday? = entries.firstOrNull { it.key == key }

        /** The day the Christmas row opens (desktop 1.8.1, the owner: "Fixed 20 November"). */
        fun christmasOpens(year: Int): LocalDate = LocalDate.of(year, 11, 20)

        /** US Thanksgiving Day, the fourth Thursday of November: the Thanksgiving row's last day. */
        fun thanksgivingDay(year: Int): LocalDate =
            LocalDate.of(year, 11, 1).with(TemporalAdjusters.dayOfWeekInMonth(4, DayOfWeek.THURSDAY))
    }
}

/**
 * TV 1.2 (B7): one holiday's row: Silo's picks for it in Nixie's order, Silo's rows they came from (See all reads them
 * on), and whether they hold more than the row shows.
 */
data class NixieSeasonalRow(
    val holiday: NixieHoliday,
    val items: List<MediaItem>,
    /** Silo's Seasonal Picks rows on this holiday, by id, in the page's order. */
    val sections: List<String> = emptyList(),
    val more: Boolean = false,
)

/**
 * TV 1.5 (For you): one of Silo's taste rows on Home: Silo's own words for why ([label], "Because you watched ..."),
 * and its titles in Silo's order.
 */
data class NixieForYouRow(
    /** Silo's key for the row: only its place among Silo's rows, so [label] is what says which row it is. */
    val key: String,
    val label: String,
    val items: List<MediaItem>,
    /** Whether Silo's row holds more than Home shows (See all). */
    val more: Boolean = false,
)

/** TV 1.2 (B6): the watchlist row: the newest titles on the profile's watchlist, newest first. */
data class NixieWatchlistRow(val items: List<MediaItem>, val more: Boolean)

/**
 * TV 1.2 (rows): what Home shows past Continue watching and Up next on a Silo profile, and which of Home's rows hold
 * more than it shows ([more], by [NixieRowIds]): those rows end with See all. TV 1.2.1: [nextInContinue], the profile's
 * next episodes are in Continue watching (Silo's "combined" Next Up mode), so an empty Up next says so.
 */
data class NixieHomeExtras(
    val watchlist: List<MediaItem> = emptyList(),
    val seasonal: List<NixieSeasonalRow> = emptyList(),
    /** TV 1.5 (For you): Silo's taste rows. */
    val forYou: List<NixieForYouRow> = emptyList(),
    val more: Set<String> = emptySet(),
    val nextInContinue: Boolean = false,
) {
    /** The For you rows Home shows (none without a title), each with its id ([NixieRowIds.forYou]). */
    fun forYouRows(): List<Pair<String, NixieForYouRow>> = NixieRowIds.forYou(forYou.map { it.label }).zip(forYou)
        .filter { it.second.items.isNotEmpty() }.take(NixieRowIds.FOR_YOU_MOST)
}

/** TV 1.5.1: Home's For you [rows] ranked anew; once Home shows them, [shown] keeps their titles' places from then on. */
class NixieForYouAgain(val rows: List<NixieForYouRow>, val shown: () -> Unit)

/**
 * TV 1.2 (rows): one read of the extras ([HomeParts.nixieExtras]); a part that failed is null, so Home keeps what it
 * showed of it.
 */
data class NixieExtrasAnswer(
    val watchlist: NixieWatchlistRow?,
    val seasonal: List<NixieSeasonalRow>?,
    /** TV 1.5 (For you): Silo's taste rows; null when they weren't read, so Home keeps what it showed. */
    val forYou: List<NixieForYouRow>? = null,
)

/** TV 1.2 (F5): Home's rows by id: what See all opens, and what [NixieHomeExtras.more] names. */
object NixieRowIds {
    const val CONTINUE = "continue"
    const val UP_NEXT = "up-next"
    const val WATCHLIST = "watchlist"

    /** TV 1.5 (For you): Silo's taste rows Home shows at most. */
    const val FOR_YOU_MOST = 3

    /**
     * The ids of For you rows with these [labels]: Silo's words, which stay with a row when its place changes (Silo's
     * own key is that place); a second row of the same words is told apart by its number.
     */
    fun forYou(labels: List<String>): List<String> = labels.mapIndexed { at, label ->
        val twins = labels.take(at).count { it == label }
        FOR_YOU + label + if (twins == 0) "" else "#$twins"
    }

    /** The id of the For you row with this [label]. */
    fun forYou(label: String): String = forYou(listOf(label)).single()

    /** Whether [id] is a For you row's. */
    fun isForYou(id: String): Boolean = id.startsWith(FOR_YOU)

    /** The rows [now], with the ones of [before] that are gone each still after the row it came after. */
    fun withGone(before: List<String>, now: List<String>): List<String> {
        val all = now.toMutableList()
        before.forEachIndexed { at, row ->
            if (row !in all) all.add(if (at == 0) 0 else all.indexOf(before[at - 1]) + 1, row)
        }
        return all
    }

    private const val FOR_YOU = "for-you-"
    private const val SEASONAL = "seasonal-"

    fun seasonal(holiday: NixieHoliday): String = SEASONAL + holiday.key

    /** The holiday of a seasonal row's id; null for any other row. */
    fun holidayOf(id: String): NixieHoliday? = id.takeIf { it.startsWith(SEASONAL) }?.let {
        NixieHoliday.ofKey(it.removePrefix(SEASONAL))
    }
}

/** [this] with row [id] holding more than Home shows, or not. */
fun HomeContent.nixieMore(id: String, more: Boolean): HomeContent {
    val now = if (more) nixieExtras.more + id else nixieExtras.more - id
    return if (now == nixieExtras.more) this else copy(nixieExtras = nixieExtras.copy(more = now))
}

/**
 * [this] with [answer]'s parts that came (a failed part keeps what was shown); the watchlist's, the seasonal rows'
 * and the For you rows' See all follow them, Continue watching's and Up next's stay.
 */
fun HomeContent.withExtras(answer: NixieExtrasAnswer): HomeContent {
    var extras = nixieExtras
    answer.watchlist?.let { row ->
        extras = extras.copy(
            watchlist = row.items,
            more = if (row.more) extras.more + NixieRowIds.WATCHLIST else extras.more - NixieRowIds.WATCHLIST,
        )
    }
    answer.seasonal?.let { rows ->
        val others = extras.more.filterTo(HashSet()) { NixieRowIds.holidayOf(it) == null }
        extras = extras.copy(
            seasonal = rows,
            more = others + rows.filter { it.more }.map { NixieRowIds.seasonal(it.holiday) },
        )
    }
    answer.forYou?.let { rows ->
        val others = extras.more.filterNotTo(HashSet(), NixieRowIds::isForYou)
        val more = NixieRowIds.forYou(rows.map { it.label }).zip(rows).filter { it.second.more }.map { it.first }
        extras = extras.copy(forYou = rows, more = others + more)
    }
    return copy(nixieExtras = extras)
}
