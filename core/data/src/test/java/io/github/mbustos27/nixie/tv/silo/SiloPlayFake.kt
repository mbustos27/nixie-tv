// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength", "MagicNumber", "LongMethod", "CyclomaticComplexMethod")

package io.github.mbustos27.nixie.tv.silo

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * TV 1.1 (D): Silo's playback protocol v3 on a [FakeSilo], with the rules desktop 1.11 and the fake server's
 * `silonative_play.py` have from the QA server: capabilities with an installation id; `watch/{id}` with one file (one
 * video, two audio tracks, two embedded subtitles and a sidecar); a start idempotent on its attempt; progress by
 * sequence (higher applied, lower `stale_sample`, the same with another sample a 409 `progress_conflict`); the first
 * stop wins; a replan of the current plan only. Each session's state is in [sessions]; [ended] makes Silo end one.
 */
class SiloPlayFake(private val silo: FakeSilo) {
    class Play(
        val id: String,
        val attempt: String,
        val startBody: JsonObject,
    ) {
        @Volatile var planId = ""

        @Volatile var lastSequence = 0L

        @Volatile var lastSample: String? = null

        val samples: MutableList<JsonObject> = CopyOnWriteArrayList()
        val replans: MutableList<JsonObject> = CopyOnWriteArrayList()
        val stops: MutableList<JsonObject> = CopyOnWriteArrayList()

        /** Set: answers progress and replan with it (404, or 410 with the code). */
        @Volatile var ended: FakeSilo.Answer? = null

        @Volatile var stopped = false
    }

    val sessions = ConcurrentHashMap<String, Play>()
    val starts: MutableList<JsonObject> = CopyOnWriteArrayList()

    /** The delivery of the next plans. */
    @Volatile var delivery = SiloDeliveries.ORIGINAL

    /** TV 1.4: what `watch/{id}/trickplay` answers; `watch/{id}` says `trickplay_available` when it is a 200. */
    @Volatile var trickplayAnswer: FakeSilo.Answer = FakeSilo.problem(404, "not_found")

    /** F: the file's markers as `watch/{id}` gives them (its `marker_segments` and named markers, JSON). */
    @Volatile var markers =
        """"marker_segments":[{"kind":"intro","start_seconds":10,"end_seconds":70},{"kind":"credits","start_seconds":560,"end_seconds":600}]"""

    /** Why a subtitle is refused (SIDECAR_REFUSE). */
    @Volatile var refusal: String = CANNOT_BURN

    /** A start's terminal refusal instead of a plan. */
    @Volatile var terminal: String? = null

    /** expires_at of the next plans, in seconds from now. */
    @Volatile var expiresIn = 86_400L

    /** The next plans' URLs carry no `st` (header-authenticated media). */
    @Volatile var unsigned = false

    /** A start that names no subtitle gets Silo's default one burned in (subtitles off can't be said at a start). */
    @Volatile var burnInDefault = false

    /** TV 1.5.2: the codec of the sidecar (Silo's subtitle 0, Glacier's 5): a picture one for "hdmv_pgs_subtitle". */
    @Volatile var sidecarCodec = "subrip"

    /**
     * TV 1.5.2: what Silo does when the sidecar is asked for: [SIDECAR_FILE] plans it as a file (as for text),
     * [SIDECAR_BURN] burns it in, [SIDECAR_REFUSE] ends the start or replan with subtitle_burn_in_source_unsupported.
     */
    @Volatile var sidecarAnswer = SIDECAR_FILE

    /** TV 1.5.2: with [SIDECAR_REFUSE], the sidecar is Silo's own default: a start that names no subtitle is refused too. */
    @Volatile var sidecarIsDefault = false

    /** TV 1.5.2: the codec of the two subtitles inside the file (Glacier's 3 and 4). */
    @Volatile var embeddedCodec = "subrip"

    /** TV 1.5.2: the plan's mode word for a subtitle inside the file that shows, when not null (the live Silo: "render"). */
    @Volatile var embeddedMode: String? = null

