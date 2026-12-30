// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import io.github.mbustos27.nixie.tv.data.play.NixieFilePicture
import java.util.Locale

/**
 * TV 1.5.3: a picture subtitle (PGS, VobSub, DVB) of a title whose original file plays, found among the picture
 * tracks the player lists for that file and selected there. The player draws these from the file's own packets, at
 * the quality they were made in.
 *
 * The review (M1): what the server says about a subtitle being a stream of the file is not relied on. The match is
 * made from what the player found ([match]); when it lists no fitting track, the caller asks for a burn-in.
 */
internal object FilePictureSubtitles {
    /** TV 1.5.4: how long after the player is ready a track list with the subtitle may still come. */
    const val LIST_WAIT_MS = 1_000L

    private val PICTURES = setOf(MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS)

    /** One text track as the player lists it: its format's id, language and sample MIME type. */
    data class Listed(
        val id: String?,
        val language: String?,
        val mime: String?,
    )

    /** The player's text track at [track] (its place in the list given), and the [rule] that found it, for the log. */
    data class Match(val track: Int, val rule: String)

    /**
     * The player's track for the subtitle [index] of [pictures] (every picture subtitle looked for in this file),
     * among its text tracks [listed], by the first rule that fits:
     * 1. **stream_index:** the plan's stream indexes line up with the player's track numbers: every one of them
     *    names a picture track, each a different one, and no language disagrees (counted from 0 or from 1).
     * 2. **order:** a language is missing on either side, the player has as many picture tracks as the server lists
     *    (first among the ones the server calls streams of the file, then among all), and none of the pairs made by
     *    their order names two languages: the same place among them. Before the language rules, which can't count a
     *    track whose language is missing (TV 1.5.4).
     * 3. **language and order:** the player has as many picture tracks of the subtitle's language as the server lists
     *    (the same two ways): the same place among them.
     * 4. **one of its language:** the player has one picture track of that language; not for a subtitle without one.
     * Null: the player lists no track that fits. A guess that may show another language is no match (TV 1.5.4).
     */
    @Suppress("ReturnCount")
    fun match(
        pictures: List<NixieFilePicture>,
        index: Int,
        listed: List<Listed>,
    ): Match? {
        val wanted = pictures.firstOrNull { it.index == index } ?: return null
        val tracks = listed.withIndex().filter { it.value.mime in PICTURES }
        if (tracks.isEmpty()) return null
        byStreamIndex(pictures, wanted, tracks)?.let { return Match(it, "stream_index") }

        val language = language(wanted.language)
        val ofLanguage = tracks.filter { language(it.value.language) == language }
        // the server's own "streams of the file" first, then every picture subtitle it lists
        val hinted = pictures.filter { it.hinted }
        val sets = listOf(hinted, pictures).filter { wanted in it }.map { set -> set.sortedBy { it.index } }
        for (set in sets) {
            if (byOrder(set, tracks)) return Match(tracks[set.indexOf(wanted)].index, "order")
        }
        for (set in sets) {
            val same = set.filter { language(it.language) == language }
            if (same.size == ofLanguage.size) return Match(ofLanguage[same.indexOf(wanted)].index, "language and order")
        }
        if (language.isEmpty()) return null
        return ofLanguage.singleOrNull()?.let { Match(it.index, "one of its language") }
    }

    // as many on both sides, a language missing somewhere, and no pair of the same place naming two languages
    private fun byOrder(set: List<NixieFilePicture>, tracks: List<IndexedValue<Listed>>): Boolean {
        if (set.size != tracks.size) return false
        val pairs = set.zip(tracks) { picture, track -> language(picture.language) to language(track.value.language) }
        return pairs.any { it.first.isEmpty() || it.second.isEmpty() || !comparable(it) } &&
            pairs.none { comparable(it) && it.first != it.second }
    }

    // both are languages known by two letters; a code only one side writes that way says nothing about the other
    private fun comparable(pair: Pair<String, String>) = pair.first.length == 2 && pair.second.length == 2

