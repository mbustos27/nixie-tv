// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

import io.github.glacier_jellyfin.androidtv.core.data.playback.SubtitleDelivery
import io.github.mbustos27.nixie.tv.subtitles.PictureSubtitles
import org.jellyfin.sdk.model.api.SubtitleDeliveryMethod

/**
 * Nixie (TV 1.5.2): how a subtitle reaches the screen, read from a server's answer with one rule for both servers: a
 * picture subtitle ([PictureSubtitles]) never comes as a separate file. The TV can't read such a file, so the only way
 * left is the server burning it into the picture. 1.5.0 listed it as a file it then did not load: picking it showed
 * nothing and said nothing.
 */
internal object SubtitleDeliveries {
    /** A Jellyfin stream's delivery; null for one that can't be shown (dropped, an unknown method, a file with no address). */
    fun jellyfin(
        method: SubtitleDeliveryMethod?,
        codec: String?,
        url: String?,
    ): SubtitleDelivery? = when (method) {
        SubtitleDeliveryMethod.EMBED -> SubtitleDelivery.Embedded

        SubtitleDeliveryMethod.EXTERNAL, SubtitleDeliveryMethod.HLS -> when {
            PictureSubtitles.isPicture(codec, url) -> SubtitleDelivery.BurnIn
            url == null -> null
            else -> SubtitleDelivery.External
        }

        SubtitleDeliveryMethod.ENCODE -> SubtitleDelivery.BurnIn

        // Drop and unknown methods cannot be shown.
        else -> null
    }

    /** A picture subtitle the Jellyfin server would send as a file: shown only when asked for again as a burn-in. */
    fun pictureAsFile(
        method: SubtitleDeliveryMethod?,
        codec: String?,
        url: String?,
    ): Boolean = (method == SubtitleDeliveryMethod.EXTERNAL || method == SubtitleDeliveryMethod.HLS) &&
        PictureSubtitles.isPicture(codec, url)

    /**
     * False for a picture subtitle that would show nothing: the Jellyfin server neither burns it in nor leaves it inside
     * the stream. Text is never judged here: it behaves as it always did.
     */
    fun shows(
        method: SubtitleDeliveryMethod?,
        codec: String?,
        url: String?,
    ): Boolean = !PictureSubtitles.isPicture(codec, url) ||
        method == SubtitleDeliveryMethod.ENCODE || method == SubtitleDeliveryMethod.EMBED

    /**
     * A Silo inventory entry's delivery. [shown] with [mode]: the plan shows this one, that way. [address]: the sidecar's
     * address made absolute, null when it has none. [hls]: the plan's stream is HLS, which carries no subtitles inside.
     */
    @Suppress("LongParameterList")
    fun silo(
        shown: Boolean,
        mode: String,
        delivery: String,
        unplayable: Boolean,
        codec: String?,
        address: String?,
        hls: Boolean,
    ): SubtitleDelivery = when {
        shown && mode == "burn_in" -> SubtitleDelivery.BurnIn
        delivery == "embedded" && !hls -> SubtitleDelivery.Embedded
        delivery == "burn_in_only" || unplayable -> SubtitleDelivery.BurnIn
        address != null && PictureSubtitles.isPicture(codec, address) -> SubtitleDelivery.BurnIn
        address != null -> SubtitleDelivery.External
        else -> SubtitleDelivery.BurnIn
    }

    /** False for a picture subtitle a Silo plan shows as a file ([mode] sidecar or hls_rendition): nothing would show. */
    fun siloShows(
        mode: String,
        codec: String?,
        address: String?,
    ): Boolean = !PictureSubtitles.isPicture(codec, address) || mode == "burn_in" || mode == "embedded"

    /** One subtitle for [describe]: what it is, what the server said, what Nixie makes of it. */
    data class Row(
        val picture: Boolean,
        val server: String,
        val nixie: SubtitleDelivery?,
        val shown: Boolean,
    )

    /**
     * The log's line about a play's subtitles: per kind (text or picture), the server's delivery and Nixie's, with how
     * many tracks, and the same for the one that shows. Counts and kinds only: never an address, a title or a language.
     */
    fun describe(rows: List<Row>, notShown: Boolean): String {
        fun Row.words() = "${if (picture) "picture" else "text"} ${server.lowercase()} -> ${nixie ?: "dropped"}"
        val kinds = rows.groupingBy { it.words() }.eachCount().entries.sortedBy { it.key }
            .joinToString { "${it.value}x ${it.key}" }
        val shown = rows.firstOrNull { it.shown }?.words() ?: "none"
        return "${rows.size} subtitle tracks" + (if (rows.isEmpty()) "" else " ($kinds)") + "; showing: $shown" +
            if (notShown) ", which this TV can't show" else ""
    }

    /** The reason Silo gives when it can't burn a subtitle in: the title then plays without it (see PlaybackRepository). */
    const val SILO_CANNOT_BURN = "subtitle_burn_in_source_unsupported"
}
