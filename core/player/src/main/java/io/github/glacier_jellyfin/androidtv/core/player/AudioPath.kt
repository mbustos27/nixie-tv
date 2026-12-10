package io.github.glacier_jellyfin.androidtv.core.player

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util

/**
 * The audio of a title as the player needs to know it to keep one output path across the streams of the title. [codec] and
 * [profile] are the file's chosen audio track as the server names them. [decoded] is known once the title has played its file
 * (or was predicted): true when the file's sound is decoded on this device and leaves as PCM; null while it is not known.
 *
 * Only given for a title that may alternate between the file and a transcode (see [AudioPath.decodeOtherStreams]).
 */
data class TitleAudio(
    val codec: String?,
    val profile: String?,
    val decoded: Boolean? = null,
    /** Nixie (TV 1.2): the chosen track's channels as the server counts them; null when it does not say. */
    val channels: Int? = null,
)

/**
 * The receiver decodes a bitstream (AC-3 from a transcode) with its own gain and in its own mixer, while the PCM that the
 * device decodes goes through the device's mixer; the same title is then noticeably louder or softer after a switch, and the
 * HDMI format flips with every one (some receivers mute for a moment on that). So within a title the sound of every stream
 * leaves the same way: if the file's sound is decoded here, the compressed sound of a transcode is decoded here too, which
 * loses nothing because the receiver would decode the same data.
 */
@UnstableApi
internal object AudioPath {

    /** The formats a sink may pass on as a bitstream; everything else is decoded to PCM in any case. */
    val COMPRESSED = setOf(
        MimeTypes.AUDIO_AC3,
        MimeTypes.AUDIO_E_AC3,
        MimeTypes.AUDIO_E_AC3_JOC,
        MimeTypes.AUDIO_AC4,
        MimeTypes.AUDIO_TRUEHD,
        MimeTypes.AUDIO_DTS,
        MimeTypes.AUDIO_DTS_HD,
        MimeTypes.AUDIO_DTS_EXPRESS,
    )

    /** Formats that Glacier packs as IEC 61937 itself when [PlaybackSetup.iec61937] is on. */
    private val PACKED = setOf(MimeTypes.AUDIO_TRUEHD, MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD)

    /**
     * Whether the sound of other streams of the title is decoded here: only for a title that [alternates] (the file and a
     * transcode take turns, never music or Live TV) and whose file's sound is [fileDecoded] on this device. A bitstream file
     * leaves things as they are (the transcode's sound may pass through, too); an unknown way leaves them as they are.
     *
     * Nixie (TV 1.2, the TV 1.1.1 sound review's Minor 2): nor where decoding would lose channels ([losesChannels]): the
     * receiver takes the transcode's E-AC-3 with all of them, decoded here it would be mixed down to what HDMI takes.
     */
    fun decodeOtherStreams(
        alternates: Boolean,
        fileDecoded: Boolean?,
        sourceChannels: Int? = null,
        hdmiPcmChannels: Int? = null,
    ): Boolean = alternates && fileDecoded == true && !losesChannels(sourceChannels, hdmiPcmChannels)

    /**
     * Nixie (TV 1.2): whether the HDMI device takes fewer PCM channels ([hdmiPcmChannels]) than the compressed sound of a
     * later stream carries: the title's [sourceChannels], at most [BITSTREAM_CHANNELS] in the E-AC-3 or AC-3 a server
     * makes. Unknown on either side: false, as before.
     */
    fun losesChannels(sourceChannels: Int?, hdmiPcmChannels: Int?): Boolean {
        val source = sourceChannels?.takeIf { it > 0 } ?: return false
        val hdmi = hdmiPcmChannels?.takeIf { it > 0 } ?: return false
        return hdmi < minOf(source, BITSTREAM_CHANNELS)
    }

    /** Nixie (TV 1.2): the most channels of the E-AC-3 or AC-3 a server's FFmpeg encodes (5.1). */
    const val BITSTREAM_CHANNELS = 6

