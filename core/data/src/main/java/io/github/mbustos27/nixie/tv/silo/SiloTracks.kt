// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.Track
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackChoices
import io.github.glacier_jellyfin.androidtv.core.data.media.fullInsteadOfForced
import io.github.glacier_jellyfin.androidtv.core.data.media.mainInsteadOfExtra
import io.github.glacier_jellyfin.androidtv.core.data.media.toTrack
import io.github.glacier_jellyfin.androidtv.core.data.playback.MediaSegment
import io.github.glacier_jellyfin.androidtv.core.data.playback.SegmentKind
import io.github.glacier_jellyfin.androidtv.core.data.playback.mergeOverlapping
import io.github.glacier_jellyfin.androidtv.core.log.Log
import java.util.UUID
import kotlinx.coroutines.CancellationException
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType

/**
 * TV 1.1 (C): a Silo version's audio and subtitle tracks as Glacier's [TrackChoices], for the title's page. The stream
 * indexes are desktop 1.11's (`SiloCatalogMap.Streams`), so stream D turns them back the same way: the video tracks
 * from 0, the audio tracks after them, then each subtitle track at the file index Silo names (`index`) when it is past
 * the audio and free, else the next free one. Each track goes through Glacier's own reading of a stream
 * ([toTrack]: forced, SDH, captions, commentary by name), as a Jellyfin one does.
 */
object SiloTracks {

    /** The layout of [version]'s streams: the audio tracks' indexes, then the subtitle tracks', in Silo's order. */
    fun indexes(version: SiloVersionFacts): Pair<List<Int>, List<Int>> {
        var next = version.videoTracks.size
        val audio = version.audioTracks.map { next++ }
        val used = (0 until next).toMutableSet()
        val subtitles = version.subtitleTracks.map { track ->
            val own = track.index?.takeIf { it >= next && it !in used }
            val index = own ?: generateSequence(next) { it + 1 }.first { it !in used }
            used += index
            index
        }
        return audio to subtitles
    }

    /** The version's choices; null when it lists no audio and no subtitle track. */
    fun choices(version: SiloVersionFacts, onlyForced: Boolean): TrackChoices? {
        val (audioIndexes, subtitleIndexes) = indexes(version)
        val audio = version.audioTracks.zip(audioIndexes) { t, i -> audioTrack(t, i) }
        val subtitles = version.subtitleTracks.zip(subtitleIndexes) { t, i -> subtitleTrack(t, i) }
        if (audio.isEmpty() && subtitles.isEmpty()) return null
        val effective = version.effectiveAudio?.let { audio.getOrNull(it) }
        val pick = (effective ?: audio.firstOrNull { it.default } ?: audio.firstOrNull())?.index
        val defaultAudio = mainInsteadOfExtra(pick, audio)
        // Silo has no subtitle pick of its own for a viewer: the file's default or forced track, else none
        val serverSubtitle = version.subtitleTracks.zip(subtitles).firstOrNull { (t, _) -> t.default || t.forced }
            ?.second?.index
        return TrackChoices(
            audio = audio,
            subtitles = subtitles,
            defaultAudio = defaultAudio,
            defaultSubtitle = fullInsteadOfForced(
                serverSubtitle,
                subtitles,
                audio.firstOrNull { it.index == defaultAudio },
                onlyForced,
            ),
            serverSubtitle = serverSubtitle,
            onlyForced = onlyForced,
        )
    }

    private fun audioTrack(track: SiloAudioTrack, index: Int): Track = MediaStream(
        type = MediaStreamType.AUDIO,
        index = index,
        language = track.language,
        codec = track.codec,
        profile = track.profile,
        channels = track.channels,
        title = track.title,
        isInterlaced = false,
        isDefault = track.default,
        isForced = false,
        isHearingImpaired = false,
        isExternal = false,
        isOriginal = false,
        isTextSubtitleStream = false,
        supportsExternalStream = false,
    ).toTrack()

    private fun subtitleTrack(track: SiloSubtitleTrack, index: Int): Track = MediaStream(
        type = MediaStreamType.SUBTITLE,
        index = index,
        language = track.language,
        codec = track.codec,
        title = track.title,
        isInterlaced = false,
        isDefault = track.default,
        isForced = track.forced,
        isHearingImpaired = track.hearingImpaired,
        isExternal = track.external,
        isOriginal = false,
        isTextSubtitleStream = track.codec?.lowercase() in TEXT_CODECS,
        supportsExternalStream = true,
    ).toTrack()

