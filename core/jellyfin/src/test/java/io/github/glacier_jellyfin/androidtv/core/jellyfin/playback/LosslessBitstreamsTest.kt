package io.github.glacier_jellyfin.androidtv.core.jellyfin.playback

import android.media.AudioFormat
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nixie (TV 1.1.1, the owner's "TV sometimes has no audio"): the "E-AC-3" setting has the server convert TrueHD and DTS-HD
 * whenever the HDMI device itself lists no bitstream path for them; HDMI taking IEC 61937 is not one.
 */
class LosslessBitstreamsTest {

    private val ac3Tv = setOf(
        AudioFormat.ENCODING_PCM_16BIT,
        AudioFormat.ENCODING_AC3,
        AudioFormat.ENCODING_E_AC3,
        AudioFormat.ENCODING_IEC61937,
    )

    @Test
    fun `E-AC-3 converts TrueHD and DTS-HD for a TV that takes IEC 61937 but lists neither`() {
        assertTrue(LosslessBitstreams.convertTrueHd(convert = true, hdmi = ac3Tv))
        assertTrue(LosslessBitstreams.convertDtsHd(convert = true, hdmi = ac3Tv + AudioFormat.ENCODING_DTS))
    }

    @Test
    fun `a listed format plays as it is, and without the setting nothing converts`() {
        assertFalse(LosslessBitstreams.convertTrueHd(true, ac3Tv + AudioFormat.ENCODING_DOLBY_TRUEHD))
        assertFalse(LosslessBitstreams.convertTrueHd(true, ac3Tv + AudioFormat.ENCODING_DOLBY_MAT))
        assertFalse(LosslessBitstreams.convertDtsHd(true, ac3Tv + AudioFormat.ENCODING_DTS_HD))
        assertFalse(LosslessBitstreams.convertTrueHd(convert = false, hdmi = ac3Tv))
        assertFalse(LosslessBitstreams.convertDtsHd(convert = false, hdmi = emptySet()))
    }
}
