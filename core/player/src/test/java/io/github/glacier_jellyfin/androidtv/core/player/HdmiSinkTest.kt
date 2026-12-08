package io.github.glacier_jellyfin.androidtv.core.player

import android.media.AudioFormat
import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nixie (TV 1.1.1, the owner's "TV sometimes has no audio"): Glacier packs TrueHD and DTS-HD as IEC 61937 only where the
 * HDMI device itself lists them. The onn 4K Plus says TrueHD is direct (its Dolby MS12 decodes it), but its TV takes
 * PCM, AC-3, E-AC-3 and IEC 61937 only: bursts of TrueHD reached the TV as MAT it cannot decode, silently.
 */
class HdmiSinkTest {

    /** The owner's TV, as the box lists it. */
    private val ac3Tv = setOf(
        AudioFormat.ENCODING_PCM_16BIT,
        AudioFormat.ENCODING_AC3,
        AudioFormat.ENCODING_E_AC3,
        AudioFormat.ENCODING_IEC61937,
    )

    @Test
    fun `TrueHD is not packed for a TV that lists no TrueHD or MAT, even where Media3 says direct`() {
        assertFalse(HdmiSink.packs(C.ENCODING_DOLBY_TRUEHD, mediaDirect = true, hdmi = ac3Tv))
    }

    @Test
    fun `TrueHD is packed where the HDMI device lists TrueHD or MAT`() {
        assertTrue(HdmiSink.packs(C.ENCODING_DOLBY_TRUEHD, true, ac3Tv + AudioFormat.ENCODING_DOLBY_TRUEHD))
        assertTrue(HdmiSink.packs(C.ENCODING_DOLBY_TRUEHD, true, ac3Tv + AudioFormat.ENCODING_DOLBY_MAT))
        assertFalse(
            "Media3 does not take it directly",
            HdmiSink.packs(C.ENCODING_DOLBY_TRUEHD, false, ac3Tv + AudioFormat.ENCODING_DOLBY_TRUEHD),
        )
    }

    @Test
    fun `DTS-HD is packed only where the HDMI device lists DTS-HD`() {
        assertFalse("the DTS core only", HdmiSink.packs(C.ENCODING_DTS_HD, true, ac3Tv + AudioFormat.ENCODING_DTS))
        assertTrue(HdmiSink.packs(C.ENCODING_DTS_HD, true, ac3Tv + AudioFormat.ENCODING_DTS_HD))
        assertTrue(HdmiSink.packs(C.ENCODING_DTS_HD, true, ac3Tv + AudioFormat.ENCODING_DTS_HD_MA))
    }

    @Test
    fun `other bitstreams are never packed here`() {
        assertFalse(HdmiSink.packs(C.ENCODING_E_AC3, true, ac3Tv))
        assertFalse(HdmiSink.packs(C.ENCODING_AC3, true, ac3Tv))
    }

    @Test
    fun `describes the HDMI device for the log`() {
        assertEquals(
            "HDMI PCM max 2 ch; HDMI bitstreams AC-3, E-AC-3, IEC 61937",
            HdmiSink(present = true, encodings = ac3Tv, pcmMaxChannels = 2).describe(),
        )
        assertEquals("HDMI PCM max not said; HDMI bitstreams none", HdmiSink(true, emptySet(), null).describe())
        assertEquals("no HDMI output", HdmiSink.NONE.describe())
    }
}
