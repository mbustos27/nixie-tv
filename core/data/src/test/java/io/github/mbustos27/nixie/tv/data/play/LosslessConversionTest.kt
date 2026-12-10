package io.github.mbustos27.nixie.tv.data.play

import android.media.AudioFormat
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackMethod
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.DeviceCapabilities
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.HdrType
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.VideoCodecSupport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nixie (TV 1.1.1, the owner's "TV sometimes has no audio"): with "TrueHD and DTS-HD" on E-AC-3, the server converts TrueHD
 * whenever the HDMI device itself lists no TrueHD or MAT. Glacier's packing (HDMI takes IEC 61937) alone turned the
 * conversion off: on the onn 4K Plus, whose TV takes AC-3 and E-AC-3 only, TrueHD then went out as bursts the TV could not
 * decode, in silence.
 */
class LosslessConversionTest {

    private val trueHdFilm = FakeTitle(width = 1920, height = 1080, audioCodec = "truehd")

    /** The owner's TV as the box reads it: PCM, AC-3, E-AC-3 and IEC 61937; no TrueHD, MAT or DTS. */
    private val ac3Tv = setOf(
        AudioFormat.ENCODING_PCM_16BIT,
        AudioFormat.ENCODING_AC3,
        AudioFormat.ENCODING_E_AC3,
        AudioFormat.ENCODING_IEC61937,
    )

    /** A 4K Google TV box (see PanelPlaybackTest's onn) whose own decoder takes TrueHD, as Media3 sees it. */
    private val box = DeviceCapabilities(
        h264 = VideoCodecSupport(4096, 4096, maxLevel = 52, tenBit = false),
        hevc = VideoCodecSupport(4096, 4096, maxLevel = 153, tenBit = true),
        av1 = null,
        vp9 = null,
        otherVideoCodecs = emptySet(),
        audioCodecs = setOf("aac", "ac3", "eac3", "dts", "dca", "truehd"),
        maxAudioChannels = 8,
        passthroughAudio = setOf("ac3", "eac3"),
        hdr = setOf(HdrType.Hdr10),
    )

    private fun open(server: FakePlaybackServer, hdmi: Set<Int>) = runBlocking {
        server.repository(
            box,
            mode = 1920 to 1080,
            ui = 1920 to 1080,
            hdAudio = true,
            iec61937 = true,
            hdmi = hdmi,
        ).open(FakePlaybackServer.ITEM, 0, null, null)
    }

    @Test
    fun `TrueHD is converted where HDMI takes IEC 61937 but lists no TrueHD`() {
        val server = FakePlaybackServer(trueHdFilm)
        val source = open(server, ac3Tv)

        assertEquals(PlaybackMethod.Transcode, source.method)
        assertTrue(
            "asked without truehd: ${server.choices.last()}",
            "AudioCodecNotSupported" in server.choices.last().toString(),
        )
    }

    @Test
    fun `TrueHD plays as it is where the HDMI device lists TrueHD or MAT`() {
        for (listed in listOf(AudioFormat.ENCODING_DOLBY_TRUEHD, AudioFormat.ENCODING_DOLBY_MAT)) {
            val server = FakePlaybackServer(trueHdFilm)
            val source = open(server, ac3Tv + listed)

            assertEquals("HDMI lists $listed", PlaybackMethod.DirectPlay, source.method)
        }
    }
}
