// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement

/*
 * TV 1.1 (D): Silo's playback protocol v3 as the OpenAPI names it (the QA server's own `openapi.json`, 2026-12-04), only
 * the members Nixie for TV reads or sends. A request body's members are the contract's (`additionalProperties: false`:
 * anything else is a 422), so they are written with [SiloPlayJson] (defaults written, nulls left out). Nothing here says
 * a URL, a stream reference (`st`) or a header's value in its toString.
 */

/** The bodies' writer: defaults written (protocol_version, attempt_count), nulls left out. */
val SiloPlayJson: Json = Json {
    encodeDefaults = true
    explicitNulls = false
    ignoreUnknownKeys = true
}

/** A body as the JSON tree [SiloSession.send] takes. */
internal inline fun <reified T> siloBody(value: T): JsonElement = SiloPlayJson.encodeToJsonElement(value)

/** `GET /playback/capabilities` (PlaybackCapabilities). */
@Serializable
data class SiloPlayCaps(
    val allowed: Boolean = false,
    /** available, disabled, not_configured or unsupported. */
    val state: String = "",
    val deliveries: List<String> = emptyList(),
    val features: List<String> = emptyList(),
    @SerialName("protocol_versions") val protocolVersions: List<Int> = emptyList(),
    /** Sent back with every start, progress, replan and stop. */
    @SerialName("installation_id") val installationId: String? = null,
    val revision: String = "",
)

/** startPlayback's and replanPlayback's answer (PlaybackDecision): a plan, or a terminal refusal. */
@Serializable
data class SiloDecision(
    val outcome: String = "",
    @SerialName("protocol_version") val protocolVersion: Int = 0,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("playback_plan") val plan: SiloPlan? = null,
    val terminal: SiloTerminal? = null,
) {
    override fun toString(): String =
        "SiloDecision(outcome: $outcome, plan: ${plan ?: "none"}, terminal: ${terminal?.reason ?: "none"})"
}

/** TerminalV3: Silo won't play it; its message is for the log, never shown. */
@Serializable
data class SiloTerminal(
    val reason: String = "",
    val message: String = "",
    val retryable: Boolean = false,
)

/** PlaybackPlan: the one way the session plays now. */
@Serializable
data class SiloPlan(
    @SerialName("plan_id") val planId: String = "",
    @SerialName("plan_attempt_key") val planAttemptKey: String = "",
    @SerialName("session_id") val sessionId: String? = null,
    /** original_http, server_remux_progressive, server_remux_hls, server_transcode_hls. */
    val delivery: String = "",
    @SerialName("decision_reason") val decisionReason: String = "",
    @SerialName("requested_media_file_id") val requestedFileId: String = "",
    @SerialName("effective_media_file_id") val effectiveFileId: String = "",
    /** When the stream's signed reference runs out (RFC 3339); null when Silo didn't say. */
    @SerialName("expires_at") val expiresAt: String? = null,
    val stream: SiloStream = SiloStream(),
    val timeline: SiloTimeline = SiloTimeline(),
    @SerialName("selected_tracks") val selectedTracks: SiloSelectedTracks? = null,
    @SerialName("active_quality") val activeQuality: String? = null,
    @SerialName("available_qualities") val qualities: List<SiloQuality> = emptyList(),
    val transformations: List<SiloTransformation> = emptyList(),
    val subtitle: SiloSubtitleDecision? = null,
    val source: SiloPlanSource? = null,
    @SerialName("effective_recipe") val recipe: SiloRecipe? = null,
) {
    /** Never a URL: the plan, its delivery and its timeline's offset. */
    override fun toString(): String =
        "SiloPlan(delivery: $delivery, reason: $decisionReason, offset: ${timeline.offsetSeconds} s, $stream)"
}

/** StreamV3: where the session's media is. Its URL carries its own signed reference (`st`), used as it is. */
@Serializable
data class SiloStream(
    val url: String = "",
    val protocol: String = "",
    val container: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    /** The stream's own headers (never the session's token). */
    val headers: Map<String, String> = emptyMap(),
    /** "none" (the URL's `st` lives with its plan) or "session" ([headerRefreshUrl] makes them fresh). */
    @SerialName("header_refresh") val headerRefresh: String = "",
    @SerialName("header_refresh_url") val headerRefreshUrl: String? = null,
) {
    override fun toString(): String =
        "SiloStream(protocol: $protocol, headers: ${headers.size}, refresh: $headerRefresh)"
}

