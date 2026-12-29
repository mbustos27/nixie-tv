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
     *
     * TV 1.5.3: [inFile]: the original file is what plays, so this subtitle may be one of its own streams. Silo lists
     * such a stream as a sidecar too (the live Silo: plan mode "render"), which for pictures is a file the TV can't
     * read; the stream itself is in the file the player has, so the player looks for a picture one there
     * ([NixieFilePicture]). Text keeps Silo's file.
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
        inFile: Boolean = false,
    ): SubtitleDelivery = when {
        shown && mode == "burn_in" -> SubtitleDelivery.BurnIn
        delivery == "embedded" && !hls -> SubtitleDelivery.Embedded
        delivery == "burn_in_only" || unplayable -> SubtitleDelivery.BurnIn
        inFile && PictureSubtitles.isPicture(codec, address) -> SubtitleDelivery.Embedded
        address != null && PictureSubtitles.isPicture(codec, address) -> SubtitleDelivery.BurnIn
        address != null -> SubtitleDelivery.External
        else -> SubtitleDelivery.BurnIn
    }

    /**
     * False for a picture subtitle a Silo plan shows as a separate file (the entry's [delivery] sidecar or
     * hls_rendition, and the plan's [mode] not burn_in): nothing would show. Everything else is left as 1.5.0 had it,
     * whatever the words, known or not: the live Silo's mode for a shown subtitle is "render". TV 1.5.3: one that is a
     * stream of the original file that plays ([inFile]) shows from there.
     */
    fun siloShows(
        mode: String,
        delivery: String,
        codec: String?,
        address: String?,
        inFile: Boolean = false,
    ): Boolean = mode == "burn_in" || inFile || delivery !in SILO_FILES || !PictureSubtitles.isPicture(codec, address)

    /**
     * Silo's [delivery] of an entry, and the plan's [mode] for the one it shows, for the log: the protocol's own words
     * only. Anything else a server sends is "other", never printed. TV 1.5.3: with the entry's [source] (where Silo has
     * it from), when it names one.
     */
    fun siloWords(
        delivery: String,
        mode: String?,
        source: String? = null,
    ): String {
        fun known(word: String) = if (word in SILO_WORDS) word else "other"
        val what = if (delivery.isEmpty()) "none" else known(delivery)
        val from = when {
            source.isNullOrEmpty() -> ""
            source in SILO_SOURCES -> " from $source"
            else -> " from other"
        }
        return what + from + (mode?.let { " (plan: ${known(it)})" } ?: "")
    }

    /** TV 1.5.3: a plan's subtitle [mode] for the log: the protocol's word, else "other" ("none" for none). */
    fun siloMode(mode: String?): String = when {
        mode.isNullOrEmpty() -> "none"
        mode in SILO_WORDS -> mode
        else -> "other"
    }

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
     * TV 1.5.3: [fromFile]: the one that shows is a picture stream read from the played file, not Silo's sidecar.
     */
    fun describe(
        rows: List<Row>,
        notShown: Boolean,
        fromFile: Boolean = false,
    ): String {
        fun Row.words() = "${if (picture) "picture" else "text"} ${server.lowercase()} -> ${nixie ?: "dropped"}"
        val kinds = rows.groupingBy { it.words() }.eachCount().entries.sortedBy { it.key }
            .joinToString { "${it.value}x ${it.key}" }
        val shown = rows.firstOrNull { it.shown }?.words() ?: "none"
        return "${rows.size} subtitle tracks" + (if (rows.isEmpty()) "" else " ($kinds)") + "; showing: $shown" +
            when {
                notShown -> ", which this TV can't show"
                fromFile -> ", looked for inside the played file"
                else -> ""
            }
    }

    // Silo's deliveries that are a separate file
    private val SILO_FILES = setOf("sidecar", "hls_rendition")

    // the protocol's words for a subtitle's delivery and a plan's subtitle mode
    private val SILO_WORDS = SILO_FILES + setOf("off", "embedded", "burn_in", "burn_in_only", "render")

    // where Silo has a subtitle from
    private val SILO_SOURCES = setOf("embedded", "external", "stored", "downloaded")

    /** The reason Silo gives when it can't burn a subtitle in: the title then plays without it (see PlaybackRepository). */
    const val SILO_CANNOT_BURN = "subtitle_burn_in_source_unsupported"
}