    private val TEXT_CODECS = setOf("subrip", "srt", "ass", "ssa", "webvtt", "vtt", "mov_text", "text")
}

/**
 * TV 1.1 (C): Silo's own skip markers for SkipChain, from `watch/{id}`: the played file's intro, credits, recap and
 * preview (desktop 1.10's B3 mapping: intro is Intro, credits Outro, recap Recap, preview Preview). Every occurrence in
 * `marker_segments` counts (a file can have two credits); without them, the version's named markers. As desktop's
 * rules: credits or a preview with a start and no end run to the file's end; an intro or a recap with an end and no
 * start start at zero; an empty marker (`{}`) is none.
 */
object SiloSkips {

    /** The markers of the file [details] plays (its [ItemDetails.fileId], else the first); empty when it has none. */
    suspend fun markers(silo: SiloSession, details: ItemDetails): List<MediaSegment> {
        val contentId = silo.ids.toNative(details.item.id, SiloIdKind.Item) ?: return emptyList()
        val file = details.fileId?.let(::uuidOfHex)?.let { silo.ids.toNative(it, SiloIdKind.MediaSource) }
        val versions = silo.get("/api/v2/watch/${SiloDetails.segment(contentId)}")
            .siloAs(WatchFacts.serializer()).versions
        val version = versions.firstOrNull { it.fileId == file } ?: versions.firstOrNull() ?: return emptyList()
        return of(version)
    }

    /** A version's markers as segments, sorted by start. */
    fun of(version: SiloVersionFacts): List<MediaSegment> {
        val length = version.seconds
        val occurrences = version.markerSegments.mapNotNull { span(it.kind, it.startSeconds, it.endSeconds, length) }
        val named = if (occurrences.isNotEmpty()) {
            emptyList()
        } else {
            listOfNotNull(
                version.intro?.let { span(INTRO, it.from, it.to, length) },
                version.credits?.let { span(CREDITS, it.from, it.to, length) },
                version.recap?.let { span(RECAP, it.from, it.to, length) },
                version.preview?.let { span(PREVIEW, it.from, it.to, length) },
            )
        }
        return mergeOverlapping(occurrences + named)
    }

    private fun span(
        kind: String,
        start: Double?,
        end: Double?,
        length: Double?,
    ): MediaSegment? {
        val segment = KINDS[kind.lowercase()] ?: return null
        val atFront = segment == SegmentKind.Intro || segment == SegmentKind.Recap
        // an intro or a recap left without a start starts at zero; credits or a preview without an end run to the end
        val from = start ?: 0.0.takeIf { end != null && atFront }
        val to = end ?: length.takeIf { start != null && !atFront }
        if (from == null || to == null) return null
        return MediaSegment(segment, (from * MS).toLong(), (to * MS).toLong()).takeIf { from >= 0 && to > from }
    }

    /**
     * SkipChain's feed: the signed-in Silo profile's markers for [ItemDetails]; empty on Jellyfin, and when the read
     * fails (logged: playback goes on without them).
     */
    fun feed(sessions: SessionManager): suspend (ItemDetails) -> List<MediaSegment> = feed@{ details ->
        val silo = sessions.session.value?.silo ?: return@feed emptyList()
        try {
            markers(silo, details)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SiloError) {
            Log.w(TAG, "Silo's markers didn't come (${e.status}, ${e.code})")
            emptyList()
        }
    }

    // a file id as Glacier's models carry it (the layer's 32 hex digits) as a UUID
    private fun uuidOfHex(hex: String): UUID? = runCatching {
        UUID.fromString(hex.replaceFirst(HEX_PARTS, "$1-$2-$3-$4-$5"))
    }.getOrNull()

    private const val TAG = "SiloSkips"
    private const val INTRO = "intro"
    private const val CREDITS = "credits"
    private const val RECAP = "recap"
    private const val PREVIEW = "preview"
    private val KINDS = mapOf(
        INTRO to SegmentKind.Intro,
        CREDITS to SegmentKind.Outro,
        RECAP to SegmentKind.Recap,
        PREVIEW to SegmentKind.Preview,
    )
    private const val MS = 1_000.0
    private val HEX_PARTS = Regex(
        "^([0-9a-fA-F]{8})-?([0-9a-fA-F]{4})-?([0-9a-fA-F]{4})-?([0-9a-fA-F]{4})-?([0-9a-fA-F]{12})$",
    )
}

/** `watch/{id}`'s versions (TV 1.1, C: only the markers are read here; stream D reads its own). */
@kotlinx.serialization.Serializable
internal data class WatchFacts(val versions: List<SiloVersionFacts> = emptyList())
