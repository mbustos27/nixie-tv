package io.github.glacier_jellyfin.androidtv.core.player

import android.content.Context
import android.media.AudioFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.type.AssRenderType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Nixie (TV 1.2, the TV 1.1.1 sound review's missing test): [GlacierPlayback]'s own listener, fed as Media3 feeds it (the
 * input format, then the audio track opened for it), sets the audio sink's switch ([AudioPath]) from the chosen track's
 * output only, and never decodes down to fewer channels than HDMI's bitstream keeps (the review's Minor 2).
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AudioPathWiringTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val players = mutableListOf<ExoPlayer>()

    /** Every value the playback gave the sink's switch, in order. */
    private val switches = mutableListOf<Boolean>()

    @After
    fun tearDown() = players.forEach(ExoPlayer::release)

    /** A title that starts as its file, with [audio] chosen, on a device whose HDMI is [hdmi]. */
    private fun playback(audio: TitleAudio, hdmi: HdmiSink = HdmiSink.NONE): GlacierPlayback {
        val player = TestExoPlayerBuilder(context).build().also { players += it }
        return GlacierPlayback(
            player,
            AssHandler(AssRenderType.OVERLAY_OPEN_GL),
            SteeredBandwidthMeter(DefaultBandwidthMeter.Builder(context).build()),
            titleAudio = audio,
            startsAsFile = true,
            decodeSwitch = { switches += it },
            hdmi = { hdmi },
        )
    }

    /** One audio output as Media3 reports it to the player's analytics listeners: its input, then the track it opened. */
    private fun GlacierPlayback.output(
        mime: String,
        channels: Int,
        encoding: Int,
        channelMask: Int,
    ) {
        val collector = player.analyticsCollector
        collector.onAudioInputFormatChanged(
            Format.Builder().setSampleMimeType(mime).setChannelCount(channels).setSampleRate(48_000).build(),
            null,
        )
        collector.onAudioTrackInitialized(AudioSink.AudioTrackConfig(encoding, 48_000, channelMask, false, false, 0))
    }

    @Test
    fun `a PCM first output of a default track, then the chosen E-AC-3 as a bitstream, leaves decodeCompressed off`() {
        val playback = playback(TitleAudio("eac3", null, channels = 6))
        // Media3 opens the file's default track first: a stereo AAC, decoded to PCM. That tells nothing.
        playback.output(MimeTypes.AUDIO_AAC, 2, C.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_STEREO)
        assertEquals(emptyList<Boolean>(), switches)
        assertNull(playback.fileAudioDecoded)
        // The app's choice applied: the E-AC-3 track leaves as a bitstream, so a transcode's sound is never decoded here.
        playback.output(MimeTypes.AUDIO_E_AC3, 6, C.ENCODING_E_AC3, AudioFormat.CHANNEL_OUT_5POINT1)
        assertEquals(listOf(false), switches)
        assertEquals(false, playback.fileAudioDecoded)
    }

    @Test
    fun `a decoded file on HDMI that takes fewer PCM channels leaves a transcode's bitstream alone`() {
        val stereoPcm = HdmiSink(
            present = true,
            encodings = setOf(AudioFormat.ENCODING_AC3, AudioFormat.ENCODING_E_AC3),
            pcmMaxChannels = 2,
        )
        val playback = playback(TitleAudio("dts", "DTS", channels = 6), stereoPcm)
        playback.output(MimeTypes.AUDIO_DTS, 6, C.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_5POINT1)
        assertEquals("the file is decoded here", true, playback.fileAudioDecoded)
        assertEquals("but E-AC-3 keeps the 6 channels HDMI's PCM would lose", listOf(false), switches)
    }

    @Test
    fun `a decoded file on HDMI that takes all its channels as PCM decodes the transcode's sound too`() {
        val surroundPcm = HdmiSink(true, setOf(AudioFormat.ENCODING_AC3, AudioFormat.ENCODING_E_AC3), 8)
        val playback = playback(TitleAudio("dts", "DTS", channels = 6), surroundPcm)
        playback.output(MimeTypes.AUDIO_DTS, 6, C.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_5POINT1)
        assertEquals(listOf(true), switches)
    }

    // Nixie (TV 1.2.0, the owner's DTS title that started in stereo): the line names the decoder from the first start on.
    @Test
    fun `the first start's audio path line names the decoder that took the track`() {
        val playback = playback(TitleAudio("dts", "DTS-HD MA", channels = 6))
        playback.player.analyticsCollector.onAudioDecoderInitialized("ffmpegLavc62.28.103-dca", 0, 0)
        playback.output(MimeTypes.AUDIO_DTS_HD, 6, C.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_5POINT1)
        val box = playback(TitleAudio("dts", "DTS-HD MA", channels = 6))
        box.player.analyticsCollector.onAudioDecoderInitialized("c2.amlogic.audio.decoder.dtshd", 0, 0)
        box.output(MimeTypes.AUDIO_DTS_HD, 6, C.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_STEREO)
        assertEquals(
            listOf(
                "Audio path: DTS-HD 6 ch -> ffmpeg ffmpegLavc62.28.103-dca -> PCM 16-bit 6 ch; no HDMI output; " +
                    "capabilities read: not known",
                "Audio path: DTS-HD 6 ch -> platform c2.amlogic.audio.decoder.dtshd -> PCM 16-bit 2 ch; " +
                    "no HDMI output; capabilities read: not known",
            ),
            ShadowLog.getLogsForTag("Player").map { it.msg }.filter { it.startsWith("Audio path:") },
        )
    }
}
