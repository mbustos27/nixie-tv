// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MagicNumber")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.DeviceCapabilities
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.HdrType
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.SubtitleBurnIn
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.VideoCodecSupport
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * TV 1.1 (D): what this TV says it can play, in protocol v3's words: [capabilities] (ClientCodecCapabilitiesV3),
 * [context] (ClientPlaybackContextV3 with its three delivery classes), the [features] Nixie keeps its promises for, and
 * the bandwidth cap. Sent unchanged with a session's replans (but a seek's, which takes no new evidence).
 */
class SiloPlayOffer(
    val capabilities: JsonObject,
    val context: JsonObject,
    val features: List<String>,
    /** The viewer's "Maximum bitrate" (and a stall's budget), in kbit/s; null for none. */
    val bandwidthCapKbps: Long?,
) {
    override fun toString(): String = "SiloPlayOffer(cap: $bandwidthCapKbps kbit/s)"
}

/**
 * TV 1.1 (D): the TV's device profile in protocol v3's terms. It is made from what the device profiles are made from
 * ([DeviceCapabilities], after the playback settings narrowed it: Glacier's `forSettings`) and the subtitle and bitrate
 * settings, once per start. The translation is lossy, and these are the losses:
 * 1. **Evidence is `declared`** for video and audio. The detector knows which codecs decode, not a validated test of each
 *    profile and level, so Silo matches the flat codec lists. No `exact` claim, so no validated audio passthrough:
 *    `audio_passthrough_codecs` stays empty, and a bitstream the receiver takes is listed among the decoded codecs (as
 *    the Jellyfin profile's direct-play list has it).
 * 2. **Codec limits kept:** each codec's width and height ceiling and its bit depths (`video_decode`), `max_resolution`,
 *    the HDR formats and Dolby Vision profiles the decoder and the display share, the most audio channels (each
 *    delivery's `max_channels`). **Dropped:** codec levels and profiles (H.264 High 10, HEVC Main 10 as such), frame
 *    rates, the server's TrueHD/DTS-HD conversion for E-AC-3 output (only a TrueHD that must convert leaves the lists;
 *    DTS-HD has no place), the HLS segment container (Silo picks fMP4 or TS) and its segment length.
 * 3. **Subtitles become six switches** per delivery. The "burn in" setting decides them: Auto keeps embedded text and
 *    pictures and styled ASS; picture formats are burned in from PictureFormats on, styled ASS from ComplexFormats on,
 *    everything at Always. Sidecar pictures are never claimed (Media3 renders them only inside the container).
 * 4. **Transcoding:** the `hls` class carries HEVC when the device decodes it, then H.264; audio the receiver's E-AC-3 or
 *    AC-3 bitstream first, then AAC. Its container is `"hls"`, as Silo's web player says it (Silo refuses HLS otherwise).
 * 5. **Bitrate:** the "Maximum bitrate" setting (and a stall's lowered budget) is `bandwidth_cap_kbps`; "Auto" sends
 *    none. Glacier's tier ladder doesn't carry over: a lower quality is one of the plan's rungs, by a replan.
 * 6. **Signed URLs only:** every delivery asks `auth_header_refresh: false`, so media is authorised by the URL's `st`,
 *    never by the session's token.
 */
object SiloPlayOffers {
    /** The client features Nixie keeps the promises of (v3 §2.1), as desktop 1.11 sends them. */
    val FEATURES = listOf(
        "playback_plan_v3",
        "neutral_playback_v3_contract_v1",
        "seek_reanchor_v1",
        "direct_stream_resume_v1",
        "plan_source_duration_v1",
        "plan_active_quality_v1",
        "paused_timeout_v1",
    )

    /** Containers Media3 extracts itself (Glacier's direct-play list). */
    val CONTAINERS = listOf(
        "mkv", "webm", "mp4", "m4v", "mov", "ts", "mpegts", "m2ts", "avi", "flv", "ogg", "ogv", "mpg", "mpeg", "vob",
    )

    /** The progressive class: Silo remuxes into MP4 or Matroska. */
    val PROGRESSIVE = listOf("mp4", "mkv", "webm")

    /** The receiver's bitstreams a transcode may carry, before AAC. */
    private val BITSTREAMS = listOf("eac3", "ac3")

    /** The original file: the TV's player selects its audio track itself (TrackControl). */
    const val CLIENT_AUDIO = "client_selected_audio_track_v1"

