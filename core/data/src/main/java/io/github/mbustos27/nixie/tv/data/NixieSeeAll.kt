// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data

import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.mbustos27.nixie.tv.silo.SiloForYou
import io.github.mbustos27.nixie.tv.silo.SiloHome
import io.github.mbustos27.nixie.tv.silo.SiloRowTitles
import io.github.mbustos27.nixie.tv.silo.SiloRows
import io.github.mbustos27.nixie.tv.silo.UpNextRules
import java.io.IOException
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** TV 1.2 (F5): See all's titles, and [cut] when the row holds more than were read (the page says "200+"). */
data class NixieSeeAllTitles(val items: List<MediaItem>, val cut: Boolean = false)

/**
 * TV 1.2 (F5): See all: every title of one of Home's rows ([NixieRowIds]), past what Home shows, at most
 * [SiloRows.SEE_ALL_MOST], in Home's own order and through Home's own rules: Continue watching and Up next as
 * ContinueWatchingRules makes them (one read of Silo's section, read on), the watchlist newest first, a holiday's picks
 * in Nixie's order, a For you row's in Home's (TV 1.5; at most [SiloForYou.CARDS_MOST]). The profile's age limit leaves
 * titles out or marks them, as on Home. On a Jellyfin profile there is none (its rows have no See all).
 */
@Singleton
class NixieSeeAll @Inject constructor(
    private val sessions: SessionManager,
    private val ageFilter: AgeFilter,
    private val settings: SettingsRepository,
) {
    /**
     * [row]'s titles; a request that fails throws (the page offers Retry). A For you row is found again by Silo's own
     * [key] and [label] for it: its place on Home may be another row's by now.
     */
    suspend fun titles(
        row: String,
        now: LocalDateTime = localNow(),
        key: String = "",
        label: String = "",
    ): NixieSeeAllTitles = withContext(Dispatchers.IO) {
        val silo = sessions.session.value?.silo ?: return@withContext NixieSeeAllTitles(emptyList())
        val home = settings.settings.value.nixieHome
        when (row) {
            NixieRowIds.CONTINUE, NixieRowIds.UP_NEXT -> {
                val titles = SiloRowTitles(
                    silo,
                    ageFilter::screen,
                    UpNextRules(home.rewatching),
                    continueMost = SiloRows.SEE_ALL_MOST,
                    nextUpMost = SiloRows.SEE_ALL_MOST,
                    label = "See all",
                    combinedPages = SiloHome.SECTION_PAGES_MOST,
                )
                val rows = ContinueWatchingRules.rowsOf(titles.resume(), titles.nextUp(), home, now, titles::facts)
                val (moreUnderWay, moreNext) = titles.nixieMore()
                // TV 1.4.2: a later page of the row's section failed. Home shows what was read; this page is asked
                // for every title, and a short list shown as the whole row would hide the rest with no way to ask
                // again. So it is a read that failed: the page offers Retry, or keeps what it showed.
                val (shortUnderWay, shortNext) = titles.cutShort()
                if (if (row == NixieRowIds.CONTINUE) shortUnderWay else shortNext) {
                    throw IOException("A page of the row could not be read")
                }
                if (row == NixieRowIds.CONTINUE) {
                    NixieSeeAllTitles(titles.items(rows.continueWatching), moreUnderWay)
                } else {
                    NixieSeeAllTitles(titles.items(rows.upNext), moreNext)
                }
            }

            NixieRowIds.WATCHLIST -> SiloRows.allOfWatchlist(silo, ageFilter::screen)
                .let { (items, more) -> NixieSeeAllTitles(items, more) }

            else -> if (NixieRowIds.isForYou(row)) {
                NixieSeeAllTitles(SiloForYou.all(silo, key, label, now.toLocalDate(), ageFilter::screen))
            } else {
                NixieRowIds.holidayOf(row)
                    ?.let { SiloRows.allOfHoliday(silo, it, now.toLocalDate(), ageFilter::screen) }
                    ?.let { (items, more) -> NixieSeeAllTitles(items, more) }
                    ?: NixieSeeAllTitles(emptyList())
            }
        }
    }
}
