// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import io.github.glacier_jellyfin.androidtv.R
import io.github.mbustos27.nixie.tv.silo.SiloPlayRefused
import io.github.mbustos27.nixie.tv.silo.SiloRefusal

/**
 * TV 1.1 (D): what the player's failure card says when Silo won't play a title ([SiloPlayRefused]), and Silo's own
 * reasons in the info panel. Plain words, what the viewer can do on this TV; never "your server", never Jellyfin, no
 * advice for the server's administrator. Silo's own message is never shown (it goes to no log either).
 */
object SiloPlayNotes {
    /** The card's string and its arguments. */
    @Suppress("CyclomaticComplexMethod") // one branch per refusal
    fun note(refused: SiloPlayRefused): Pair<Int, List<Any>> = when (refused.kind) {
        SiloRefusal.Busy -> busy(refused.retryAfterMs)
        SiloRefusal.StreamLimit -> R.string.nixie_silo_play_stream_limit to emptyList()
        SiloRefusal.TranscodeLimit -> R.string.nixie_silo_play_transcode_limit to emptyList()
        SiloRefusal.NotReady -> R.string.nixie_silo_play_not_ready to emptyList()
        SiloRefusal.NotReadYet -> R.string.nixie_silo_play_not_read_yet to emptyList()
        SiloRefusal.Unreadable -> R.string.nixie_silo_play_unreadable to emptyList()
        SiloRefusal.SessionEnded -> R.string.nixie_silo_play_session_ended to emptyList()
        SiloRefusal.AdminEnded -> R.string.nixie_silo_play_admin_ended to emptyList()
        SiloRefusal.Subtitles -> R.string.nixie_silo_play_subtitles to emptyList()
        SiloRefusal.Audio -> R.string.nixie_silo_play_audio to emptyList()
        SiloRefusal.BitrateLimit -> R.string.nixie_silo_play_bitrate_limit to emptyList()
        SiloRefusal.TitleNotAllowed -> R.string.nixie_silo_play_title_not_allowed to emptyList()
        SiloRefusal.NotAllowed -> R.string.nixie_silo_play_not_allowed to emptyList()
        SiloRefusal.Unavailable -> R.string.nixie_silo_play_unavailable to emptyList()
        SiloRefusal.HeaderAuthenticated -> R.string.nixie_silo_play_header_authenticated to emptyList()
        SiloRefusal.NoFile -> R.string.nixie_silo_play_no_file to emptyList()
        SiloRefusal.Other -> R.string.nixie_silo_play_other to emptyList()
    }

    // as NixieServerBusy says it: seconds, or minutes from a minute and a half on
    private fun busy(ms: Long?): Pair<Int, List<Any>> {
        val seconds = ms?.let { ((it + MS_PER_SECOND - 1) / MS_PER_SECOND).toInt() }
        return when {
            seconds == null || seconds <= 0 -> R.string.nixie_server_busy to emptyList()
            seconds >= MINUTES_FROM -> R.string.nixie_server_busy_minutes to listOf((seconds + SIXTY / 2) / SIXTY)
            else -> R.string.nixie_server_busy_seconds to listOf(seconds)
        }
    }

    /**
     * Silo's reasons in the info panel ("codec_transcode", "video_to_h264": its `decision_reason` and transformations)
     * as words: "Codec transcode", "Video to h264". Jellyfin's own (CamelCase) stay as they are.
     */
    fun reasonWords(reason: String): String {
        if ('_' !in reason || reason.any { it.isUpperCase() }) return reason
        return reason.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
    }

    private const val MS_PER_SECOND = 1_000L
    private const val SIXTY = 60
    private const val MINUTES_FROM = 90
}
