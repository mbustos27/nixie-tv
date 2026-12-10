// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data

import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import java.time.LocalDateTime
import java.util.UUID
import kotlinx.serialization.Serializable
import org.jellyfin.sdk.model.api.BaseItemDto

/**
 * Nixie: the home stream's settings (Settings › Home), kept apart from Glacier's
 * [io.github.glacier_jellyfin.androidtv.core.data.settings.HomeSettings].
 */
@Serializable
data class NixieHomeSettings(
    /** Continue Watching leaves out what was not played for this many days; 0 keeps everything. */
    val hideStaleDays: Int = 0,
    /** Up next also lists shows being watched again from the start. */
    val rewatching: Boolean = true,
    /** The libraries in the server's order when Home last followed it (ServerOrder). */
    val serverOrder: List<String> = emptyList(),
    /** Libraries starred for the top bar (ids), at most [TopBarLibraries.MAX]; kept per server and profile. */
    val topBarLibraries: List<String> = emptyList(),
) {
    companion object {
        /** The choices Settings offers, in days (0: never). */
        val HideStaleChoices = listOf(0, 30, 60, 90)
    }
}

/**
 * Nixie: what Home's Continue Watching and Up next rows show, as desktop Nixie has them
 * (1.2.0, 1.4.1, 1.5.0). Continue Watching is the server's resume list, Up next its Next Up
 * list; each title shows once, in one of the two.
 */
object ContinueWatchingRules {

    /** Next Up looks this far back for shows being watched. */
    const val NEXT_UP_DAYS = 365L

    /** The oldest "last watched" date Next Up asks for, see [NEXT_UP_DAYS]. */
    fun nextUpCutoff(now: LocalDateTime): LocalDateTime = now.minusDays(NEXT_UP_DAYS)

    /**
     * TV 1.2.1 (desktop 1.12.3's `IsUnderWay`): a Continue watching card under way (it has a resume point), not one of
     * the next episodes Silo's Continue Watching row holds too (its Next Up mode "combined"): those have nothing to
     * resume or remove, and are hidden as Up next's.
     */
    fun isUnderWay(item: MediaItem): Boolean = item.resumePositionMs > 0 || item.progress != null

    /** Not played for more than [days] days (0: nothing is). An item never played is not stale. */
    fun isStale(
        item: BaseItemDto,
        now: LocalDateTime,
        days: Int,
    ): Boolean = isStale(item.rowFacts(), now, days)

    /** TV 1.1 (S0): [isStale] of a title's [RowFacts] (Jellyfin's or Silo's). */
    fun isStale(
        item: RowFacts,
        now: LocalDateTime,
        days: Int,
    ): Boolean {
        if (days <= 0) return false
        val last = item.lastPlayed ?: return false
        return last.isBefore(now.minusDays(days.toLong()))
    }

    /**
     * Marked watched and with no resume point: the server answered before a "mark watched" took,
     * say. With [rewatching], an item watched before and being watched again (Jellyfin 12 keeps
     * the watched mark while it plays again) has a resume point and stays; without it any item
     * marked watched goes.
     */
    fun isWatchedNotInProgress(item: BaseItemDto, rewatching: Boolean): Boolean =
        isWatchedNotInProgress(item.rowFacts(), rewatching)

    /** TV 1.1 (S0): [isWatchedNotInProgress] of a title's [RowFacts] (Jellyfin's or Silo's). */
    fun isWatchedNotInProgress(item: RowFacts, rewatching: Boolean): Boolean =
        item.played && (!rewatching || item.positionTicks <= 0)

    /**
     * The two rows from the server's answers: Continue Watching is [resume] less stale and
     * watched items, one entry per show (the most recent, as the server orders them); Up next is
     * [nextUp] less anything in Continue Watching and less a second episode of one show.
     */
    fun rows(
        resume: List<BaseItemDto>,
        nextUp: List<BaseItemDto>,
        settings: NixieHomeSettings,
        now: LocalDateTime,
    ): HomeRows = rowsOf(
        resume,
        nextUp,
        settings,
        now,
    ) { it.rowFacts() }.let { HomeRows(it.continueWatching, it.upNext) }

    /** TV 1.1 (S0): [rows] of any title type, through the [RowFacts] [facts] reads of it (Silo's: SiloUserData). */
    fun <T> rowsOf(
        resume: List<T>,
        nextUp: List<T>,
        settings: NixieHomeSettings,
        now: LocalDateTime,
        facts: (T) -> RowFacts,
    ): RowsOf<T> {
        val started = resume
            .filterNot {
                val f = facts(it)
                isStale(f, now, settings.hideStaleDays) || isWatchedNotInProgress(f, settings.rewatching)
            }
            .distinctBy { facts(it).let { f -> f.seriesId ?: f.id } }
        val ids = started.mapTo(HashSet()) { facts(it).id }
        val shows = started.mapNotNullTo(HashSet<UUID>()) { facts(it).seriesId }
        val upNext = nextUp
            .filter { facts(it).let { f -> f.id !in ids && (f.seriesId == null || f.seriesId !in shows) } }
            .distinctBy { facts(it).let { f -> f.seriesId ?: f.id } }
        return RowsOf(started, upNext)
    }
}

/** Continue Watching and Up next, as [ContinueWatchingRules.rows] makes them. */
data class HomeRows(val continueWatching: List<BaseItemDto>, val upNext: List<BaseItemDto>)

/** TV 1.1 (S0): the same rows of any title type ([ContinueWatchingRules.rowsOf]). */
data class RowsOf<T>(val continueWatching: List<T>, val upNext: List<T>)

/**
 * TV 1.1 (S0): what the rows read of a title, so a Silo card (SiloUserData.rowFacts) goes through the same rules as
 * Jellyfin's BaseItemDto ([rowFacts]).
 */
data class RowFacts(
    val id: UUID,
    /** The show of an episode; null for a film. */
    val seriesId: UUID?,
    /** When it was last played, in the device's time zone; null when never. */
    val lastPlayed: LocalDateTime?,
    val played: Boolean,
    /** The resume point, in Jellyfin's ticks (100 ns). */
    val positionTicks: Long,
)

/** TV 1.1 (S0): Jellyfin's title as the rows read it; no user data reads as never played. */
fun BaseItemDto.rowFacts(): RowFacts = RowFacts(
    id = id,
    seriesId = seriesId,
    lastPlayed = userData?.lastPlayedDate,
    played = userData?.played == true,
    positionTicks = userData?.playbackPositionTicks ?: 0,
)

/** Now, as the SDK reads the server's dates: in the device's time zone. */
fun localNow(): LocalDateTime = LocalDateTime.now()