    /** TV 1.5.2: the inventory's delivery word for the subtitles inside the file, when not null. */
    @Volatile var embeddedDelivery: String? = null

    /** TV 1.5.3: the codec of the second subtitle inside the file (Glacier's 4), when it differs from the first's. */
    @Volatile var secondEmbeddedCodec: String? = null

    /** TV 1.5.3: the inventory's source word for the two subtitles inside the file (a real Silo's is not known). */
    @Volatile var embeddedSource = "embedded"

    /** TV 1.5.3: the subtitle (Silo's combined ordinal) Silo shows by itself at a start that names none. */
    @Volatile var defaultSubtitle: Int? = null

    /**
     * TV 1.5.3: what Silo does with a picture subtitle once the request says the TV shows no picture subtitles by
     * itself (no delivery offers embedded_bitmap or sidecar_bitmap): [SIDECAR_FILE] plans as before (the offer is not
     * looked at), [SIDECAR_BURN] burns it in, [SIDECAR_REFUSE] ends the request with subtitle_burn_in_source_unsupported, [SIDECAR_OFF]
     * plans the title with no subtitle.
     */
    @Volatile var withoutBitmap = SIDECAR_FILE

    /** The review (1.1.1): the rung Silo names on a play at its own choice (`auto`), as a transcode of its own may. */
    @Volatile var autoRung: String? = null

    /** How long progress and the stop take to answer (ms), to have a sample in flight, or a stop still running. */
    @Volatile var progressDelayMs = 0L

    @Volatile var stopDelayMs = 0L

    /** When (System.nanoTime) the last stop was answered, and when each start arrived. */
    @Volatile var stopAnsweredAt = 0L
    val startsArrivedAt: MutableList<Long> = CopyOnWriteArrayList()

    /** Answers for the next requests of a route ("start", "progress", "stop", "replan"), one each, before the real one. */
    val failNext = ConcurrentHashMap<String, MutableList<FakeSilo.Answer>>()

    /** Progress answered 409 progress_conflict once more (a sample of another device took the sequence). */
    val conflicts = AtomicInteger()

    /** Watched marks asked for (`POST /watched/{id}`). */
    val watchedMarks = AtomicInteger()

    val installation = "inst-1"
    val fileId = "4242"

    private val json = Json { ignoreUnknownKeys = true }

    init {
        silo.fallback = ::route
    }

    fun ended(sessionId: String, answer: FakeSilo.Answer) {
        sessions.getValue(sessionId).ended = answer
    }

    fun failNext(route: String, vararg answers: FakeSilo.Answer) {
        failNext.getOrPut(route) { CopyOnWriteArrayList() }.addAll(answers)
    }

    private fun failed(route: String): FakeSilo.Answer? = failNext[route]?.let { list ->
        list.removeFirstOrNull()
    }

    private fun body(s: FakeSilo.Seen): JsonObject = json.parseToJsonElement(s.body.ifBlank { "{}" }).jsonObject

    private fun route(s: FakeSilo.Seen): FakeSilo.Answer? {
        val path = s.path
        return when {
            s.method == "GET" && path == "/api/v2/playback/capabilities" -> FakeSilo.Answer(
                200,
                """{"allowed":true,"state":"available","installation_id":"$installation","protocol_versions":[3],"features":["playback_plan_v3"],"deliveries":["original_http","server_remux_progressive","server_remux_hls","server_transcode_hls"],"revision":"r1"}""",
            )

            s.method == "GET" && path.endsWith("/trickplay") && path.startsWith("/api/v2/watch/") -> trickplayAnswer

            s.method == "GET" && path.startsWith(
                "/api/v2/watch/",
            ) -> FakeSilo.Answer(200, watch(path.removePrefix("/api/v2/watch/")))

            s.method == "POST" && path == "/api/v2/playback/start" -> failed("start") ?: start(body(s))

            s.method == "POST" && path.startsWith("/api/v2/watched/") -> {
                watchedMarks.incrementAndGet()
                failed("watched") ?: FakeSilo.Answer(204, "")
            }

            else -> {
                val m = Regex("/api/v2/playback/([^/]+)(/progress|/replan)?").matchEntire(path) ?: return null
                val play = sessions[m.groupValues[1]] ?: return FakeSilo.problem(404, "not_found")
                when {
                    s.method == "POST" && m.groupValues[2] == "/progress" -> failed(
                        "progress",
                    ) ?: progress(play, body(s))

                    s.method == "POST" && m.groupValues[2] == "/replan" -> failed("replan") ?: replan(play, body(s))

                    s.method == "DELETE" && m.groupValues[2].isEmpty() -> failed("stop") ?: stop(play, body(s))

                    else -> null
                }
            }
        }
    }

