// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.mbustos27.nixie.tv.data.RowFacts
import io.github.mbustos27.nixie.tv.data.UserDataChange
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.UUID

/**
 * TV 1.1 (S0): a title's user data as Silo gives it, in one shape for every place that reads it: the mapper
 * (MediaItem's progress, watched and favourite marks), Home's rows ([rowFacts], through ContinueWatchingRules.rowsOf),
 * and live updates ([toChange], LiveUserData's own thin DTO). Silo spreads it over a card's `user_state` (the marks),
 * its `position_seconds` / `duration_seconds` / `progress_updated_at`, and a season's or episode's `user_data`.
 */
data class SiloUserData(
    val played: Boolean,
    val isFavorite: Boolean,
    /** The resume point; 0 when none. */
    val positionMs: Long,
    /** The length the position is measured against; null when Silo didn't say. */
    val durationMs: Long?,
    /** Episodes not yet watched (a show or season); null for a film or episode, or when unknown. */
    val unplayedCount: Int?,
    /** When it was last played, in the device's time zone (as the Jellyfin SDK reads dates); null when never. */
    val lastPlayed: LocalDateTime?,
    val inWatchlist: Boolean = false,
) {
    /** How far in, 0..1; null when not started or the length is unknown. */
    val progress: Float?
        get() = durationMs?.takeIf { it > 0 && positionMs > 0 }?.let { (positionMs.toFloat() / it).coerceIn(0f, 1f) }

    /** The rows' facts of this title ([id], and [seriesId] for an episode). */
    fun rowFacts(id: UUID, seriesId: UUID?): RowFacts =
        RowFacts(id, seriesId, lastPlayed, played, positionTicks = positionMs * TICKS_PER_MS)

    /** LiveUserData's change of [itemId] (what a Jellyfin `UserDataChanged` message carries). */
    fun toChange(itemId: UUID): UserDataChange = UserDataChange(
        itemId = itemId,
        played = played,
        positionTicks = positionMs * TICKS_PER_MS,
        playedPercentage = progress?.let { it * PERCENT.toDouble() },
        isFavorite = isFavorite,
        unplayedItemCount = unplayedCount,
        lastPlayed = lastPlayed,
    )

    companion object {
        private const val TICKS_PER_MS = 10_000L
        private const val MS = 1_000.0
        private const val PERCENT = 100

        /** A card's or a title page's user data. */
        fun of(card: SiloCard): SiloUserData {
            val state = card.userState
            val rollup = card.userData
            val position = card.positionSeconds ?: rollup?.positionSeconds
            val duration = card.durationSeconds ?: rollup?.durationSeconds ?: card.runtime?.let { it * 60.0 }
            return SiloUserData(
                played = state?.played ?: rollup?.played ?: false,
                isFavorite = state?.isFavorite ?: false,
                positionMs = ms(position),
                durationMs = duration?.takeIf { it > 0 }?.let { (it * MS).toLong() },
                unplayedCount = state?.unplayedCount ?: rollup?.unplayedCount,
                lastPlayed = localTime(card.progressUpdatedAt),
                inWatchlist = state?.inWatchlist ?: false,
            )
        }

        /** A season's or an episode's `user_data` (no favourite mark there). */
        fun of(rollup: SiloWatchRollup?, runtimeMinutes: Int? = null): SiloUserData = SiloUserData(
            played = rollup?.played ?: false,
            isFavorite = false,
            positionMs = ms(rollup?.positionSeconds),
            durationMs = (rollup?.durationSeconds ?: runtimeMinutes?.let { it * 60.0 })?.takeIf { it > 0 }
                ?.let { (it * MS).toLong() },
            unplayedCount = rollup?.unplayedCount,
            lastPlayed = null,
        )

        private fun ms(seconds: Double?): Long = seconds?.takeIf { it > 0 }?.let { (it * MS).toLong() } ?: 0

        /** An RFC 3339 instant (Silo's UTC times) in the device's time zone; null for none or not one. */
        fun localTime(text: String?, zone: ZoneId = ZoneId.systemDefault()): LocalDateTime? {
            if (text.isNullOrBlank()) return null
            return try {
                LocalDateTime.ofInstant(OffsetDateTime.parse(text).toInstant(), zone)
            } catch (e: DateTimeParseException) {
                null
            }
        }
    }
}