/** TimelineV3: how the stream's time maps to the title's (a remux may start mid-file). */
@Serializable
data class SiloTimeline(
    @SerialName("timeline_offset_seconds") val offsetSeconds: Double = 0.0,
    @SerialName("player_start_seconds") val playerStartSeconds: Double = 0.0,
    @SerialName("source_start_seconds") val sourceStartSeconds: Double = 0.0,
    @SerialName("stream_origin_seconds") val streamOriginSeconds: Double = 0.0,
    @SerialName("can_seek_anywhere") val canSeekAnywhere: Boolean = false,
    @SerialName("seek_window_start_seconds") val windowStartSeconds: Double? = null,
    @SerialName("seek_window_end_seconds") val windowEndSeconds: Double? = null,
    @SerialName("seek_restoration") val seekRestoration: String = "",
)

/** AvailableQualityV3: a rung the viewer may pick (a quality_change replan names its [label]). */
@Serializable
data class SiloQuality(
    val label: String = "",
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("bitrate_kbps") val bitrateKbps: Long? = null,
    val height: Int? = null,
    @SerialName("preserves_source") val preservesSource: Boolean = false,
)

/** TransformationV3: one named change Silo makes to the media on the way, and who makes it. */
@Serializable
data class SiloTransformation(
    val name: String = "",
    val executor: String = "",
    @SerialName("recipe_version") val recipeVersion: String = "",
)

/** EffectiveRecipeV3: what the stream is, after Silo's changes. */
@Serializable
data class SiloRecipe(
    @SerialName("video_codec") val videoCodec: String? = null,
    @SerialName("audio_codec") val audioCodec: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("bitrate_kbps") val bitrateKbps: Long? = null,
    @SerialName("audio_channels") val audioChannels: Int? = null,
    @SerialName("segment_container") val segmentContainer: String? = null,
)

/** PlaybackSource: the file's own facts, as the plan names them. */
@Serializable
data class SiloPlanSource(
    @SerialName("media_file_id") val fileId: String = "",
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    val container: String? = null,
    @SerialName("video_codec") val videoCodec: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("bitrate_kbps") val bitrateKbps: Long? = null,
)

/** SelectedTracksV3: the tracks a plan plays, by Silo's id and ordinal. */
@Serializable
data class SiloSelectedTracks(val audio: SiloTrackIdentity? = null, val subtitle: SiloTrackIdentity? = null)

/** TrackIdentityV3: `file:{file_id}:{kind}:{ordinal}` and the ordinal. */
@Serializable
data class SiloTrackIdentity(val id: String, val index: Long? = null)

/** SubtitleDecisionV3: the subtitle inventory of the plan and the one shown (off, embedded, sidecar, hls_rendition, burn_in). */
@Serializable
data class SiloSubtitleDecision(
    val mode: String = "off",
    @SerialName("track_id") val trackId: String? = null,
    val inventory: List<SiloSubtitleEntry> = emptyList(),
    val artifact: SiloSubtitleArtifact? = null,
)

/** SubtitleInventoryItemV3: one subtitle and how it would reach the screen. */
@Serializable
data class SiloSubtitleEntry(
    @SerialName("track_id") val trackId: String = "",
    @SerialName("combined_index") val combinedIndex: Int = -1,
    /** embedded, external, stored... */
    val source: String = "",
    val codec: String? = null,
    val language: String? = null,
    val label: String? = null,
    val forced: Boolean = false,
    val default: Boolean = false,
    @SerialName("hearing_impaired") val hearingImpaired: Boolean = false,
    /** embedded, sidecar, hls_rendition, burn_in_only... */
    val delivery: String = "",
    /** A sidecar's signed URL (carries `st`: never logged). */
    val url: String? = null,
    @SerialName("stream_index") val streamIndex: Int? = null,
    val unplayable: Boolean = false,
) {
    override fun toString(): String = "SiloSubtitleEntry($combinedIndex, $source, $delivery, url: ${url != null})"
}

/** SubtitleArtifactV3: the one file the shown subtitle comes as. */
@Serializable
data class SiloSubtitleArtifact(
    val url: String = "",
    val format: String? = null,
    @SerialName("timing_origin_seconds") val timingOriginSeconds: Double = 0.0,
) {
    override fun toString(): String = "SiloSubtitleArtifact($format)"
}

/** Progress's and stop's answer (PlaybackMutation). */
@Serializable
data class SiloMutation(
    val outcome: String = "",
    @SerialName("stop_id") val stopId: String? = null,
    @SerialName("history_id") val historyId: String? = null,
    val accepted: SiloAccepted? = null,
)

/** PlaybackAccepted: the sample Silo took. */
@Serializable
data class SiloAccepted(
    val sequence: Long = 0,
    val position: Double = 0.0,
    @SerialName("is_paused") val isPaused: Boolean = false,
)

// ---- watch/{id}: the item's files, their tracks and markers

