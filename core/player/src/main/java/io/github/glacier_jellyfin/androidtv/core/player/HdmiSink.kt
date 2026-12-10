package io.github.glacier_jellyfin.androidtv.core.player

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import androidx.media3.common.C

/**
 * Nixie (TV 1.1.1, the owner's "TV sometimes has no audio"): what the HDMI device itself lists, read live from Android's
 * outputs. A box with Dolby MS12 (the onn 4K Plus) tells Media3 it takes TrueHD directly because MS12 decodes it, while
 * the TV behind it takes no TrueHD or MAT: IEC 61937 bursts packed here bypass MS12 and reach the TV as sound it cannot
 * decode, with no error. Only this list says what the TV or receiver takes.
 */
data class HdmiSink(
    /** An HDMI output (HDMI, ARC or eARC) is there. */
    val present: Boolean,
    /** The encodings (AudioFormat.ENCODING_*) the HDMI outputs list; empty when they list none. */
    val encodings: Set<Int>,
    /** The most PCM channels HDMI takes, null when it does not say. */
    val pcmMaxChannels: Int?,
) {
    /** For the log: "HDMI PCM max 2 ch; HDMI bitstreams AC-3, E-AC-3, IEC 61937", or that there is no HDMI. */
    fun describe(): String {
        if (!present) return "no HDMI output"
        val pcm = pcmMaxChannels?.let { "$it ch" } ?: "not said"
        return "HDMI PCM max $pcm; HDMI bitstreams ${bitstreams(encodings)}"
    }

    companion object {
        val NONE = HdmiSink(present = false, encodings = emptySet(), pcmMaxChannels = null)

        /** The bitstreams among [encodings], by name: "AC-3, E-AC-3, IEC 61937", or "none". */
        fun bitstreams(encodings: Set<Int>): String =
            encodings.filter { it in BITSTREAM_NAMES }.sorted().joinToString(", ") { BITSTREAM_NAMES.getValue(it) }
                .ifEmpty { "none" }

        // eARC is a plain number compiled in; older devices never report it.
        @SuppressLint("InlinedApi")
        private val HDMI_OUTPUTS = setOf(
            AudioDeviceInfo.TYPE_HDMI,
            AudioDeviceInfo.TYPE_HDMI_ARC,
            AudioDeviceInfo.TYPE_HDMI_EARC,
        )

        // The newer encodings are plain numbers compiled in; older devices never list them.
        @SuppressLint("InlinedApi")
        private val BITSTREAM_NAMES = mapOf(
            AudioFormat.ENCODING_AC3 to "AC-3",
            AudioFormat.ENCODING_E_AC3 to "E-AC-3",
            AudioFormat.ENCODING_E_AC3_JOC to "E-AC-3 JOC",
            AudioFormat.ENCODING_AC4 to "AC-4",
            AudioFormat.ENCODING_DOLBY_TRUEHD to "TrueHD",
            AudioFormat.ENCODING_DOLBY_MAT to "MAT",
            AudioFormat.ENCODING_DTS to "DTS",
            AudioFormat.ENCODING_DTS_HD to "DTS-HD",
            AudioFormat.ENCODING_DTS_HD_MA to "DTS-HD MA",
            AudioFormat.ENCODING_DTS_UHD_P1 to "DTS:X",
            AudioFormat.ENCODING_DTS_UHD_P2 to "DTS:X P2",
            AudioFormat.ENCODING_IEC61937 to "IEC 61937",
        )

        /**
         * Whether Glacier packs [encoding] (Media3's C.ENCODING_DOLBY_TRUEHD or C.ENCODING_DTS_HD) as IEC 61937 bursts
         * itself: only where Media3's output would send it directly ([mediaDirect]) and the HDMI device itself lists it in
         * [hdmi] (TrueHD or MAT for TrueHD, DTS-HD for DTS-HD). Otherwise it goes to Android's own output (a box's
         * decoder, MS12, takes it there), or FFmpeg decodes it.
         */
        @SuppressLint("InlinedApi")
        fun packs(
            encoding: Int,
            mediaDirect: Boolean,
            hdmi: Set<Int>,
        ): Boolean = mediaDirect && when (encoding) {
            C.ENCODING_DOLBY_TRUEHD ->
                AudioFormat.ENCODING_DOLBY_TRUEHD in hdmi ||
                    AudioFormat.ENCODING_DOLBY_MAT in hdmi

            C.ENCODING_DTS_HD -> AudioFormat.ENCODING_DTS_HD in hdmi || AudioFormat.ENCODING_DTS_HD_MA in hdmi

            else -> false
        }

        /** The HDMI outputs as they are now. */
        fun read(context: Context): HdmiSink {
            val audioManager = context.getSystemService(AudioManager::class.java) ?: return NONE
            val hdmi = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
                ?.filter { it.type in HDMI_OUTPUTS }
                .orEmpty()
            if (hdmi.isEmpty()) return NONE
            return HdmiSink(
                present = true,
                encodings = hdmi.flatMapTo(HashSet()) { it.encodings.toList() },
                pcmMaxChannels = hdmi.mapNotNull(::pcmMaxChannels).maxOrNull(),
            )
        }

        /** From the PCM profiles where Android tells them apart (12 and later), else the device's channel counts. */
        private fun pcmMaxChannels(device: AudioDeviceInfo): Int? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val pcm = device.audioProfiles.filter { isLinearPcm(it.format) }
                val counts = pcm.flatMap { profile ->
                    profile.channelMasks.map(Integer::bitCount) + profile.channelIndexMasks.map(Integer::bitCount)
                }
                counts.maxOrNull()?.let { return it }
            }
            return device.channelCounts.maxOrNull()
        }

        @SuppressLint("InlinedApi")
        private fun isLinearPcm(encoding: Int) = encoding == AudioFormat.ENCODING_PCM_16BIT ||
            encoding == AudioFormat.ENCODING_PCM_8BIT ||
            encoding == AudioFormat.ENCODING_PCM_FLOAT ||
            encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED ||
            encoding == AudioFormat.ENCODING_PCM_32BIT
    }
}
