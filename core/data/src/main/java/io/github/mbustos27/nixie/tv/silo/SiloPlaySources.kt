// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MagicNumber")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.Track
import io.github.glacier_jellyfin.androidtv.core.data.media.toTrack
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackMethod
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSubtitle
import io.github.glacier_jellyfin.androidtv.core.data.playback.SourceAudio
import io.github.glacier_jellyfin.androidtv.core.data.playback.SourceFile
import io.github.glacier_jellyfin.androidtv.core.data.playback.SourceVideo
import io.github.glacier_jellyfin.androidtv.core.data.playback.SubtitleDelivery
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.play.NixieFilePicture
import io.github.mbustos27.nixie.tv.data.play.SubtitleDeliveries
import io.github.mbustos27.nixie.tv.subtitles.PictureSubtitles
import java.net.URI
import java.net.URISyntaxException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jellyfin.sdk.model.api.MediaStreamType

/**
 * TV 1.1 (D): a Silo plan as Glacier's own [PlaybackSource], so the player plays it as it plays a Jellyfin stream:
 * - **The stream:** the plan's URL made absolute on Silo's address and otherwise byte for byte (its `st` never decoded),
 *   HLS for the `*_hls` deliveries, and only the plan's own headers (never `Authorization` or `X-Profile-Token`).
 * - **The method:** `original_http` is direct play (every audio track in the stream, switched in the player); a remux
 *   is a direct stream; a transcode is a transcode.
 * - **Tracks** in Glacier's numbering ([SiloTrackMap]). Each subtitle of the plan's inventory comes as it says: inside
 *   the stream (`embedded`, not over HLS), Silo's sidecar file (`sidecar`, an HLS rendition with a URL), else burned in.
 * - **The info panel:** why Silo chose this (`decision_reason`) and what it does to the file (`transformations`) are the
 *   source's reasons; the file's own facts are its [SourceFile].
 * - **Quality:** [PlaybackSource.streamBitrate] is the stream's bitrate only while the plan has a lower rung, so the
 *   player steps down (a `quality_change` replan) only when there is one. No ladder: Glacier's tiers don't carry over.
 */
internal object SiloPlaySources {
    private val SESSION_HEADERS = setOf("authorization", "x-profile-token")
    private val TOKEN_KEYS = setOf("token", "api_key", "apikey", "access_token")
    private const val TAG = "SiloPlayback"