/** WatchDetail: what the player needs of a film or an episode. */
@Serializable
data class SiloWatch(
    @SerialName("content_id") val contentId: String = "",
    val type: String = "",
    val versions: List<SiloWatchVersion> = emptyList(),
)

/** WatchFileVersion: one file, with its tracks and markers. */
@Serializable
data class SiloWatchVersion(
    @SerialName("file_id") val fileId: String,
    val resolution: String? = null,
    @SerialName("codec_video") val codecVideo: String? = null,
    @SerialName("codec_audio") val codecAudio: String? = null,
    val hdr: Boolean = false,
    val container: String? = null,
    @SerialName("file_size") val fileSize: Long? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    /** Kbit/s. */
    val bitrate: Long? = null,
    @SerialName("edition_raw") val editionRaw: String? = null,
    @SerialName("video_tracks") val videoTracks: List<SiloVideoTrack> = emptyList(),
    @SerialName("audio_tracks") val audioTracks: List<SiloAudioTrack> = emptyList(),
    @SerialName("subtitle_tracks") val subtitleTracks: List<SiloSubtitleTrack> = emptyList(),
    @SerialName("marker_segments") val markers: List<SiloMarkerSegment> = emptyList(),
    val intro: SiloWatchMarker? = null,
    val credits: SiloWatchMarker? = null,
    val recap: SiloWatchMarker? = null,
    val preview: SiloWatchMarker? = null,
    @SerialName("trickplay_available") val trickplayAvailable: Boolean = false,
)

/** WatchVideoTrack. */
@Serializable
data class SiloVideoTrack(
    val codec: String? = null,
    val profile: String? = null,
    val level: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("bit_depth") val bitDepth: Int? = null,
    /** "23.976": a string in the contract. */
    @SerialName("frame_rate") val frameRate: String? = null,
    @SerialName("video_range_type") val rangeType: String? = null,
    @SerialName("dv_profile") val dolbyVisionProfile: Int? = null,
    val title: String? = null,
)

/** WatchAudioTrack. */
@Serializable
data class SiloAudioTrack(
    val codec: String? = null,
    val profile: String? = null,
    val language: String? = null,
    val title: String? = null,
    @SerialName("embedded_title") val embeddedTitle: String? = null,
    val channels: Int? = null,
    val layout: String? = null,
    @SerialName("sample_rate") val sampleRate: Int? = null,
    /** Kbit/s. */
    val bitrate: Long? = null,
    val default: Boolean = false,
)

/** WatchSubtitleTrack: [index] is its number among the file's streams (sidecars after the embedded ones). */
@Serializable
data class SiloSubtitleTrack(
    val index: Int? = null,
    val codec: String? = null,
    val language: String? = null,
    val title: String? = null,
    @SerialName("embedded_title") val embeddedTitle: String? = null,
    val default: Boolean = false,
    val forced: Boolean = false,
    @SerialName("hearing_impaired") val hearingImpaired: Boolean = false,
    val external: Boolean = false,
)

/**
 * MarkerOccurrence: intro, credits, recap or preview, in the file's seconds; a file may have two credits. A missing
 * start or end is null (C's SiloSkips: an intro with no start starts at 0, credits with no end run to the file's end).
 */
@Serializable
data class SiloMarkerSegment(
    val kind: String = "",
    @SerialName("start_seconds") val startSeconds: Double? = null,
    @SerialName("end_seconds") val endSeconds: Double? = null,
)

/** WatchMarker: a missing start or end is null (F: credits with no end run to the file's end, as C reads them). */
@Serializable
data class SiloWatchMarker(
    @SerialName("start_seconds") val startSeconds: Double? = null,
    @SerialName("end_seconds") val endSeconds: Double? = null,
)

// ---- the bodies

/** startPlayback's body (PlaybackStartBody), protocol v3. */
@Serializable
data class SiloStartBody(
    @SerialName("installation_id") val installationId: String,
    @SerialName("file_id") val fileId: String,
    @SerialName("profile_id") val profileId: String,
    /** A fresh id for this attempt to play (`nixie-<32 hex>`); Silo is idempotent on it and the body. */
    @SerialName("playback_attempt_id") val attemptId: String,
    /** Where to start, in the title's seconds: sent on every start, 0 included (none would ask Silo for the saved spot). */
    @SerialName("start_position") val startPosition: Double,
    @SerialName("quality_preference") val qualityPreference: String,
    @SerialName("subtitle_fidelity_preference") val subtitleFidelity: String,
    @SerialName("client_capabilities") val capabilities: JsonObject,
    @SerialName("client_playback_context") val context: JsonObject,
    @SerialName("client_features") val features: List<String>,
    @SerialName("audio_track_id") val audioTrackId: String? = null,
    @SerialName("audio_track_index") val audioTrackIndex: Long? = null,
    @SerialName("subtitle_track_id") val subtitleTrackId: String? = null,
    @SerialName("subtitle_track_index") val subtitleTrackIndex: Long? = null,
    /** False when this TV named the file (Silo may otherwise choose another version). */
    @SerialName("allow_alternate_versions") val allowAlternateVersions: Boolean? = null,
    @SerialName("bandwidth_cap_kbps") val bandwidthCapKbps: Long? = null,
    @SerialName("protocol_version") val protocolVersion: Int = PROTOCOL,
) {
    companion object {
        const val PROTOCOL = 3
    }
}

