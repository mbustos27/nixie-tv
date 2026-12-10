// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.glacier_jellyfin.androidtv.core.player

import android.content.Context
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.MediaCodecInfoBuilder

/**
 * Nixie (TV 1.2.0, the owner's DTS title that started in stereo): Media3's own track selection over the MediaCodec renderer
 * (with [FfmpegFirstSelector], as the player builds it) and the FFmpeg renderer after it. On the onn 4K Plus a DTS-HD 5.1
 * track chosen at the start went to `c2.amlogic.audio.decoder.dtshd` (2 channels out); only a track switch gave it to
 * FFmpeg (6 channels out). The first selection is the one before anything about the title is known: compressed sound is
 * not decoded here yet ([GuardedAudioSink.decodeCompressed] false).
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DtsFirstSelectionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** The box's hardware decoder [name] for [mime], as Amlogic lists it. */
    private fun boxDecoder(name: String, mime: String): MediaCodecInfo {
        val capabilities = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
            .setMediaFormat(MediaFormat().apply { setString(MediaFormat.KEY_MIME, mime) })
            .setProfileLevels(arrayOf())
            .setIsEncoder(false)
            .build()
        return MediaCodecInfo.newInstance(
            name,
            mime,
            mime,
            capabilities,
            true, // hardwareAccelerated
            false, // softwareOnly
            true, // vendor
            false, // forceDisableAdaptive
            false, // forceSecure
        )
    }

    /** The onn 4K Plus's platform audio decoders (MediaCodecSelector.DEFAULT on the box). */
    private val box = MediaCodecSelector { mime, _, _ ->
        when (mime) {
            MimeTypes.AUDIO_DTS_HD -> listOf(boxDecoder("c2.amlogic.audio.decoder.dtshd", mime))
            MimeTypes.AUDIO_DTS -> listOf(boxDecoder("c2.amlogic.audio.decoder.dts", mime))
            MimeTypes.AUDIO_AC3 -> listOf(boxDecoder("c2.amlogic.audio.decoder.ac3", mime))
            MimeTypes.AUDIO_E_AC3 -> listOf(boxDecoder("c2.amlogic.audio.decoder.eac3", mime))
            MimeTypes.AUDIO_TRUEHD -> listOf(boxDecoder("c2.amlogic.audio.decoder.truehd", mime))
            else -> emptyList()
        }
    }

    /** What the release's FFmpeg decodes (dca, ac3, eac3, truehd). */
    private val ffmpegFormats = setOf(
        MimeTypes.AUDIO_DTS,
        MimeTypes.AUDIO_DTS_HD,
        MimeTypes.AUDIO_AC3,
        MimeTypes.AUDIO_E_AC3,
        MimeTypes.AUDIO_TRUEHD,
    )

    /**
     * The FFmpeg renderer's answer on the box, where its native part is loaded: FfmpegAudioRenderer handles a format
     * FFmpeg decodes when the output takes PCM. (Its real class answers "unsupported type" on the JVM, where the
     * library is never loaded.)
     */
    private val ffmpegRenderer = object : RendererCapabilities {
        override fun getName() = "FfmpegAudioRenderer"

        override fun getTrackType() = C.TRACK_TYPE_AUDIO

        override fun supportsFormat(format: Format): Int = RendererCapabilities.create(
            if (format.sampleMimeType in ffmpegFormats) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_SUBTYPE,
        )

        override fun supportsMixedMimeTypeAdaptation() = RendererCapabilities.ADAPTIVE_NOT_SEAMLESS
    }

    /** The output of a box whose HDMI device takes no DTS: PCM only, so a DTS track needs a decoder. */
    private fun sink(decodeCompressed: Boolean) =
        GuardedAudioSink(DefaultAudioSink.Builder(context).build(), onStall = {}).also {
            it.decodeCompressed = decodeCompressed
        }

    private fun track(mime: String, channels: Int = 6) = Format.Builder()
        .setId("1")
        .setSampleMimeType(mime)
        .setChannelCount(channels)
        .setSampleRate(48_000)
        .build()

    private enum class Way { Platform, Ffmpeg }

    /**
     * Which renderer Media3's track selector gives [format]: the MediaCodec renderer (index 0, the platform's decoders
     * through [FfmpegFirstSelector]) or the FFmpeg renderer after it (index 1), as `EXTENSION_RENDERER_MODE_ON` orders them.
     */
    private fun firstSelection(
        format: Format,
        decodeCompressed: Boolean = false,
        ffmpegDecodes: Boolean = true,
    ): Way {
        val selector = FfmpegFirstSelector(
            decodeCompressed = { decodeCompressed },
            ffmpegDecodes = { ffmpegDecodes && it in ffmpegFormats },
            platform = box,
        )
        val mediaCodec = MediaCodecAudioRenderer(context, selector, null, null, sink(decodeCompressed))
        val meter = DefaultBandwidthMeter.Builder(context).build()
        val tracks = DefaultTrackSelector(context).apply { init({}, meter) }
        val result = tracks.selectTracks(
            arrayOf(mediaCodec.capabilities, ffmpegRenderer),
            TrackGroupArray(TrackGroup(format)),
            MediaSource.MediaPeriodId(Any()),
            Timeline.EMPTY,
        )
        val platform = result.selections[0]
        val ffmpeg = result.selections[1]
        return when {
            platform != null && ffmpeg == null -> Way.Platform
            ffmpeg != null && platform == null -> Way.Ffmpeg
            else -> throw AssertionError("selected by neither or both: $platform, $ffmpeg")
        }
    }

    @Test
    fun `a DTS-HD 6-channel track at the first selection goes to FFmpeg, not the box's DTS decoder`() {
        val dtsHd = track(MimeTypes.AUDIO_DTS_HD)
        // The box's DTS-HD decoder takes the track by itself (a build without FFmpeg): the decoder is real here.
        assertEquals("without FFmpeg", Way.Platform, firstSelection(dtsHd, ffmpegDecodes = false))
        assertEquals(Way.Ffmpeg, firstSelection(dtsHd))
        assertEquals(
            "the MediaCodec renderer finds no decoder for it",
            C.FORMAT_UNSUPPORTED_SUBTYPE,
            RendererCapabilities.getFormatSupport(
                MediaCodecAudioRenderer(
                    context,
                    FfmpegFirstSelector({ false }, { it in ffmpegFormats }, box),
                    null,
                    null,
                    sink(false),
                ).capabilities.supportsFormat(dtsHd),
            ),
        )
    }

    @Test
    fun `plain DTS at the first selection and DTS after a switch go to FFmpeg too`() {
        assertEquals(Way.Platform, firstSelection(track(MimeTypes.AUDIO_DTS), ffmpegDecodes = false))
        assertEquals(Way.Ffmpeg, firstSelection(track(MimeTypes.AUDIO_DTS)))
        assertEquals(Way.Ffmpeg, firstSelection(track(MimeTypes.AUDIO_DTS, channels = 2)))
        // A switch while the title's sound is decoded here: the same way as at the start.
        assertEquals(Way.Ffmpeg, firstSelection(track(MimeTypes.AUDIO_DTS_HD), decodeCompressed = true))
    }

    @Test
    fun `AC-3, E-AC-3 and TrueHD keep TV 1-1-1's way, the platform at the start and FFmpeg while decoded here`() {
        for (mime in listOf(MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_TRUEHD)) {
            assertEquals(mime, Way.Platform, firstSelection(track(mime)))
            assertEquals("$mime while decoded here", Way.Ffmpeg, firstSelection(track(mime), decodeCompressed = true))
        }
    }

    @Test
    fun `the selector hands the platform's list through for sound it leaves alone`() {
        val selector = FfmpegFirstSelector({ false }, { it in ffmpegFormats }, box)
        assertEquals(
            listOf("c2.amlogic.audio.decoder.eac3"),
            selector.getDecoderInfos(MimeTypes.AUDIO_E_AC3, false, false).map { it.name },
        )
        assertEquals(emptyList<MediaCodecInfo>(), selector.getDecoderInfos(MimeTypes.AUDIO_DTS_HD, false, false))
        assertNotNull(selector.getDecoderInfos(MimeTypes.AUDIO_AAC, false, false))
        assertNull(
            "an unknown video type asks nothing of FFmpeg",
            FfmpegFirstSelector({ false }, { error("asked for $it") }, box)
                .getDecoderInfos(MimeTypes.VIDEO_H264, false, false)
                .firstOrNull(),
        )
    }
}
