package io.github.glacier_jellyfin.androidtv.core.player

import android.media.AudioFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatConfig
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatSupport
import androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nixie (TV 1.1.1, the owner's "TV sometimes has no audio"): the provider that packs TrueHD itself hands it to Media3's own
 * output where the HDMI device lists no TrueHD or MAT, even though that output says it takes TrueHD directly (a box's
 * MS12 does), and packs it where the HDMI device lists it.
 */
@OptIn(UnstableApi::class)
class Iec61937OutputProviderTest {

    /** Media3's output on the onn 4K Plus: its Dolby MS12 takes TrueHD, so it claims TrueHD directly. */
    private class ClaimsTrueHd : AudioOutputProvider {
        val opened = mutableListOf<OutputConfig>()
        val output: AudioOutput = Proxy.newProxyInstance(
            AudioOutput::class.java.classLoader,
            arrayOf(AudioOutput::class.java),
        ) { _, method, _ ->
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> if (method.name == "getSampleRate") 192_000 else 0
                java.lang.Long.TYPE -> 0L
                else -> null
            }
        } as AudioOutput

        override fun getFormatSupport(formatConfig: FormatConfig): FormatSupport =
            FormatSupport.Builder().setFormatSupportLevel(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY).build()

        override fun getOutputConfig(formatConfig: FormatConfig): OutputConfig = OutputConfig.Builder()
            .setEncoding(C.ENCODING_DOLBY_TRUEHD)
            .setSampleRate(formatConfig.format.sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1)
            .setBufferSize(MEDIA3_BUFFER)
            .build()

        override fun getAudioOutput(config: OutputConfig): AudioOutput = output.also { opened += config }
        override fun addListener(listener: AudioOutputProvider.Listener) = Unit
        override fun removeListener(listener: AudioOutputProvider.Listener) = Unit
        override fun release() = Unit
    }

    private val trueHd = FormatConfig.Builder(
        Format.Builder().setSampleMimeType(MimeTypes.AUDIO_TRUEHD).setSampleRate(48_000).setChannelCount(6).build(),
    ).build()

    /** The owner's TV, as the box lists it. */
    private val ac3Tv = setOf(
        AudioFormat.ENCODING_PCM_16BIT,
        AudioFormat.ENCODING_AC3,
        AudioFormat.ENCODING_E_AC3,
        AudioFormat.ENCODING_IEC61937,
    )

    @Test
    fun `TrueHD goes to Media3's own output, unpacked, where the HDMI device lists no TrueHD`() {
        val inner = ClaimsTrueHd()
        val provider = Iec61937OutputProvider(inner, BooleanArray(1)) { ac3Tv }

        assertEquals(
            AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY,
            provider.getFormatSupport(trueHd).supportLevel,
        )
        val config = provider.getOutputConfig(trueHd)
        assertEquals("Media3's own configuration", MEDIA3_BUFFER, config.bufferSize)
        val output = provider.getAudioOutput(config)

        assertSame("Media3's own output, no packer", inner.output, output)
        assertFalse(output is Iec61937Output)
        assertFalse(provider.packing)
        assertEquals(C.ENCODING_DOLBY_TRUEHD, inner.opened.single().encoding)
    }

    @Test
    fun `TrueHD is packed as IEC 61937 where the HDMI device lists TrueHD or MAT`() {
        for (listed in listOf(AudioFormat.ENCODING_DOLBY_TRUEHD, AudioFormat.ENCODING_DOLBY_MAT)) {
            val inner = ClaimsTrueHd()
            val provider = Iec61937OutputProvider(inner, BooleanArray(1)) { ac3Tv + listed }

            val output = provider.getAudioOutput(provider.getOutputConfig(trueHd))

            assertTrue("packed for $listed", output is Iec61937Output)
            assertTrue(provider.packing)
            val track = inner.opened.single()
            assertEquals("the bursts' carrier", C.ENCODING_PCM_16BIT, track.encoding)
            assertEquals(192_000, track.sampleRate)
        }
    }

    @Test
    fun `the HDMI device is read as the output opens`() {
        val inner = ClaimsTrueHd()
        var hdmi = ac3Tv + AudioFormat.ENCODING_DOLBY_TRUEHD
        val provider = Iec61937OutputProvider(inner, BooleanArray(1)) { hdmi }
        assertTrue(provider.getAudioOutput(provider.getOutputConfig(trueHd)) is Iec61937Output)

        // A receiver switched off: the TV alone takes no TrueHD.
        hdmi = ac3Tv
        assertSame(inner.output, provider.getAudioOutput(provider.getOutputConfig(trueHd)))
        assertFalse(provider.packing)
    }

    private companion object {
        const val MEDIA3_BUFFER = 12_345
    }
}