    private fun watch(contentId: String) =
        """{"content_id":"$contentId","type":"movie","title":"Film","versions":[{"file_id":"$fileId","resolution":"1080p","codec_video":"h264","codec_audio":"aac","hdr":false,"container":"mkv","file_size":1000000,"duration_seconds":600,"bitrate":4000,
        "video_tracks":[{"codec":"h264","profile":"High","width":1920,"height":1080,"bit_depth":8,"frame_rate":"23.976","video_range_type":"SDR"}],
        "audio_tracks":[{"codec":"aac","language":"eng","title":"English","channels":2,"default":true},{"codec":"ac3","language":"ger","title":"Deutsch","channels":6,"default":false}],
        "subtitle_tracks":[{"index":3,"codec":"subrip","language":"eng","title":"English","default":false,"forced":false,"hearing_impaired":false,"external":false},{"index":4,"codec":"subrip","language":"ger","title":"Deutsch","default":false,"forced":false,"hearing_impaired":false,"external":false},{"index":5,"codec":"$sidecarCodec","language":"spa","title":"Español","default":false,"forced":false,"hearing_impaired":false,"external":true}],
        $markers,"trickplay_available":${trickplayAnswer.status == 200}}]}"""

    private fun start(body: JsonObject): FakeSilo.Answer {
        startsArrivedAt += System.nanoTime()
        starts += body
        val installed = body["installation_id"]?.jsonPrimitive?.content == installation
        if (!installed) return FakeSilo.problem(409, "installation_changed")
        val attempt = body.getValue("playback_attempt_id").jsonPrimitive.content
        sessions.values.firstOrNull { it.attempt == attempt }?.let {
            return FakeSilo.Answer(
                201,
                decision(
                    it,
                    body["start_position"]?.jsonPrimitive?.content?.toDouble() ?: 0.0,
                    startTracks(body),
                    quality(body),
                    burnIn = burnInDefault,
                    noBitmap = noBitmap(body),
                ),
            )
        }
        val refusedBurn = withoutBitmap == SIDECAR_REFUSE && noBitmap(body) && picture(startTracks(body).second)
        (terminal ?: refusal.takeIf { refusesStart(tracksOf(body).second) || refusedBurn })?.let {
            return FakeSilo.Answer(
                201,
                """{"outcome":"adaptation_unavailable","protocol_version":3,"server_features":[],"terminal":{"reason":"$it","message":"no","retryable":false}}""",
            )
        }
        val play = Play(UUID.randomUUID().toString(), attempt, body)
        sessions[play.id] = play
        return FakeSilo.Answer(
            201,
            decision(
                play,
                body["start_position"]?.jsonPrimitive?.content?.toDouble() ?: 0.0,
                startTracks(body),
                quality(body),
                burnIn = burnInDefault,
                noBitmap = noBitmap(body),
            ),
        )
    }

    private fun refusesStart(subtitle: Int?) =
        sidecarAnswer == SIDECAR_REFUSE && (subtitle == 0 || (subtitle == null && sidecarIsDefault))

