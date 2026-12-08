package io.github.glacier_jellyfin.androidtv.core.player

import android.content.Context
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatConfig
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatSupport
import androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import io.github.glacier_jellyfin.androidtv.core.log.Log
import java.nio.ByteBuffer

/**
 * Sends Dolby TrueHD and DTS-HD to HDMI as IEC 61937 bursts that Glacier packs
 * itself ([Iec61937Packer]), the way Kodi does; every other format goes
 * through Media3's own AudioTrack output. Android passes TrueHD and DTS-HD on
 * itself on many devices, but some fail on TrueHD or send only the DTS core.
 *
 * The sink still sees a TrueHD or DTS-HD output at the stream's sample rate
 * and counts its frames as for any bitstream; only the AudioTrack underneath
 * carries the bursts, as 8 channels at 192 kHz.
 *
 * Nixie (TV 1.1.1): only where the HDMI device itself lists the format ([HdmiSink.packs]), read as each output
 * opens. Media3's answer alone also comes from a box's own decoder (Dolby MS12 says TrueHD is direct), and bursts
 * bypass it: a TV that takes no TrueHD or MAT got them and stayed silent. There the format goes to Android's own
 * output, whose decoder sends the TV what it takes.
 */
@OptIn(UnstableApi::class)
internal class Iec61937OutputProvider internal constructor(
    /** Media3's output, with [iecTrack] set while it builds the AudioTrack for bursts. */
    private val inner: AudioOutputProvider,
    private val iecTrack: BooleanArray,
    /** Nixie (TV 1.1.1): the encodings the HDMI device lists right now (AudioFormat.ENCODING_*). */
    private val hdmiEncodings: () -> Set<Int>,
) : AudioOutputProvider by inner {

    /** Nixie (TV 1.1.1): whether the output opened last carries the bursts packed here, for the log's audio path. */
    @Volatile
    var packing = false
        private set

    override fun getFormatSupport(formatConfig: FormatConfig): FormatSupport = if (encodingOf(formatConfig) != null) {
        FormatSupport.Builder().setFormatSupportLevel(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY).build()
    } else {
        inner.getFormatSupport(formatConfig)
    }

    override fun getOutputConfig(formatConfig: FormatConfig): OutputConfig {
        val encoding = encodingOf(formatConfig) ?: return inner.getOutputConfig(formatConfig)
        return OutputConfig.Builder()
            .setEncoding(encoding)
            .setSampleRate(formatConfig.format.sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_7POINT1_SURROUND)
            .setBufferSize(BUFFER_SIZE)
            .setAudioSessionId(formatConfig.audioSessionId)
            .setAudioAttributes(formatConfig.audioAttributes)
            .setIsTunneling(formatConfig.enableTunneling)
            .setVirtualDeviceId(formatConfig.virtualDeviceId)
            .build()
    }

    override fun getAudioOutput(config: OutputConfig): AudioOutput {
        val packer = when (config.encoding) {
            C.ENCODING_DOLBY_TRUEHD -> Iec61937Packer.TrueHd()
            C.ENCODING_DTS_HD -> Iec61937Packer.DtsHd()
            else -> null
        }
        // Nixie (TV 1.1.1): Media3's own TrueHD or DTS-HD output where the HDMI device does not list it.
        val hdmi = if (packer != null) hdmiEncodings() else emptySet()
        if (packer == null || !HdmiSink.packs(config.encoding, mediaDirect = true, hdmi = hdmi)) {
            if (packer != null) {
                Log.i(
                    TAG,
                    "Audio output: ${GlacierPlayback.encodingName(config.encoding)} to Android's own output, " +
                        "the HDMI device does not list it (HDMI bitstreams ${HdmiSink.bitstreams(hdmi)})",
                )
            }
            packing = false
            return inner.getAudioOutput(config)
        }
        // To Media3 a 16-bit PCM track of the bursts' size; the builder modifier makes it IEC 61937.
        val burstConfig = config.buildUpon()
            .setEncoding(C.ENCODING_PCM_16BIT)
            .setSampleRate(BURST_SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_7POINT1_SURROUND)
            .setBufferSize(burstBufferSize())
            .build()
        iecTrack[0] = true
        val output = try {
            inner.getAudioOutput(burstConfig)
        } finally {
            iecTrack[0] = false
        }
        Log.i(TAG, "Audio output: IEC 61937 bursts of ${GlacierPlayback.encodingName(config.encoding)}")
        packing = true
        return Iec61937Output(output, packer, config.sampleRate)
    }

    override fun setClock(clock: Clock) = inner.setClock(clock)

    override fun hasPendingReleases(): Boolean = inner.hasPendingReleases()

    /**
     * The bitstream this output packs itself for [formatConfig], or null for
     * Media3's own output. Only where Android would send TrueHD or DTS-HD as
     * a bitstream, so the receiver takes them: Media3 also picks DTS-HD for a
     * plain DTS track (audio/vnd.dts) when the receiver supports it.
     * Nixie (TV 1.1.1): and only where the HDMI device itself lists it, see [HdmiSink.packs].
     */
    private fun encodingOf(formatConfig: FormatConfig): Int? {
        val format = formatConfig.format
        if (format.sampleMimeType !in BITSTREAMS || format.sampleRate <= 0) return null
        if (inner.getFormatSupport(formatConfig).supportLevel != AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY) {
            return null
        }
        val encoding = runCatching { inner.getOutputConfig(formatConfig).encoding }.getOrNull()
        return encoding?.takeIf { HdmiSink.packs(it, mediaDirect = true, hdmi = hdmiEncodings()) }
    }

    companion object {
        private const val TAG = "Iec61937"
        private const val BURST_SAMPLE_RATE = 192_000
        private val BITSTREAMS = setOf(MimeTypes.AUDIO_TRUEHD, MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD)

        /** Eight TrueHD bursts, 160 ms. */
        private const val BUFFER_SIZE = 8 * 61440

        /** [BUFFER_SIZE], or more where the platform asks for more. */
        private fun burstBufferSize(): Int = maxOf(
            BUFFER_SIZE,
            AudioTrack.getMinBufferSize(
                BURST_SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_7POINT1_SURROUND,
                AudioFormat.ENCODING_IEC61937,
            ),
        )

        fun create(context: Context): Iec61937OutputProvider {
            val iecTrack = BooleanArray(1)
            val inner = AudioTrackAudioOutputProvider.Builder(context)
                .setAudioTrackBuilderModifier { builder, config ->
                    if (iecTrack[0]) {
                        builder.setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_IEC61937)
                                .setSampleRate(config.sampleRate)
                                .setChannelMask(config.channelMask)
                                .build(),
                        )
                    }
                }
                .build()
            return Iec61937OutputProvider(inner, iecTrack) { HdmiSink.read(context).encodings }
        }
    }
}