    // the wanted subtitle's track when every stream index of the plan lines up with the player's track numbers
    private fun byStreamIndex(
        pictures: List<NixieFilePicture>,
        wanted: NixieFilePicture,
        tracks: List<IndexedValue<Listed>>,
    ): Int? {
        if (wanted.streamIndex == null) return null
        val numbered = pictures.filter { it.streamIndex != null }
        for (base in listOf(1, 0)) {
            val found = numbered.map { picture ->
                val track = tracks.firstOrNull { number(it.value.id) == picture.streamIndex!! + base }
                val named = language(track?.value?.language)
                val agrees = track != null && (named.isEmpty() || named == language(picture.language))
                picture to track.takeIf { agrees }
            }
            val all = found.all { it.second != null } && found.map { it.second!!.index }.distinct().size == found.size
            if (all) return found.first { it.first == wanted }.second!!.index
        }
        return null
    }

    // a track's number in its file: Media3 may put a source's prefix in front ("1:4")
    private fun number(id: String?): Int? = id?.substringAfterLast(':')?.trim()?.toIntOrNull()

    private val TWO_LETTERS: Map<String, String> by lazy {
        Locale.getISOLanguages().associateBy({ runCatching { Locale(it).isO3Language }.getOrDefault(it) }, { it })
    }

    // ISO 639-2's second codes for a language ("ger" beside "deu"), as files carry them
    private val OTHER_CODES = mapOf(
        "ger" to "deu", "fre" to "fra", "dut" to "nld", "chi" to "zho", "cze" to "ces", "gre" to "ell",
        "rum" to "ron", "slo" to "slk", "per" to "fas", "ice" to "isl", "mac" to "mkd", "alb" to "sqi",
        "arm" to "hye", "baq" to "eus", "bur" to "mya", "geo" to "kat", "may" to "msa", "mao" to "mri",
        "tib" to "bod", "wel" to "cym",
    )

    // two-letter codes that were renamed: which one Java gives depends on its version
    private val OLD_TWO_LETTERS = mapOf("iw" to "he", "in" to "id", "ji" to "yi")

    /** A language as either side names it ("eng", "en", "en-US", "ger"), made comparable; empty for none. */
    fun language(tag: String?): String {
        val code = tag.orEmpty().trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        if (code.isEmpty() || code == "und") return ""
        val three = OTHER_CODES[code] ?: code
        val two = TWO_LETTERS[three] ?: three
        return OLD_TWO_LETTERS[two] ?: two
    }

    private fun listed(player: Player): List<Pair<androidx.media3.common.Tracks.Group, Listed>> =
        player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.map { group ->
            val format = group.getTrackFormat(0)
            group to Listed(format.id, format.language, madeAs(format.sampleMimeType, format.codecs))
        }

    /**
     * The format a subtitle track was made in. A player that parses subtitles while it reads the file lists every
     * such track as its own cue format and keeps the file's format in the codecs field: seen on the TV, where a file
     * with three PGS tracks was listed as "0 of them pictures".
     */
    @OptIn(UnstableApi::class) // the cue format's name
    fun madeAs(sampleMime: String?, codecs: String?): String? =
        if (sampleMime == MimeTypes.APPLICATION_MEDIA3_CUES) codecs ?: sampleMime else sampleMime

    /** Selects the subtitle [index] of [pictures] in [player] when it lists a fitting track ([match]); null when not. */
    fun select(
        player: Player,
        pictures: List<NixieFilePicture>,
        index: Int,
    ): Match? {
        val groups = listed(player)
        val match = match(pictures, index, groups.map { it.second }) ?: return null
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(groups[match.track].first.mediaTrackGroup, 0))
            .build()
        return match
    }

    /** For the log: how many text tracks the player lists, and how many of them are pictures. */
    fun counts(player: Player): String {
        val mimes = listed(player).map { it.second.mime }
        val kinds = mimes.groupingBy { it ?: "none" }.eachCount().entries.joinToString { "${it.value}x ${it.key}" }
        return "${mimes.size} text tracks, ${mimes.count { it in PICTURES }} of them pictures ($kinds)"
    }
}