    private fun quality(body: JsonObject) = body["quality_preference"]?.jsonPrimitive?.content ?: "auto"

    private fun tracksOf(body: JsonObject): Pair<Int, Int?> =
        (body["audio_track_index"]?.jsonPrimitive?.int ?: 0) to body["subtitle_track_index"]?.jsonPrimitive?.int

    // a start that names no subtitle shows Silo's own default
    private fun startTracks(body: JsonObject): Pair<Int, Int?> =
        tracksOf(body).let { it.first to (it.second ?: defaultSubtitle) }

    // no delivery of the request's offer shows a picture subtitle on the TV itself
    private fun noBitmap(body: JsonObject): Boolean =
        body["client_playback_context"]?.jsonObject?.get("deliveries")?.jsonObject?.values.orEmpty().none { delivery ->
            val subtitles = delivery.jsonObject["subtitles"]?.jsonObject
            listOf("embedded_bitmap", "sidecar_bitmap").any { subtitles?.get(it)?.jsonPrimitive?.content == "true" }
        }

    private fun codecOf(subtitle: Int?): String? = when (subtitle) {
        null -> null
        0 -> sidecarCodec
        1 -> embeddedCodec
        else -> secondEmbeddedCodec ?: embeddedCodec
    }

    private fun picture(subtitle: Int?): Boolean = codecOf(subtitle) in setOf("hdmv_pgs_subtitle", "dvd_subtitle")

    private fun progress(play: Play, body: JsonObject): FakeSilo.Answer {
        if (progressDelayMs > 0) Thread.sleep(progressDelayMs)
        play.ended?.let { return it }
        if (play.stopped) return FakeSilo.problem(404, "not_found")
        play.samples += body
        if (conflicts.get() > 0) {
            conflicts.decrementAndGet()
            return FakeSilo.problem(409, "progress_conflict")
        }
        val sequence = body.getValue("sequence").jsonPrimitive.long
        val sample = body.toString()
        val accepted = """{"sequence":$sequence,"position":${body.getValue(
            "position",
        )},"is_paused":${body.getValue("is_paused")}}"""
        return when {
            sequence < play.lastSequence -> FakeSilo.Answer(
                200,
                """{"outcome":"stale_sample","accepted":{"sequence":${play.lastSequence},"position":0,"is_paused":false}}""",
            )

            sequence == play.lastSequence && sample != play.lastSample -> FakeSilo.problem(409, "progress_conflict")

            else -> {
                play.lastSequence = sequence
                play.lastSample = sample
                FakeSilo.Answer(200, """{"outcome":"applied","accepted":$accepted}""")
            }
        }
    }

    private fun stop(play: Play, body: JsonObject): FakeSilo.Answer {
        if (stopDelayMs > 0) Thread.sleep(stopDelayMs)
        play.stops += body
        play.stopped = true
        stopAnsweredAt = System.nanoTime()
        return FakeSilo.Answer(200, """{"outcome":"stopped","stop_id":${play.stops.first()["stop_id"]}}""")
    }

    private fun replan(play: Play, body: JsonObject): FakeSilo.Answer {
        play.ended?.let { return it }
        if (play.stopped) return FakeSilo.problem(404, "not_found")
        if (body["failed_plan_id"]?.jsonPrimitive?.content != play.planId) return FakeSilo.problem(409, "conflict")
        play.replans += body
        val selected = body["selected_tracks"]?.jsonObject
        val audio = selected?.get("audio")?.jsonObject?.get("index")?.jsonPrimitive?.int ?: 0
        val subtitle = selected?.get("subtitle")?.jsonObject?.get("index")?.jsonPrimitive?.int
        val seek = body["operation"]?.jsonPrimitive?.content == SiloReplans.SEEK
        val refusedBurn = withoutBitmap == SIDECAR_REFUSE && noBitmap(body) && picture(subtitle)
        val answer = if ((sidecarAnswer == SIDECAR_REFUSE && subtitle == 0) || refusedBurn) {
            """{"outcome":"adaptation_unavailable","protocol_version":3,"server_features":[],"terminal":{"reason":"$refusal","message":"no","retryable":false}}"""
        } else {
            decision(
                play,
                body.getValue("position_seconds").jsonPrimitive.content.toDouble(),
                audio to subtitle,
                quality(body),
                keepPlan = seek,
                noBitmap = noBitmap(body),
            )
        }
        return FakeSilo.Answer(200, answer)
    }