    /**
     * Whether a platform decoder may take [mime]. While [decodeCompressed] is set, compressed sound that FFmpeg
     * ([ffmpegDecodes]) can decode is left to FFmpeg: it keeps all the channels and applies no processing of its own, like
     * the file's PCM path, while a platform decoder (e.g. OMX.dolby.ac3.decoder) would downmix to stereo on its own terms.
     */
    fun platformMayDecode(
        mime: String?,
        decodeCompressed: Boolean,
        ffmpegDecodes: Boolean,
    ): Boolean = when {
        mime == null || mime !in COMPRESSED || !ffmpegDecodes -> true

        // Nixie (TV 1.1.1, the no-sound report's cause 4): DTS always to FFmpeg where it decodes it. Boxes declare a
        // platform DTS decoder that is only a stub (the onn 4K Plus: a 22 KB library), which may play silence.
        // Nixie (TV 1.2.0): also at the first selection, where the onn's c2.amlogic.audio.decoder.dtshd put out 2 of a
        // DTS-HD 5.1 track's 6 channels; Media3 asks through FfmpegFirstSelector at every selection.
        mime in FFMPEG_FIRST -> false

        else -> !decodeCompressed
    }

    /** Nixie (TV 1.1.1): the formats FFmpeg decodes ahead of a platform decoder, see [platformMayDecode]. */
    private val FFMPEG_FIRST = setOf(MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS)

    /** What the audio track reports: any linear PCM is decoded sound, a compressed encoding is a bitstream. */
    fun isDecoded(encoding: Int): Boolean = Util.isEncodingLinearPcm(encoding)

    /** The MIME type of the file's audio from the server's codec name and profile, null when unknown. */
    fun mimeOf(codec: String?, profile: String?): String? = when (codec?.lowercase()) {
        null, "" -> null

        "ac3" -> MimeTypes.AUDIO_AC3

        "eac3" -> if (profile?.contains("atmos", ignoreCase = true) == true) {
            MimeTypes.AUDIO_E_AC3_JOC
        } else {
            MimeTypes.AUDIO_E_AC3
        }

        "truehd" -> MimeTypes.AUDIO_TRUEHD

        "ac4" -> MimeTypes.AUDIO_AC4

        "dts", "dca" -> if (profile?.contains("DTS-HD", ignoreCase = true) == true) {
            MimeTypes.AUDIO_DTS_HD
        } else {
            MimeTypes.AUDIO_DTS
        }

        // AAC, FLAC, PCM and the rest are never passed through: they are always decoded here.
        else -> MimeTypes.AUDIO_RAW
    }

    /**
     * Predicts from the file's audio ([mime], see [mimeOf]) whether it is decoded on this device, for a title that starts as a
     * transcode and so has not played its file yet. [passthrough]: the sink's output takes [mime] as it is; [iec61937]: Glacier
     * packs TrueHD and DTS for HDMI itself. Null when the file's audio is not known.
     */
    fun predictDecoded(
        mime: String?,
        passthrough: Boolean,
        iec61937: Boolean,
    ): Boolean? = when {
        mime == null -> null
        mime !in COMPRESSED -> true
        iec61937 && mime in PACKED -> false
        else -> !passthrough
    }

    /** Nixie (TV 1.1.1): the bitstream Glacier would pack for [mime] (Media3 sends plain DTS as DTS-HD too), else null. */
    fun packedEncoding(mime: String?): Int? = when (mime) {
        MimeTypes.AUDIO_TRUEHD -> C.ENCODING_DOLBY_TRUEHD
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD -> C.ENCODING_DTS_HD
        else -> null
    }

    /**
     * Nixie (TV 1.1.1, the no-sound report's cause 3): whether an audio output whose input is [inputMime] is the chosen
     * track's ([chosen]), so that it tells how the file's sound leaves the device. Media3 may first play the file's default
     * track (a stereo AAC, a commentary) before the app's choice is applied; that output said "decoded", and every later
     * E-AC-3 track of the title was decoded to PCM. Judged by the kind of sound: the E-AC-3 and the DTS families each take
     * one way. Unknown on either side: the output counts, as before.
     */
    fun isChosenTrack(chosen: TitleAudio, inputMime: String?): Boolean {
        val chosenMime = mimeOf(chosen.codec, chosen.profile) ?: return true
        if (inputMime == null) return true
        return family(chosenMime) == family(inputMime)
    }

