package io.github.glacier_jellyfin.androidtv.core.player

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SideloadFormatTest {
    private val base = "http://server.test/Videos/1/2/Subtitles/3/0/Stream"

    @Test
    fun `a picture subtitle file is never side-loaded`() {
        // Before, each of these was read as SubRip.
        for (extension in listOf("sup", "pgssub", "sub", "idx", "dvdsub", "dvbsub")) {
            assertNull(extension, SideloadFormat.mimeType("$base.$extension?api_key=x", null))
        }
    }

    @Test
    fun `a picture codec is never side-loaded, whatever the address ends in`() {
        for (codec in listOf("PGSSUB", "hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle", "vobsub", "xsub")) {
            assertNull(codec, SideloadFormat.mimeType("http://server.test/subtitle/42", codec))
            assertNull(codec, SideloadFormat.mimeType("$base.srt", codec))
        }
    }

    @Test
    fun `text files keep their readers, by the address's extension`() {
        assertEquals(MimeTypes.APPLICATION_SUBRIP, SideloadFormat.mimeType("$base.srt?api_key=x", "subrip"))
        assertEquals(MimeTypes.TEXT_SSA, SideloadFormat.mimeType("$base.ass", "ass"))
        assertEquals(MimeTypes.TEXT_SSA, SideloadFormat.mimeType("$base.SSA", null))
        assertEquals(MimeTypes.TEXT_VTT, SideloadFormat.mimeType("$base.vtt#t=1", "subrip"))
        assertEquals(MimeTypes.APPLICATION_TTML, SideloadFormat.mimeType("$base.ttml", null))
    }

    @Test
    fun `an address with no known extension goes by the codec`() {
        assertEquals(MimeTypes.TEXT_SSA, SideloadFormat.mimeType("http://server.test/subtitle/42?sig=x", "ass"))
        assertEquals(MimeTypes.TEXT_VTT, SideloadFormat.mimeType("http://server.test/v1.2/subtitle/42", "webvtt"))
    }

    @Test
    fun `a file that names nothing known is read as SubRip, as before`() {
        assertEquals(MimeTypes.APPLICATION_SUBRIP, SideloadFormat.mimeType("http://server.test/subtitle/42", null))
        assertEquals(MimeTypes.APPLICATION_SUBRIP, SideloadFormat.mimeType("$base.js", "mov_text"))
    }
}