    fun source(play: SiloPlay): PlaybackSource {
        val plan = play.plan
        val tracks = play.tracks
        val base = play.silo.siloUrl
        val url = SiloPlayUrls.resolve(base, plan.stream.url)
            ?: throw SiloPlayRefused(SiloRefusal.Other, "no_stream_url")
        val method = methodOf(plan.delivery)
        val hls = hls(plan)
        val subtitles = subtitlesOf(play, url = { SiloPlayUrls.sidecar(base, it, url) }, hls = hls)
        val audioIndex = plan.selectedTracks?.audio?.index?.toInt()?.let(tracks::audioIndex) ?: tracks.audioIndex(0)
        val current = currentKbps(plan, method)
        val lower = current != null && plan.qualities.any { (it.bitrateKbps ?: Long.MAX_VALUE) < current }
        val shown = shownOf(play, subtitles)
        val notShown = shown.notShown
        Log.i(TAG, "Subtitles of the plan: " + describe(play, subtitles, notShown, shown.fromFile))
        val inFile = fileSubtitles(play).takeIf { plan.delivery == SiloDeliveries.ORIGINAL && it.isNotEmpty() }
        return PlaybackSource(
            itemId = play.itemId,
            mediaSourceId = play.silo.ids.remember(SiloIdKind.MediaSource, effectiveFile(plan, tracks))
                .toString().replace("-", ""),
            playSessionId = play.sessionId,
            url = url,
            isHls = hls,
            method = method,
            headers = headersOf(play),
            audioIndex = audioIndex,
            subtitleIndex = shown.index.takeIf { !notShown },
            subtitleNotShown = notShown,
            nixieFileSubtitles = inFile,
            nixieFilePictures = filePictures(play, subtitles),
            audioTracks = tracks.audioTracks(),
            subtitles = subtitles,
            file = fileOf(plan, tracks, method, hls),
            streamBitrate = current?.takeIf { lower }?.let { (it * 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() },
            pictureHeight = if (method == PlaybackMethod.Transcode) {
                plan.recipe?.height ?: plan.qualities.firstOrNull { it.label == plan.activeQuality }?.height
            } else {
                null
            },
        )
    }

    fun methodOf(delivery: String): PlaybackMethod = when (delivery) {
        SiloDeliveries.ORIGINAL -> PlaybackMethod.DirectPlay
        SiloDeliveries.TRANSCODE_HLS -> PlaybackMethod.Transcode
        else -> PlaybackMethod.DirectStream
    }

    fun hls(plan: SiloPlan): Boolean = plan.stream.protocol.equals("hls", ignoreCase = true) ||
        plan.delivery == SiloDeliveries.REMUX_HLS || plan.delivery == SiloDeliveries.TRANSCODE_HLS

    /** The file the plan plays: the one Silo moved to, else the one asked for. */
    fun effectiveFile(plan: SiloPlan, tracks: SiloTrackMap): String =
        plan.effectiveFileId.ifEmpty { plan.requestedFileId.ifEmpty { tracks.fileId } }

    /** The subtitle a plan shows: its Glacier [index], whether the TV can't show it, whether it is read [fromFile]. */
    private class Shown(
        val index: Int?,
        val notShown: Boolean,
        val fromFile: Boolean,
    )

    private fun shownOf(play: SiloPlay, subtitles: List<PlaybackSubtitle>): Shown {
        val plan = play.plan
        val index = shownSubtitle(play)?.takeIf { shown -> subtitles.any { it.track.index == shown } }
            ?: return Shown(null, notShown = false, fromFile = false)
        val entry = shownEntry(plan)
        val inFile = entry != null && original(play)
        // TV 1.5.2: the plan shows a picture subtitle as a separate file, which the TV can't read: not shown, and said
        // so. Judged by the entry's delivery: one inside the file shows as before, whatever the plan's mode word.
        val shows = SubtitleDeliveries.siloShows(
            plan.subtitle?.mode.orEmpty(),
            entry?.delivery.orEmpty(),
            entry?.codec,
            entry?.url,
            inFile,
        )
        // TV 1.5.3: a picture stream of the original file, read from the file and not from Silo's sidecar
        val fromFile = inFile && entry?.delivery != "embedded" &&
            subtitles.firstOrNull { it.track.index == index }?.delivery == SubtitleDelivery.Embedded
        return Shown(index, notShown = !shows, fromFile = shows && fromFile)
    }

    /**
     * TV 1.5.3: the original file is what plays (`original_http`), so a picture subtitle may be one of its own
     * streams, and the player looks for it there (the review, M1: nothing rests on what Silo says of its source). Not
     * once the player found none ([SiloPlay.burnPictures]).
     */
    private fun original(play: SiloPlay): Boolean =
        !play.burnPictures && play.plan.delivery == SiloDeliveries.ORIGINAL && !hls(play.plan)

    /** TV 1.5.3: the picture subtitles the player looks for in the file, by index; null when it has none to look for. */
    private fun filePictures(play: SiloPlay, subtitles: List<PlaybackSubtitle>): List<NixieFilePicture>? {
        if (!original(play)) return null
        val hinted = fileSubtitles(play)
        val entries = play.plan.subtitle?.inventory.orEmpty().filter { it.combinedIndex >= 0 }
            .associateBy { play.tracks.subtitleIndex(it.combinedIndex) }
        // the plan's entry names the codec (the file's own track list may not)
        return subtitles.filter { it.delivery == SubtitleDelivery.Embedded }.mapNotNull { subtitle ->
            val index = subtitle.track.index
            val entry = entries[index]
            val picture = PictureSubtitles.isPicture(entry?.codec ?: subtitle.track.codec, entry?.url)
            val language = entry?.language ?: subtitle.track.language
            NixieFilePicture(index, language, entry?.streamIndex, index in hinted).takeIf { picture }
        }.takeIf { it.isNotEmpty() }
    }

    /**
     * TV 1.5.3: the Glacier indexes of every subtitle stream inside the file, in stream order (the file's own track
     * list, and the inventory's entries from `embedded`): a player of the original file lists them so.
     */
    private fun fileSubtitles(play: SiloPlay): List<Int> {
        val listed = play.tracks.fileSubtitles()
        val entries = play.plan.subtitle?.inventory.orEmpty()
            .filter { it.combinedIndex >= 0 && it.source == "embedded" }
            .map { play.tracks.subtitleIndex(it.combinedIndex) }
        return (listed + entries).distinct().sorted()
    }

    /** The Glacier index of the subtitle the plan shows; null when off (or the viewer asked for none). */
    fun shownSubtitle(play: SiloPlay): Int? {
        val decision = play.plan.subtitle ?: return null
        if (play.subtitlesOff || decision.mode == "off") return null
        val entry = decision.inventory.firstOrNull { it.trackId == decision.trackId && it.combinedIndex >= 0 }
        val ordinal = entry?.combinedIndex ?: play.plan.selectedTracks?.subtitle?.index?.toInt() ?: return null
        return play.tracks.subtitleIndex(ordinal)
    }

    /**
     * Whether the plan's media can play on this TV without the session's token: its URL carries no account credential,
     * and it carries its own signed reference (`st`) or its own headers (never the session's).
     */
    @Suppress("SwallowedException") // an address that doesn't parse is no signed one
    fun signed(stream: SiloStream): Boolean {
        val query = try {
            URI(stream.url.trim()).rawQuery
        } catch (e: URISyntaxException) {
            return false
        }.orEmpty()
        val keys = query.split('&').filter { it.isNotEmpty() }.map { it.substringBefore('=').lowercase() }
        if (keys.any { it in TOKEN_KEYS }) return false
        if (stream.headers.keys.any { it.lowercase() in SESSION_HEADERS }) return false
        return "st" in keys || stream.headers.isNotEmpty()
    }

    /** The plan's own stream headers (fresh ones when refreshed); never the session's. */
    fun headersOf(play: SiloPlay): Map<String, String> =
        (play.freshHeaders ?: play.plan.stream.headers).filterKeys { it.lowercase() !in SESSION_HEADERS }

    private fun currentKbps(plan: SiloPlan, method: PlaybackMethod): Long? {
        val rung = plan.qualities.firstOrNull { it.label == plan.activeQuality }?.bitrateKbps
        val converted = if (method == PlaybackMethod.Transcode) plan.recipe?.bitrateKbps ?: rung else null
        return converted ?: plan.source?.bitrateKbps
    }

    private fun subtitlesOf(
        play: SiloPlay,
        url: (String?) -> String?,
        hls: Boolean,
    ): List<PlaybackSubtitle> {
        val decision = play.plan.subtitle ?: return emptyList()
        val tracks = play.tracks
        val own = tracks.subtitleTracks().associateBy { it.index }
        return decision.inventory.filter { it.combinedIndex >= 0 }.map { entry ->
            val index = tracks.subtitleIndex(entry.combinedIndex)
            val shown = decision.mode != "off" && entry.trackId == decision.trackId
            val address = url(entry.url)
            // TV 1.5.2: a picture subtitle with a sidecar address is burned in, never a file (SubtitleDeliveries)
            val delivery = SubtitleDeliveries.silo(
                shown,
                decision.mode,
                entry.delivery,
                entry.unplayable,
                entry.codec,
                address,
                hls,
                original(play),
            )
            PlaybackSubtitle(
                own[index] ?: trackOf(entry, index),
                delivery,
                address.takeIf { delivery == SubtitleDelivery.External },
            )
        }.sortedBy { it.track.index }
    }

    // the inventory entry of the subtitle the plan shows
    private fun shownEntry(plan: SiloPlan): SiloSubtitleEntry? = plan.subtitle?.let { decision ->
        decision.inventory.firstOrNull { it.trackId == decision.trackId && it.combinedIndex >= 0 }
    }

    // TV 1.5.2: the log's line on a plan's subtitles: kinds, Silo's delivery and Nixie's, counts; never an address
    private fun describe(
        play: SiloPlay,
        subtitles: List<PlaybackSubtitle>,
        notShown: Boolean,
        fromFile: Boolean,
    ): String {
        val decision = play.plan.subtitle ?: return SubtitleDeliveries.describe(emptyList(), notShown)
        val mine = subtitles.associateBy { it.track.index }
        val rows = decision.inventory.filter { it.combinedIndex >= 0 }.map { entry ->
            val shown = decision.mode != "off" && entry.trackId == decision.trackId
            SubtitleDeliveries.Row(
                PictureSubtitles.isPicture(entry.codec, entry.url),
                SubtitleDeliveries.siloWords(entry.delivery, decision.mode.takeIf { shown }, entry.source),
                mine[play.tracks.subtitleIndex(entry.combinedIndex)]?.delivery,
                shown && !play.subtitlesOff,
            )
        }
        return SubtitleDeliveries.describe(rows, notShown, fromFile)
    }

    // a subtitle the file's version doesn't list (one downloaded after the scan)
    private fun trackOf(entry: SiloSubtitleEntry, index: Int): Track = SiloTrackMap.stream(
        MediaStreamType.SUBTITLE,
        index,
        entry.language,
        entry.codec,
        entry.label,
        entry.label ?: entry.language,
        default = entry.default,
        forced = entry.forced,
        hearingImpaired = entry.hearingImpaired,
        external = entry.source != "embedded",
    ).toTrack()

    private fun fileOf(
        plan: SiloPlan,
        tracks: SiloTrackMap,
        method: PlaybackMethod,
        hls: Boolean,
    ): SourceFile {
        val version = tracks.version
        val video = version.videoTracks.firstOrNull()
        val direct = method == PlaybackMethod.DirectPlay
        val container = (plan.stream.container ?: plan.recipe?.segmentContainer)?.uppercase()
        return SourceFile(
            container = version.container ?: plan.source?.container,
            sizeBytes = version.fileSize,
            bitrate = (plan.source?.bitrateKbps ?: version.bitrate)?.let(::bps),
            streamContainer = when {
                direct -> null
                hls -> listOfNotNull("HLS", container).joinToString(" · ")
                else -> container
            },
            video = SourceVideo(
                codec = video?.codec ?: version.codecVideo ?: plan.source?.videoCodec,
                profile = video?.profile,
                width = video?.width ?: plan.source?.width,
                height = video?.height ?: plan.source?.height,
                bitDepth = video?.bitDepth,
                frameRate = video?.frameRate?.toFloatOrNull(),
                rangeType = video?.rangeType,
                dolbyVisionProfile = video?.dolbyVisionProfile,
            ),
            audio = version.audioTracks.mapIndexedNotNull { i, a ->
                val index = tracks.audioIndex(i) ?: return@mapIndexedNotNull null
                SourceAudio(index, a.codec, a.profile, a.channels, a.sampleRate, a.bitrate?.let { (it * 1000).toInt() })
            },
            transcodeReasons = if (direct) emptyList() else reasonsOf(plan),
        )
    }

    private fun bps(kbps: Long): Int = (kbps * 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /** Why Silo plays it this way, and what it does to the file: `decision_reason`, then each transformation's name. */
    fun reasonsOf(plan: SiloPlan): List<String> =
        (listOf(plan.decisionReason) + plan.transformations.map { it.name }).filter { it.isNotBlank() }.distinct()
}

/**
 * TV 1.1 (D): a plan's URLs on Silo's address, as desktop 1.11's `SiloUrls` makes them (fluentfin-mpv
 * `SiloPlayback.cs`): an absolute one as it is; `/api/...` joined to Silo's address, its path kept (a Silo served under
 * a sub-path); another root-relative one (relative to the API root, as Silo's fixtures write `/stream/{id}`) under
 * `/api/v2`. Byte for byte otherwise: the query (its `st`) is never parsed, decoded or encoded again.
 */
object SiloPlayUrls {
    private const val API = "/api/v2"

    /** [url] made absolute on [base]; null for none. */
    fun resolve(base: String, url: String?): String? {
        val text = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) return text
        val root = base.trim().trimEnd('/')
        return when {
            text.startsWith("/api/") -> root + text
            text.startsWith("/") -> root + API + text
            else -> "$root$API/$text"
        }
    }

    /**
     * A sidecar subtitle's URL, made absolute on [base], that the player can open on its own (F, found on the emulator
     * and checked live on the QA Silo): Silo's sidecars (`stream/{session}/subtitles/{track}?file_id=..`) carry no `st`
     * and answer 401 to the player, which sends no session; the stream's own `st` opens them (200). So a sidecar under
     * Silo's own `/api/v2/stream/` (Silo's address, its base path compared segment by segment) with no `st` of its own
     * gets the [stream]'s `st` part, byte for byte. Any other URL is as it is: `st` never goes to another host, nor to
     * another app on Silo's host.
     */
    fun sidecar(
        base: String,
        url: String?,
        stream: String,
    ): String? {
        val address = resolve(base, url) ?: return null
        val path = pathOnSilo(base, address)?.substringBefore('?') ?: return address
        if (!path.startsWith(STREAMS)) return address
        fun parts(text: String) = text.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
        if (parts(address).any { it.substringBefore('=').equals("st", ignoreCase = true) }) return address
        val st = parts(stream).firstOrNull { it.substringBefore('=') == "st" } ?: return address
        return address + (if ('?' in address) "&" else "?") + st
    }

    /**
     * [url]'s path and query on Silo's own address (to ask with the session), Silo's own path left out; null for another
     * origin, and for a path outside Silo's base path (compared segment by segment: `/silo-x` is not under `/silo`).
     */
    fun pathOnSilo(base: String, url: String?): String? {
        val full = resolve(base, url)?.toHttpUrlOrNull() ?: return null
        val home = base.trim().trimEnd('/').toHttpUrlOrNull() ?: return null
        val sameOrigin = full.scheme == home.scheme && full.host.equals(home.host, ignoreCase = true) &&
            full.port == home.port
        if (!sameOrigin) return null
        val prefix = home.encodedPathSegments.filter { it.isNotEmpty() }
        val segments = full.encodedPathSegments
        if (segments.size < prefix.size || segments.subList(0, prefix.size) != prefix) return null
        val rest = segments.drop(prefix.size).joinToString("/", prefix = "/")
        return rest + (full.encodedQuery?.let { "?$it" } ?: "")
    }

    /** Silo's play streams and their sidecars, on Silo's own path. */
    private const val STREAMS = "/api/v2/stream/"
}
