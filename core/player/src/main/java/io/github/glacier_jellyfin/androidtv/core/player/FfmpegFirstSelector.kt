// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.glacier_jellyfin.androidtv.core.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/**
 * Nixie (TV 1.2.0, the owner's DTS title that started in stereo): the platform decoders Media3 may use for a MIME type,
 * by [AudioPath.platformMayDecode]. Media3 asks at every track selection, the first one at the start included, so a track
 * takes the same decoder whether it was chosen at the start or by a switch.
 *
 * Why DTS leaves the platform's decoders out wherever FFmpeg decodes it:
 * - On the onn 4K Plus (Amlogic), a DTS-HD 5.1 track chosen at the start went to `c2.amlogic.audio.decoder.dtshd`, which
 *   puts out only 2 channels. After a track switch FFmpeg took the same track and put out all 6, the sound the owner's
 *   system plays as surround (Nixie for TV 1.1.0's log, 2026-12-09).
 * - Other boxes list a DTS decoder that is only a stub and plays silence (TV 1.1.1).
 * - FFmpeg decodes every DTS channel and adds no processing of its own.
 *
 * So the MediaCodec renderer finds no decoder for DTS, reports the track as unsupported, and the FFmpeg renderer after it
 * takes the track. The renderers keep their order (`EXTENSION_RENDERER_MODE_ON`): FFmpeg first
 * (`EXTENSION_RENDERER_MODE_PREFER`) would also take AC-3, E-AC-3 and TrueHD from passthrough and from the platform,
 * which TV 1.1.1's audio fix set. A DTS track the output takes as it is (a receiver that lists DTS) asks for no decoder,
 * so it still leaves as a bitstream. Without FFmpeg (a build without its native part) the platform's decoders stay.
 */
@OptIn(UnstableApi::class)
internal class FfmpegFirstSelector(
    /** Whether compressed sound is decoded here for the title just now ([GuardedAudioSink.decodeCompressed]). */
    private val decodeCompressed: () -> Boolean,
    /** Whether the bundled FFmpeg decodes a compressed MIME type; asked only for [AudioPath.COMPRESSED] types. */
    private val ffmpegDecodes: (String) -> Boolean = ::ffmpegDecodes,
    private val platform: MediaCodecSelector = MediaCodecSelector.DEFAULT,
) : MediaCodecSelector {

    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean,
    ): List<MediaCodecInfo> {
        val ffmpeg = mimeType in AudioPath.COMPRESSED && ffmpegDecodes(mimeType)
        return if (AudioPath.platformMayDecode(mimeType, decodeCompressed(), ffmpeg)) {
            platform.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        } else {
            emptyList()
        }
    }

    companion object {
        /** The bundled FFmpeg decodes [mime]: its native part is in the build and was built with the decoder. */
        fun ffmpegDecodes(mime: String): Boolean = FfmpegLibrary.isAvailable() && FfmpegLibrary.supportsFormat(mime)
    }
}
