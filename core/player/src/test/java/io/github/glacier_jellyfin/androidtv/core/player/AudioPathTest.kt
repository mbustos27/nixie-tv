package io.github.glacier_jellyfin.androidtv.core.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AudioPathTest {

    @Test
    fun `leaves compressed sound to FFmpeg only while it is decoded here and FFmpeg can`() {
        assertFalse(AudioPath.platformMayDecode(MimeTypes.AUDIO_AC3, decodeCompressed = true, ffmpegDecodes = true))
        assertFalse(AudioPath.platformMayDecode(MimeTypes.AUDIO_E_AC3, true, true))
        assertTrue("Flag off: unchanged", AudioPath.platformMayDecode(MimeTypes.AUDIO_AC3, false, true))
        assertTrue(
            "Without FFmpeg the platform decoder stays",
            AudioPath.platformMayDecode(MimeTypes.AUDIO_AC3, true, false),
        )
        assertTrue("Not compressed", AudioPath.platformMayDecode(MimeTypes.AUDIO_AAC, true, true))
        assertTrue("Video", AudioPath.platformMayDecode(MimeTypes.VIDEO_H264, true, true))
        assertTrue(AudioPath.platformMayDecode(null, true, true))
    }

    @Test
    fun `decodes other streams only when the file is decoded and the title alternates`() {
        assertTrue(AudioPath.decodeOtherStreams(alternates = true, fileDecoded = true))
        assertFalse("A bitstream file leaves the transcode alone", AudioPath.decodeOtherStreams(true, false))
        assertFalse("Not known", AudioPath.decodeOtherStreams(true, null))
        assertFalse("Music or Live TV", AudioPath.decodeOtherStreams(false, true))
    }

    // Nixie (TV 1.2, the TV 1.1.1 sound review's Minor 2)
    @Test
    fun `never decodes other streams down to fewer channels than HDMI's PCM takes`() {
        assertFalse(
            "5.1 on stereo PCM",
            AudioPath.decodeOtherStreams(true, true, sourceChannels = 6, hdmiPcmChannels = 2),
        )
        assertTrue("5.1 on 8-channel PCM", AudioPath.decodeOtherStreams(true, true, 6, 8))
        assertTrue("stereo on stereo PCM", AudioPath.decodeOtherStreams(true, true, 2, 2))
        // A server's E-AC-3 holds at most 5.1: a 7.1 file's transcode loses nothing on 6-channel PCM.
        assertTrue("7.1 on 6-channel PCM", AudioPath.decodeOtherStreams(true, true, 8, 6))
        assertTrue("HDMI does not say", AudioPath.decodeOtherStreams(true, true, 6, null))
        assertTrue("the source does not say", AudioPath.decodeOtherStreams(true, true, null, 2))
        assertTrue("Format.NO_VALUE", AudioPath.decodeOtherStreams(true, true, Format.NO_VALUE, 2))
    }

    @Test
    fun `tells decoded sound from a bitstream by the encoding`() {
        assertTrue(AudioPath.isDecoded(C.ENCODING_PCM_16BIT))
        assertTrue(AudioPath.isDecoded(C.ENCODING_PCM_FLOAT))
        assertFalse(AudioPath.isDecoded(C.ENCODING_AC3))
        assertFalse(AudioPath.isDecoded(C.ENCODING_DTS_HD))
    }

    @Test
    fun `predicts the way of the file from the support of the output`() {
        // DTS-HD MA on a device that takes no DTS: decoded here.
        assertEquals(true, AudioPath.predictDecoded(MimeTypes.AUDIO_DTS_HD, passthrough = false, iec61937 = false))
        assertEquals(false, AudioPath.predictDecoded(MimeTypes.AUDIO_DTS_HD, passthrough = true, iec61937 = false))
        assertEquals(false, AudioPath.predictDecoded(MimeTypes.AUDIO_TRUEHD, passthrough = false, iec61937 = true))
        assertEquals(false, AudioPath.predictDecoded(MimeTypes.AUDIO_AC3, passthrough = true, iec61937 = false))
        assertEquals(true, AudioPath.predictDecoded(MimeTypes.AUDIO_AAC, passthrough = false, iec61937 = false))
        assertNull(AudioPath.predictDecoded(null, passthrough = false, iec61937 = false))
    }

    @Test
    fun `names the file's mime type from the server's codec`() {
        assertEquals(MimeTypes.AUDIO_DTS_HD, AudioPath.mimeOf("dts", "DTS-HD MA"))
        assertEquals(MimeTypes.AUDIO_DTS, AudioPath.mimeOf("dts", "DTS"))
        assertEquals(MimeTypes.AUDIO_E_AC3_JOC, AudioPath.mimeOf("eac3", "Dolby Digital Plus + Dolby Atmos"))
        assertEquals(MimeTypes.AUDIO_RAW, AudioPath.mimeOf("aac", null))
        assertNull(AudioPath.mimeOf(null, null))
    }

    /** A sink under the guard that takes every format directly, like a receiver that does AC-3. */
    private fun guard(decoders: (String) -> Boolean = { true }): GuardedAudioSink {
        val inner = Proxy.newProxyInstance(
            AudioSink::class.java.classLoader,
            arrayOf(AudioSink::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "supportsFormat" -> true

                "getFormatSupport" -> AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY

                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    else -> null
                }
            }
        } as AudioSink
        return GuardedAudioSink(inner, onStall = {}, decoders = decoders)
    }

    private fun format(mime: String) = Format.Builder()
        .setSampleMimeType(mime)
        .setChannelCount(6)
        .setSampleRate(48_000)
        .build()

    @Test
    fun `the sink reports compressed formats as not supported while it decodes`() {
        val sink = guard()
        assertTrue(sink.supportsFormat(format(MimeTypes.AUDIO_AC3)))
        sink.decodeCompressed = true
        for (mime in listOf(
            MimeTypes.AUDIO_AC3,
            MimeTypes.AUDIO_E_AC3,
            MimeTypes.AUDIO_E_AC3_JOC,
            MimeTypes.AUDIO_DTS,
        )) {
            assertFalse(mime, sink.supportsFormat(format(mime)))
            assertEquals(mime, AudioSink.SINK_FORMAT_UNSUPPORTED, sink.getFormatSupport(format(mime)))
        }
        // Decoded sound itself still goes out.
        assertTrue(sink.supportsFormat(format(MimeTypes.AUDIO_RAW)))
        sink.decodeCompressed = false
        assertEquals(AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY, sink.getFormatSupport(format(MimeTypes.AUDIO_AC3)))
    }

    @Test
    fun `the sink leaves a format alone that no decoder takes`() {
        val sink = guard(decoders = { false })
        sink.decodeCompressed = true
        assertTrue(sink.supportsFormat(format(MimeTypes.AUDIO_AC3)))
    }

    // Nixie (TV 1.1.1), the no-sound report's cause 3: the file's way is judged from the chosen track's output.
    @Test
    fun `a default stereo AAC played before the chosen E-AC-3 track does not decide the file's way`() {
        val chosen = TitleAudio("eac3", null)
        // Media3 starts with the file's default track, a stereo AAC decoded to PCM: that tells nothing.
        assertNull(
            AudioPath.fileDecodedFrom(
                chosen,
                startsAsFile = true,
                known = null,
                MimeTypes.AUDIO_AAC,
                C.ENCODING_PCM_16BIT,
            ),
        )
        // The app's choice applied: the E-AC-3 track goes out as a bitstream, so nothing is decoded on other streams.
        val decided = AudioPath.fileDecodedFrom(chosen, true, null, MimeTypes.AUDIO_E_AC3, C.ENCODING_E_AC3)
        assertEquals(false, decided)
        assertFalse(AudioPath.decodeOtherStreams(alternates = true, fileDecoded = decided))
    }

    @Test
    fun `the chosen track is matched by its kind of sound`() {
        assertTrue(
            AudioPath.isChosenTrack(TitleAudio("eac3", "Dolby Digital Plus + Dolby Atmos"), MimeTypes.AUDIO_E_AC3),
        )
        assertTrue(AudioPath.isChosenTrack(TitleAudio("dts", "DTS-HD MA"), MimeTypes.AUDIO_DTS))
        assertTrue(AudioPath.isChosenTrack(TitleAudio("aac", null), MimeTypes.AUDIO_OPUS))
        assertFalse(AudioPath.isChosenTrack(TitleAudio("truehd", null), MimeTypes.AUDIO_AC3))
        assertTrue("unknown codec: as before", AudioPath.isChosenTrack(TitleAudio(null, null), MimeTypes.AUDIO_AAC))
        assertTrue("unknown input: as before", AudioPath.isChosenTrack(TitleAudio("eac3", null), null))
    }

    @Test
    fun `a known way, a title that starts as a transcode or no title audio decide nothing`() {
        val chosen = TitleAudio("ac3", null)
        assertNull(AudioPath.fileDecodedFrom(chosen, true, known = true, MimeTypes.AUDIO_AC3, C.ENCODING_AC3))
        assertNull(AudioPath.fileDecodedFrom(chosen, startsAsFile = false, null, MimeTypes.AUDIO_AC3, C.ENCODING_AC3))
        assertNull(AudioPath.fileDecodedFrom(null, true, null, MimeTypes.AUDIO_AC3, C.ENCODING_AC3))
        assertEquals(true, AudioPath.fileDecodedFrom(chosen, true, null, MimeTypes.AUDIO_AC3, C.ENCODING_PCM_16BIT))
    }

    // Nixie (TV 1.1.1), the no-sound report's cause 4: a box's stub DTS decoder may play silence.
    @Test
    fun `DTS goes to FFmpeg ahead of a platform decoder where FFmpeg decodes it`() {
        for (mime in listOf(MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS)) {
            assertFalse(mime, AudioPath.platformMayDecode(mime, decodeCompressed = false, ffmpegDecodes = true))
            assertTrue(
                "$mime without FFmpeg",
                AudioPath.platformMayDecode(mime, decodeCompressed = false, ffmpegDecodes = false),
            )
        }
        assertTrue("E-AC-3 as before", AudioPath.platformMayDecode(MimeTypes.AUDIO_E_AC3, false, true))
    }

    // Nixie (TV 1.1.1): one line per play names the whole audio path.
    @Test
    fun `the audio path line names input, way, output, HDMI and the capabilities' age`() {
        val hdmi = HdmiSink(
            present = true,
            encodings = setOf(android.media.AudioFormat.ENCODING_AC3, android.media.AudioFormat.ENCODING_E_AC3),
            pcmMaxChannels = 2,
        )
        assertEquals(
            "Audio path: DTS 6 ch -> ffmpeg ffmpegLib-dca -> PCM 16-bit 6 ch; HDMI PCM max 2 ch; " +
                "HDMI bitstreams AC-3, E-AC-3; capabilities read 3 d 2 h ago",
            AudioPath.line(
                MimeTypes.AUDIO_DTS,
                6,
                "ffmpegLib-dca",
                packed = false,
                C.ENCODING_PCM_16BIT,
                6,
                hdmi,
                capabilitiesAgeMs = (3 * 24 + 2) * 3_600_000L + 5_000,
            ),
        )
        assertEquals(
            "Audio path: TrueHD 8 ch -> IEC 61937 -> TrueHD bitstream 8 ch; no HDMI output; capabilities read 42 s ago",
            AudioPath.line(MimeTypes.AUDIO_TRUEHD, 8, null, true, C.ENCODING_DOLBY_TRUEHD, 8, HdmiSink.NONE, 42_000),
        )
        assertTrue(
            AudioPath.line(MimeTypes.AUDIO_E_AC3, 6, "c2.x", false, C.ENCODING_E_AC3, 6, hdmi, null)
                .startsWith("Audio path: E-AC-3 6 ch -> passthrough -> E-AC-3 bitstream 6 ch"),
        )
        assertTrue(
            AudioPath.line(MimeTypes.AUDIO_AAC, 2, "c2.android.aac.decoder", false, C.ENCODING_PCM_16BIT, 2, hdmi, null)
                .contains("-> platform c2.android.aac.decoder ->"),
        )
    }

    // Nixie (TV 1.1.1): the playback check no longer passes bursts the TV does not list.
    @Test
    fun `the playback check fails bursts of a format the HDMI device does not list, and notes a converted bitstream`() {
        val ac3Tv = HdmiSink(
            true,
            setOf(
                android.media.AudioFormat.ENCODING_AC3,
                android.media.AudioFormat.ENCODING_E_AC3,
                android.media.AudioFormat.ENCODING_IEC61937,
            ),
            2,
        )
        val packed = PlaybackCheck.sinkVerdict(C.ENCODING_DOLBY_TRUEHD, packed = true, hdmi = ac3Tv)
        assertEquals("IEC 61937 bursts of TrueHD, which the HDMI device does not list", packed.fails)
        val androids = PlaybackCheck.sinkVerdict(C.ENCODING_DOLBY_TRUEHD, packed = false, hdmi = ac3Tv)
        assertNull(androids.fails)
        assertEquals("converted by the device (HDMI lists no TrueHD)", androids.note)
        assertEquals(PlaybackCheck.SinkVerdict(), PlaybackCheck.sinkVerdict(C.ENCODING_E_AC3, false, ac3Tv))
        assertEquals(PlaybackCheck.SinkVerdict(), PlaybackCheck.sinkVerdict(C.ENCODING_PCM_16BIT, false, ac3Tv))
        assertEquals(
            PlaybackCheck.SinkVerdict(),
            PlaybackCheck.sinkVerdict(C.ENCODING_DOLBY_TRUEHD, true, HdmiSink.NONE),
        )
        val listed = ac3Tv.copy(encodings = ac3Tv.encodings + android.media.AudioFormat.ENCODING_DOLBY_MAT)
        assertEquals(PlaybackCheck.SinkVerdict(), PlaybackCheck.sinkVerdict(C.ENCODING_DOLBY_TRUEHD, true, listed))
    }
}
