// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.subtitles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureSubtitlesTest {
    @Test
    fun `picture codecs are known by every name a server gives them, in any case`() {
        val names = listOf(
            "pgs", "PGSSUB", "hdmv_pgs_subtitle", "sup", "DVDSUB", "dvd_subtitle", "VobSub", "sub", "idx",
            "DVBSUB", "dvb_subtitle", "xsub", " pgssub ",
        )
        for (name in names) assertTrue(name, PictureSubtitles.isPictureCodec(name))
    }

    @Test
    fun `text codecs and an unknown codec are not pictures`() {
        for (name in listOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt", "ttml", "mov_text", "microdvd", "", null)) {
            assertFalse(name.toString(), PictureSubtitles.isPictureCodec(name))
        }
    }

    @Test
    fun `the address's extension is enough, whatever the codec says`() {
        assertTrue(PictureSubtitles.isPicture(null, "http://server.test/Subtitles/3/0/Stream.sup?api_key=x"))
        assertTrue(PictureSubtitles.isPicture("subrip", "http://server.test/a/b.IDX#t=1"))
        assertTrue(PictureSubtitles.isPicture("xsub", "http://server.test/Subtitles/3/0/Stream.srt"))
        assertFalse(PictureSubtitles.isPicture("subrip", "http://server.test/Subtitles/3/0/Stream.srt?api_key=x"))
        assertFalse(PictureSubtitles.isPicture("ass", "http://server.test/v1.2/subtitle/42"))
        assertFalse(PictureSubtitles.isPicture(null, null))
    }

    @Test
    fun `an extension is read without the query, and a dot in a folder is none`() {
        assertEquals("srt", PictureSubtitles.extensionOf("http://server.test/a/Stream.SRT?x=1.sup"))
        assertEquals("", PictureSubtitles.extensionOf("http://server.test/v1.2/subtitle/42"))
        assertEquals("", PictureSubtitles.extensionOf(null))
    }
}
