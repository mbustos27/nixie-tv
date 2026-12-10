package io.github.glacier_jellyfin.androidtv.core.jellyfin.playback

import android.annotation.SuppressLint
import android.media.AudioFormat

/**
 * Nixie (TV 1.1.1, the owner's "TV sometimes has no audio"): whether TrueHD and DTS-HD have a real bitstream path, that
 * is, the HDMI device itself lists them ([hdmi]: its AudioFormat.ENCODING_* values, read live). Only then does Glacier
 * pack them (the player's HdmiSink.packs) or Android pass them on; a box's own decoder (Dolby MS12) that says "direct"
 * is no such path. Where there is none, the "E-AC-3" setting has the server convert them.
 */
object LosslessBitstreams {
    // The newer encodings are plain numbers compiled in; older devices never list them.
    @SuppressLint("InlinedApi")
    fun trueHd(hdmi: Set<Int>): Boolean =
        AudioFormat.ENCODING_DOLBY_TRUEHD in hdmi || AudioFormat.ENCODING_DOLBY_MAT in hdmi

    @SuppressLint("InlinedApi")
    fun dtsHd(hdmi: Set<Int>): Boolean = AudioFormat.ENCODING_DTS_HD in hdmi || AudioFormat.ENCODING_DTS_HD_MA in hdmi

    /** The server converts TrueHD with the "E-AC-3" setting ([convert]) when it has no real bitstream path. */
    fun convertTrueHd(convert: Boolean, hdmi: Set<Int>): Boolean = convert && !trueHd(hdmi)

    /** Likewise DTS-HD. */
    fun convertDtsHd(convert: Boolean, hdmi: Set<Int>): Boolean = convert && !dtsHd(hdmi)
}