    @Suppress("LongMethod") // the contract's objects, written out as the OpenAPI names them
    fun of(
        device: DeviceCapabilities,
        burnIn: SubtitleBurnIn,
        capBps: Int?,
        appVersion: String,
        osVersion: String?,
    ): SiloPlayOffer {
        val video = videoCodecs(device)
        val audio = device.audioCodecs.filter { !(device.convertTrueHd && it == "truehd") }.sorted()
        val hdr = hdrDetails(device)
        val capabilities = buildJsonObject {
            put("video_evidence", "declared")
            put("audio_evidence", "declared")
            put("codecs_video", strings(video))
            put("codecs_video_hardware", JsonArray(emptyList()))
            put("codecs_audio", strings(audio))
            put("containers", strings(CONTAINERS))
            put("hdr", device.hdr.isNotEmpty())
            put("hdr_details", hdr)
            maxResolution(device)?.let { put("max_resolution", it) }
            put("video_decode", JsonArray(decodeBounds(device)))
        }
        val hlsAudio = BITSTREAMS.filter { it in device.passthroughAudio && it in device.audioCodecs } + "aac"
        val hlsVideo = listOfNotNull("hevc".takeIf { device.hevc != null }, "h264")
        val context = buildJsonObject {
            put("protocol_version", SiloStartBody.PROTOCOL)
            put("form_factor", "tv")
            put("app_version", appVersion.ifBlank { "0" })
            put(
                "device",
                buildJsonObject {
                    put("platform", "android")
                    osVersion?.takeIf { it.isNotBlank() }?.let { put("os_version", it) }
                    put("platform_details", buildJsonObject { put("player", "exoplayer") })
                },
            )
            put("output", buildJsonObject { put("hdr_details", hdr) })
            put(
                "deliveries",
                buildJsonObject {
                    put(
                        "original_http",
                        delivery(
                            CONTAINERS,
                            video,
                            audio,
                            subtitles(burnIn, embedded = true, fonts = true),
                            hdr,
                            device,
                            CLIENT_AUDIO,
                        ),
                    )
                    put(
                        "progressive",
                        delivery(
                            PROGRESSIVE,
                            video,
                            audio,
                            subtitles(burnIn, embedded = true, fonts = false),
                            hdr,
                            device,
                        ),
                    )
                    put(
                        "hls",
                        delivery(
                            listOf("hls"),
                            hlsVideo,
                            hlsAudio,
                            subtitles(burnIn, embedded = false, fonts = false),
                            hdr,
                            device,
                        ),
                    )
                },
            )
        }
        return SiloPlayOffer(capabilities, context, FEATURES, capBps?.let { (it / 1000L).coerceAtLeast(1) })
    }

    /** The offer with another bandwidth cap (a stall's lowered budget, the setting changed). */
    fun SiloPlayOffer.capped(kbps: Long?): SiloPlayOffer = SiloPlayOffer(capabilities, context, features, kbps)

    private fun videoCodecs(device: DeviceCapabilities): List<String> = buildList {
        if (device.h264 != null) add("h264")
        if (device.hevc != null) add("hevc")
        if (device.av1 != null) add("av1")
        if (device.vp9 != null) add("vp9")
        addAll(device.otherVideoCodecs.filter { it !in this })
    }

    private fun bounded(device: DeviceCapabilities): List<Pair<String, VideoCodecSupport>> = listOfNotNull(
        device.h264?.let { "h264" to it },
        device.hevc?.let { "hevc" to it },
        device.av1?.let { "av1" to it },
        device.vp9?.let { "vp9" to it },
    )

    private fun decodeBounds(device: DeviceCapabilities) = bounded(device).map { (codec, support) ->
        buildJsonObject {
            put("codec", codec)
            put("hardware", false)
            put("max_width", support.maxWidth)
            put("max_height", support.maxHeight)
            put("bit_depths", JsonArray(listOfNotNull(8, 10.takeIf { support.tenBit }).map(::JsonPrimitive)))
        }
    }

    private fun maxResolution(device: DeviceCapabilities): String? {
        val height = bounded(device).maxOfOrNull { it.second.maxHeight } ?: return null
        return when {
            height <= 480 -> "480p"
            height <= 720 -> "720p"
            height <= 1080 -> "1080p"
            height <= 2160 -> "2160p"
            else -> "4320p"
        }
    }

    /** The HDR formats the decoder and the display share; Dolby Vision profiles 5, 7 and 8 as the decoder takes them. */
    private fun hdrDetails(device: DeviceCapabilities): JsonObject {
        val dolbyVision = if (HdrType.DolbyVision in device.hdr) {
            buildList {
                if (device.dolbyVisionProfiles?.contains(5) != false) add(5)
                if (device.decodesDolbyVisionProfile7) add(7)
                if (device.decodesDolbyVisionProfile8) add(8)
            }
        } else {
            emptyList()
        }
        return buildJsonObject {
            put("hdr10", HdrType.Hdr10 in device.hdr)
            put("hdr10_plus", HdrType.Hdr10Plus in device.hdr)
            put("hlg", HdrType.Hlg in device.hdr)
            put("dolby_vision_profiles", JsonArray(dolbyVision.map(::JsonPrimitive)))
        }
    }

    // the six switches of a delivery, as the burn-in setting leaves them
    private fun subtitles(
        burnIn: SubtitleBurnIn,
        embedded: Boolean,
        fonts: Boolean,
    ): JsonObject {
        val text = burnIn != SubtitleBurnIn.Always
        val styled = burnIn == SubtitleBurnIn.Auto || burnIn == SubtitleBurnIn.PictureFormats
        val pictures = burnIn == SubtitleBurnIn.Auto
        return buildJsonObject {
            put("embedded_text", embedded && text)
            put("sidecar_text", text)
            put("ass_styling", styled)
            put("embedded_bitmap", embedded && pictures)
            put("sidecar_bitmap", false)
            put("font_attachments", fonts && styled)
        }
    }

    @Suppress("LongParameterList")
    private fun delivery(
        containers: List<String>,
        video: List<String>,
        audio: List<String>,
        subtitles: JsonObject,
        hdr: JsonObject,
        device: DeviceCapabilities,
        vararg claims: String,
    ) = buildJsonObject {
        put("enabled", true)
        put("supported_on_device", true)
        put("containers", strings(containers))
        put("video_codecs", strings(video))
        put("audio_decode_codecs", strings(audio))
        put("audio_passthrough_codecs", JsonArray(emptyList()))
        put("max_channels", device.maxAudioChannels)
        put("hdr_details", hdr)
        put("subtitles", subtitles)
        put("features", JsonArray(emptyList()))
        put("auth_header_refresh", false) // S0's rule: media by the URL's st, never by the session's token
        put("validated_claims", strings(claims.toList()))
        put("transformations", JsonArray(emptyList()))
    }

    private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))
}