    /**
     * Nixie (TV 1.1.1): what an audio output (its [encoding], for the input [inputMime]) tells of the file's sound of a title
     * whose first stream is the file: decoded (true) or a bitstream (false); null when it tells nothing, because the title's
     * way is [known] already, it does not start as the file, or the output is not the chosen track's ([isChosenTrack]).
     */
    fun fileDecodedFrom(
        chosen: TitleAudio?,
        startsAsFile: Boolean,
        known: Boolean?,
        inputMime: String?,
        encoding: Int,
    ): Boolean? = when {
        chosen == null || !startsAsFile || known != null -> null
        !isChosenTrack(chosen, inputMime) -> null
        else -> isDecoded(encoding)
    }

    private fun family(mime: String): String = when (mime) {
        MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> MimeTypes.AUDIO_E_AC3
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> MimeTypes.AUDIO_DTS
        in COMPRESSED -> mime
        else -> MimeTypes.AUDIO_RAW
    }

    /** Nixie (TV 1.1.1): a sound format's name for the log, "E-AC-3", "TrueHD", "AAC". */
    fun codecName(mime: String?): String =
        if (mime == null) "unknown sound" else CODEC_NAMES[mime] ?: mime.removePrefix("audio/")

    private val CODEC_NAMES = mapOf(
        MimeTypes.AUDIO_AC3 to "AC-3",
        MimeTypes.AUDIO_E_AC3 to "E-AC-3",
        MimeTypes.AUDIO_E_AC3_JOC to "E-AC-3 JOC",
        MimeTypes.AUDIO_AC4 to "AC-4",
        MimeTypes.AUDIO_TRUEHD to "TrueHD",
        MimeTypes.AUDIO_DTS to "DTS",
        MimeTypes.AUDIO_DTS_HD to "DTS-HD",
        MimeTypes.AUDIO_DTS_EXPRESS to "DTS Express",
        MimeTypes.AUDIO_AAC to "AAC",
        MimeTypes.AUDIO_RAW to "PCM",
        MimeTypes.AUDIO_FLAC to "FLAC",
        MimeTypes.AUDIO_OPUS to "Opus",
        MimeTypes.AUDIO_MPEG to "MP3",
        MimeTypes.AUDIO_VORBIS to "Vorbis",
    )

    /**
     * Nixie (TV 1.1.1, the owner's "TV sometimes has no audio"): one log line with the play's whole audio path, so the next
     * report is decided by one log: the input ([inputMime], [inputChannels]), the way it takes (passed through, packed here as
     * IEC 61937, or decoded by FFmpeg or a platform [decoder]), what leaves ([encoding], [channels]), what the HDMI device
     * lists ([hdmi]) and how old the app's reading of the device's capabilities is ([capabilitiesAgeMs], null if unknown).
     */
    @Suppress("LongParameterList") // one line of everything a report needs
    fun line(
        inputMime: String?,
        inputChannels: Int,
        decoder: String?,
        packed: Boolean,
        encoding: Int,
        channels: Int,
        hdmi: HdmiSink,
        capabilitiesAgeMs: Long?,
    ): String {
        val route = when {
            !isDecoded(encoding) -> if (packed) "IEC 61937" else "passthrough"

            inputMime == MimeTypes.AUDIO_RAW -> "PCM as it is"

            decoder == null -> "decoder not known"

            // Nixie (TV 1.2.0): FFmpeg's decoder by its name too ("ffmpegLavc62.28.103-dca"), as a platform one is.
            decoder.startsWith("ffmpeg", ignoreCase = true) -> "ffmpeg $decoder"

            else -> "platform $decoder"
        }
        val age = capabilitiesAgeMs?.let { "capabilities read ${age(it)} ago" } ?: "capabilities read: not known"
        return "Audio path: ${codecName(inputMime)} $inputChannels ch -> $route -> " +
            "${GlacierPlayback.encodingName(encoding)} $channels ch; ${hdmi.describe()}; $age"
    }

    private fun age(ms: Long): String = when {
        ms < MINUTE_MS -> "${ms / SECOND_MS} s"
        ms < HOUR_MS -> "${ms / MINUTE_MS} min"
        ms < DAY_MS -> "${ms / HOUR_MS} h ${ms % HOUR_MS / MINUTE_MS} min"
        else -> "${ms / DAY_MS} d ${ms % DAY_MS / HOUR_MS} h"
    }

    private const val SECOND_MS = 1_000L
    private const val MINUTE_MS = 60 * SECOND_MS
    private const val HOUR_MS = 60 * MINUTE_MS
    private const val DAY_MS = 24 * HOUR_MS
}