/**
 * The bursts' AudioTrack, seen from the sink as a TrueHD or DTS-HD output at
 * [sampleRate]. Packed bursts wait in [pending] until the track takes them.
 */
@OptIn(UnstableApi::class)
internal class Iec61937Output(
    private val inner: AudioOutput,
    private val packer: Iec61937Packer,
    private val sampleRate: Int,
) : AudioOutput by inner {

    private val pending = Iec61937Bursts()

    /** Stopped by the sink at the end of the stream: the rest of [pending] goes before the track stops. */
    private var stopping = false

    override fun write(
        buffer: ByteBuffer,
        encodedAccessUnitCount: Int,
        presentationTimeUs: Long,
    ): Boolean {
        // Bursts from earlier input first; new input waits until they are gone.
        if (!drain(presentationTimeUs)) return false
        // The packer takes the whole buffer, so it counts as written even if bursts still wait:
        // the sink moves on from an empty buffer and fails if a later write reports it done.
        packer.pack(buffer, pending)
        drain(presentationTimeUs)
        return true
    }

    /** Writes what the track takes; true once nothing waits. */
    private fun drain(presentationTimeUs: Long): Boolean {
        if (pending.size == 0) return true
        val bursts = pending.buffer()
        inner.write(bursts, 0, presentationTimeUs)
        pending.consume(bursts.position())
        return pending.size == 0
    }

    override fun stop() {
        if (packer is Iec61937Packer.TrueHd) packer.finish(pending)
        stopping = true
        stopWhenDrained()
    }

    private fun stopWhenDrained() {
        if (stopping && drain(C.TIME_END_OF_SOURCE)) {
            stopping = false
            inner.stop()
        }
    }

    // The sink keeps asking for the position until the end has played: the moment to write what is left.
    override fun getPositionUs(): Long {
        stopWhenDrained()
        return inner.getPositionUs()
    }

    override fun flush() {
        pending.clear()
        packer.reset()
        stopping = false
        inner.flush()
    }

    override fun getSampleRate(): Int = sampleRate

    override fun getBufferSizeInFrames(): Long = inner.bufferSizeInFrames * sampleRate / inner.sampleRate

    override fun setPlayerId(playerId: PlayerId) = inner.setPlayerId(playerId)

    override fun canReuseAudioOutput(
        currentConfig: OutputConfig,
        newFormat: FormatConfig,
        newConfig: OutputConfig,
    ) = false

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) = Unit
}
