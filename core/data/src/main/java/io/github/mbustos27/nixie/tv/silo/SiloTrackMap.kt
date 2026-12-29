// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.Track
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackChoices
import io.github.glacier_jellyfin.androidtv.core.data.media.fullInsteadOfForced
import io.github.glacier_jellyfin.androidtv.core.data.media.mainInsteadOfExtra
import io.github.glacier_jellyfin.androidtv.core.data.media.toTrack
import io.github.mbustos27.nixie.tv.subtitles.PictureSubtitles
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType

/**
 * TV 1.1 (D): one file's tracks as Glacier numbers them (a `MediaStream.Index`, what [Track.index] and the player's
 * track picker carry) and as Silo does (its ordinals). Desktop 1.11's `SiloTrackMap`, rule for rule, so a track picked
 * on a title's page is the one asked for:
 * - **Glacier's numbering** is the one Silo's Jellyfin layer gives the same file (checked on the QA server by desktop):
 *   the video tracks first (0...), then the audio tracks in order, then each subtitle at its own `index` (embedded ones
 *   at their stream index, sidecars after them).
 * - **Silo's ordinals:** audio by its place among the audio tracks; subtitles by one combined ordinal: the sidecar files
 *   first, then the embedded tracks in stream order, then downloaded ones (v3 §8).
 * - Silo's track id is `file:{file_id}:{kind}:{ordinal}`.
 * Stream C can give a title's page its tracks from [choices] (the version's `audio_tracks` and `subtitle_tracks`).
 */
class SiloTrackMap(val version: SiloWatchVersion) {
    val fileId: String get() = version.fileId

    /** At least one: a file always has a picture here. */
    val videoCount: Int = version.videoTracks.size.coerceAtLeast(1)

    private val audio: List<Int> = version.audioTracks.indices.map { videoCount + it }

    /** Each subtitle's Glacier index and whether it is a sidecar, in the version's order. */
    private val subtitles: List<Pair<Int, Boolean>> = buildList {
        var next = videoCount + audio.size
        for (track in version.subtitleTracks) {
            val index = track.index ?: next
            add(index to track.external)
            next = maxOf(next, index) + 1
        }
    }

    /** Silo's combined order: the sidecars first (in index order), then the embedded tracks (in stream order). */
    private val combined: List<Int> = subtitles.filter { it.second }.map { it.first }.sorted() +
        subtitles.filter { !it.second }.map { it.first }.sorted()

    /** The audio ordinal of a Glacier index; null when no audio track has it. */
    fun audioOrdinal(index: Int): Int? = audio.indexOf(index).takeIf { it >= 0 }

    /** The Glacier index of an audio ordinal; null when the file has no such track. */
    fun audioIndex(ordinal: Int): Int? = audio.getOrNull(ordinal)

    /** The combined subtitle ordinal of a Glacier index; null when no subtitle has it. */
    fun subtitleOrdinal(index: Int): Int? = combined.indexOf(index).takeIf { it >= 0 }

    /**
     * The Glacier index of a combined ordinal: the file's own subtitles, then ones the version doesn't list (downloaded
     * after the scan), numbered after its last index.
     */
    fun subtitleIndex(ordinal: Int): Int {
        combined.getOrNull(ordinal)?.let { return it }
        val last = maxOf(videoCount + audio.size - 1, subtitles.maxOfOrNull { it.first } ?: -1)
        return last + 1 + (ordinal - combined.size)
    }

    /**
     * TV 1.5.3: the Glacier indexes of the subtitle streams inside the file itself, in stream order: how a player that
     * plays the original file lists them.
     */
    fun fileSubtitles(): List<Int> = subtitles.filter { !it.second }.map { it.first }.sorted()

    /** Silo's id of a track. */
    fun trackId(kind: String, ordinal: Int): String = "file:$fileId:$kind:$ordinal"

    /** The audio track of a Glacier index as Silo names it; null when there is none. */
    fun audioIdentity(index: Int?): SiloTrackIdentity? =
        index?.let(::audioOrdinal)?.let { SiloTrackIdentity(trackId(AUDIO, it), it.toLong()) }

    /** The subtitle of a Glacier index as Silo names it; null for none (or -1, "off"). */
    fun subtitleIdentity(index: Int?): SiloTrackIdentity? =
        index?.takeIf { it >= 0 }?.let(::subtitleOrdinal)?.let { SiloTrackIdentity(trackId(SUBTITLE, it), it.toLong()) }

    /** The file's audio tracks as the track picker shows them (Glacier's name rules: commentary, description...). */
    fun audioTracks(): List<Track> = version.audioTracks.mapIndexed { i, a ->
        stream(
            MediaStreamType.AUDIO,
            audio[i],
            a.language,
            a.codec,
            a.embeddedTitle ?: a.title,
            a.title ?: a.embeddedTitle ?: a.language,
            default = a.default,
        ).copy(channels = a.channels, profile = a.profile).toTrack()
    }

    /** The file's subtitles as the track picker shows them, by Glacier index. */
    fun subtitleTracks(): List<Track> = version.subtitleTracks.mapIndexed { i, s ->
        stream(
            MediaStreamType.SUBTITLE,
            subtitles[i].first,
            s.language,
            s.codec,
            s.embeddedTitle ?: s.title,
            s.title ?: s.embeddedTitle ?: s.language,
            default = s.default,
            forced = s.forced,
            hearingImpaired = s.hearingImpaired,
            external = s.external,
        ).toTrack()
    }

    /**
     * The title page's track choices of this file: Silo's own pick isn't known before a play, so the file's default
     * audio (else the first) and its default subtitle (none when none is marked), with Glacier's rules for extras and
     * forced tracks.
     */
    fun choices(onlyForced: Boolean = false): TrackChoices? {
        val audio = audioTracks()
        val subtitles = subtitleTracks()
        if (audio.isEmpty() && subtitles.isEmpty()) return null
        val first = audio.firstOrNull { it.default }?.index ?: audio.firstOrNull()?.index
        val defaultAudio = mainInsteadOfExtra(first, audio)
        val marked = subtitles.firstOrNull { it.default }?.index
        return TrackChoices(
            audio = audio,
            subtitles = subtitles,
            defaultAudio = defaultAudio,
            defaultSubtitle = fullInsteadOfForced(
                marked,
                subtitles,
                audio.firstOrNull { it.index == defaultAudio },
                onlyForced,
            ),
            serverSubtitle = marked,
            onlyForced = onlyForced,
        )
    }

    companion object {
        const val AUDIO = "audio"
        const val SUBTITLE = "subtitle"

        /** A picture-based subtitle codec (no text to restyle). TV 1.5.2: the one rule, [PictureSubtitles]. */
        fun isBitmap(codec: String?): Boolean = PictureSubtitles.isPictureCodec(codec)

        // a Jellyfin stream, so Glacier's own Track rules (names, forced, captions, regions) apply as they do on Jellyfin
        @Suppress("LongParameterList")
        internal fun stream(
            type: MediaStreamType,
            index: Int,
            language: String?,
            codec: String?,
            title: String?,
            displayTitle: String?,
            default: Boolean = false,
            forced: Boolean = false,
            hearingImpaired: Boolean = false,
            external: Boolean = false,
        ) = MediaStream(
            type = type,
            index = index,
            language = language,
            codec = codec,
            title = title,
            displayTitle = displayTitle,
            isInterlaced = false,
            isDefault = default,
            isForced = forced,
            isHearingImpaired = hearingImpaired,
            isExternal = external,
            isOriginal = false,
            isTextSubtitleStream = !isBitmap(codec),
            supportsExternalStream = external,
        )
    }
}