    private fun decision(
        play: Play,
        position: Double,
        tracks: Pair<Int, Int?>,
        quality: String,
        keepPlan: Boolean = false,
        burnIn: Boolean = false,
        noBitmap: Boolean = false,
    ): String {
        val named = if (quality == "auto") autoRung ?: quality else quality
        val rung = listOf("720p" to 2000, "480p" to 1000, "360p" to 600).firstOrNull { it.first == named }
        val delivery = if (rung != null) SiloDeliveries.TRANSCODE_HLS else delivery
        if (!keepPlan || play.planId.isEmpty()) play.planId = "plan:" + UUID.randomUUID()
        val st = "st" + UUID.randomUUID().toString().replace("-", "")
        val hls = delivery.endsWith("_hls")
        val url = if (hls) "/api/v2/playback/transcode/${play.id}/master.m3u8" else "/api/v2/stream/${play.id}"
        val query = if (unsigned) "" else "?st=$st"
        val seekable = delivery == SiloDeliveries.ORIGINAL || delivery == SiloDeliveries.REMUX_HLS
        val window = if (seekable) {
            ""
        } else {
            val from = position.coerceAtLeast(0.0)
            ""","seek_window_start_seconds":$from,"seek_window_end_seconds":${position + 300}"""
        }
        val offset = if (delivery == SiloDeliveries.REMUX_PROGRESSIVE) (position - 2).coerceAtLeast(0.0) else 0.0
        val expires = java.time.Instant.now().plusSeconds(expiresIn).toString()
        val embedded = delivery == SiloDeliveries.ORIGINAL || delivery == SiloDeliveries.REMUX_PROGRESSIVE
        val inside = embeddedDelivery ?: if (embedded) "embedded" else "sidecar"
        val inventory = listOf(
            // Silo's combined order: the sidecar first, then the embedded ones
            """{"track_id":"file:$fileId:subtitle:0","combined_index":0,"source":"external","codec":"$sidecarCodec","language":"spa","label":"Español","forced":false,"default":false,"hearing_impaired":false,"delivery":"sidecar","url":"/api/v2/stream/${play.id}/subtitles/0?file_id=$fileId&embedded_stream_index=0"}""",
            """{"track_id":"file:$fileId:subtitle:1","combined_index":1,"source":"$embeddedSource","codec":"$embeddedCodec","language":"eng","label":"English","forced":false,"default":false,"hearing_impaired":false,"delivery":"$inside","stream_index":3,"url":"/api/v2/stream/${play.id}/subtitles/1?file_id=$fileId&embedded_stream_index=1"}""",
            """{"track_id":"file:$fileId:subtitle:2","combined_index":2,"source":"$embeddedSource","codec":"${secondEmbeddedCodec ?: embeddedCodec}","language":"ger","label":"Deutsch","forced":false,"default":false,"hearing_impaired":false,"delivery":"$inside","stream_index":4,"url":"/api/v2/stream/${play.id}/subtitles/2?file_id=$fileId&embedded_stream_index=2"}""",
        )
        val asked = withoutBitmap == SIDECAR_BURN && noBitmap && picture(tracks.second)
        val burned = (burnIn && tracks.second == null) || (sidecarAnswer == SIDECAR_BURN && tracks.second == 0) || asked
        val off = withoutBitmap == SIDECAR_OFF && noBitmap && picture(tracks.second)
        val sub = (tracks.second ?: 0.takeIf { burned }).takeIf { !off }
        val subtitle = if (burned) {
            """{"mode":"burn_in","track_id":"file:$fileId:subtitle:$sub","inventory":[${inventory.joinToString(
                ",",
            )}]}"""
        } else if (sub == null) {
            """{"mode":"off","inventory":[${inventory.joinToString(",")}]}"""
        } else {
            """{"mode":"${if (embedded && sub > 0) embeddedMode ?: "embedded" else "sidecar"}","track_id":"file:$fileId:subtitle:$sub","inventory":[${inventory.joinToString(
                ",",
            )}]}"""
        }
        val selected = """{"audio":{"id":"file:$fileId:audio:${tracks.first}","index":${tracks.first}}""" +
            (sub?.let { ""","subtitle":{"id":"file:$fileId:subtitle:$it","index":$it}""" } ?: "") + "}"
        val transformations = when (delivery) {
            SiloDeliveries.ORIGINAL -> "[]"
            SiloDeliveries.TRANSCODE_HLS -> """[{"name":"video_to_h264","executor":"api","recipe_version":"1","validated_claims":[]},{"name":"audio_to_aac","executor":"api","recipe_version":"1","validated_claims":[]}]"""
            else -> """[{"name":"remux","executor":"api","recipe_version":"1","validated_claims":[]}]"""
        }
        val reason = mapOf(
            SiloDeliveries.ORIGINAL to "validated_original_playback",
            SiloDeliveries.REMUX_PROGRESSIVE to "container_remux",
            SiloDeliveries.REMUX_HLS to "container_remux",
            SiloDeliveries.TRANSCODE_HLS to if (rung != null) "quality_preference" else "codec_transcode",
        ).getValue(delivery)
        val active =
            rung?.let {
                ""","active_quality":"${it.first}","effective_recipe":{"video_codec":"h264","height":${it.first.removeSuffix(
                    "p",
                )},"bitrate_kbps":${it.second}}"""
            } ?: ""
        val plan = """{"protocol_version":3,"plan_id":"${play.planId}","plan_attempt_key":"v3:${UUID.randomUUID()}","session_id":"${play.id}","expires_at":"$expires","delivery":"$delivery",
            "stream":{"url":"$url$query","protocol":"${if (hls) "hls" else "http_progressive"}","container":"mkv","headers":{},"header_refresh":"none"},
            "timeline":{"source_start_seconds":$position,"stream_origin_seconds":0,"player_start_seconds":${position - offset},"timeline_offset_seconds":$offset,"can_seek_anywhere":$seekable,"seek_restoration":"player_position"$window},
            "selected_tracks":$selected,"subtitle":$subtitle,"transformations":$transformations,"applied_quirks":[],"runtime_corrections":[],"degradation_warnings":[],
            "available_qualities":[{"label":"720p","display_name":"720p","height":720,"bitrate_kbps":2000,"preserves_source":false},{"label":"480p","height":480,"bitrate_kbps":1000,"preserves_source":false},{"label":"360p","height":360,"bitrate_kbps":600,"preserves_source":false}],
            "decision_reason":"$reason","requested_media_file_id":"$fileId","effective_media_file_id":"$fileId",
            "source":{"media_file_id":"$fileId","duration_seconds":600,"container":"mkv","video_codec":"h264","width":1920,"height":1080,"bitrate_kbps":4000,"hdr10_plus":false,"dv_enhancement_layer":"none"},
            "subtitle_fidelity_policy":"allow_simplified_rendering"$active}"""
        return """{"outcome":"playable","protocol_version":3,"session_id":"${play.id}","server_features":[],"playback_plan":$plan}"""
    }

    companion object {
        const val SIDECAR_FILE = "file"
        const val SIDECAR_BURN = "burn"
        const val SIDECAR_REFUSE = "refuse"
        const val SIDECAR_OFF = "off"
        const val CANNOT_BURN = "subtitle_burn_in_source_unsupported"
    }
}