/** replanPlayback's body (PlaybackReplanBody). */
@Serializable
data class SiloReplanBody(
    @SerialName("installation_id") val installationId: String,
    @SerialName("playback_attempt_id") val attemptId: String,
    /** The same for every retry of one replan (Silo is idempotent on it and the body). */
    @SerialName("replan_request_id") val replanRequestId: String,
    @SerialName("plan_attempt_id") val planAttemptId: String,
    @SerialName("plan_attempt_key") val planAttemptKey: String,
    @SerialName("failed_plan_id") val failedPlanId: String,
    @SerialName("attempt_count") val attemptCount: Long,
    @SerialName("attempted_plan_keys") val attemptedPlanKeys: List<String>,
    /** failure_recovery, seek_reanchor, seek_failure_recovery, track_change, quality_change, output_change. */
    val operation: String,
    @SerialName("position_seconds") val positionSeconds: Double,
    @SerialName("quality_preference") val qualityPreference: String,
    @SerialName("selected_tracks") val selectedTracks: SiloSelectedTracks,
    @SerialName("client_capabilities") val capabilities: JsonObject,
    @SerialName("client_playback_context") val context: JsonObject,
    @SerialName("client_features") val features: List<String>,
    @SerialName("bandwidth_cap_kbps") val bandwidthCapKbps: Long? = null,
    /** FailureV3, after a failure. */
    val failure: SiloFailureReport? = null,
    @SerialName("protocol_version") val protocolVersion: Int = SiloStartBody.PROTOCOL,
)

/** FailureV3. */
@Serializable
data class SiloFailureReport(val classification: String)

/** updatePlaybackProgress's body: the sequence one more than the last each time. */
@Serializable
data class SiloProgressBody(
    @SerialName("installation_id") val installationId: String,
    val sequence: Long,
    /** The title's position, in seconds. */
    val position: Double,
    @SerialName("is_paused") val isPaused: Boolean,
)

/** stopPlayback's body: one [stopId] per session, for every retry; the final sample when there is one. */
@Serializable
data class SiloStopBody(
    @SerialName("installation_id") val installationId: String,
    @SerialName("stop_id") val stopId: String,
    val sequence: Long? = null,
    val position: Double? = null,
    @SerialName("is_paused") val isPaused: Boolean? = null,
)

/** The replan operations. */
object SiloReplans {
    const val FAILURE = "failure_recovery"
    const val SEEK = "seek_reanchor"
    const val TRACK = "track_change"
    const val QUALITY = "quality_change"
}

/** The deliveries a plan names. */
object SiloDeliveries {
    const val ORIGINAL = "original_http"
    const val REMUX_PROGRESSIVE = "server_remux_progressive"
    const val REMUX_HLS = "server_remux_hls"
    const val TRANSCODE_HLS = "server_transcode_hls"
}

/** TV 1.4: WatchTrickplay, a file's seek-bar previews (`GET watch/{id}/trickplay?file_id=`): sheets of signed URLs. */
@Serializable
data class SiloTrickplay(
    @SerialName("file_id") val fileId: String = "",
    @SerialName("interval_ms") val intervalMs: Long = 0,
    @SerialName("thumbnail_count") val thumbnailCount: Int = 0,
    @SerialName("thumbnail_width") val thumbnailWidth: Int = 0,
    @SerialName("thumbnail_height") val thumbnailHeight: Int = 0,
    @SerialName("tile_columns") val tileColumns: Int = 0,
    @SerialName("tile_rows") val tileRows: Int = 0,
    val sheets: List<SiloTrickplaySheet> = emptyList(),
) {
    /** Never a sheet's signed URL. */
    override fun toString() = "SiloTrickplay { $thumbnailCount thumbnails, ${sheets.size} sheets }"
}

/** One sheet of previews; [url] is signed. */
@Serializable
data class SiloTrickplaySheet(val index: Int = 0, val url: String = "") {
    /** Never the signed URL. */
    override fun toString() = "SiloTrickplaySheet { $index }"
}
