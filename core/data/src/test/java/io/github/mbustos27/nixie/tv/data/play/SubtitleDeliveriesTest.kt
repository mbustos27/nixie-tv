// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

import io.github.glacier_jellyfin.androidtv.core.data.playback.SubtitleDelivery
import org.jellyfin.sdk.model.api.SubtitleDeliveryMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TV 1.5.2: one rule for both servers: a picture subtitle never reaches the player as a separate file. */
class SubtitleDeliveriesTest {
    private val srt = "http://server.test/Videos/1/2/Subtitles/3/0/Stream.srt?ApiKey=secret"
    private val sup = "http://server.test/Videos/1/2/Subtitles/4/0/Stream.sup?ApiKey=secret"

    @Test
    fun `a Jellyfin picture subtitle sent as a file is burned in, by its codec or by the file's name`() {
        for (method in listOf(SubtitleDeliveryMethod.EXTERNAL, SubtitleDeliveryMethod.HLS)) {
            assertEquals(SubtitleDelivery.BurnIn, SubtitleDeliveries.jellyfin(method, "PGSSUB", srt))
            assertEquals(SubtitleDelivery.BurnIn, SubtitleDeliveries.jellyfin(method, "dvd_subtitle", null))
            assertEquals(SubtitleDelivery.BurnIn, SubtitleDeliveries.jellyfin(method, null, sup))
            assertTrue(SubtitleDeliveries.pictureAsFile(method, "xsub", srt))
            assertFalse(SubtitleDeliveries.shows(method, "xsub", srt))
        }
    }

    @Test
    fun `Jellyfin text subtitles map as they always did`() {
        for (codec in listOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt", "ttml", "mov_text", null)) {
            assertEquals(
                SubtitleDelivery.External,
                SubtitleDeliveries.jellyfin(SubtitleDeliveryMethod.EXTERNAL, codec, srt),
            )
            assertEquals(SubtitleDelivery.External, SubtitleDeliveries.jellyfin(SubtitleDeliveryMethod.HLS, codec, srt))
            assertNull(
                "a file with no address",
                SubtitleDeliveries.jellyfin(SubtitleDeliveryMethod.EXTERNAL, codec, null),
            )
            assertEquals(
                SubtitleDelivery.Embedded,
                SubtitleDeliveries.jellyfin(SubtitleDeliveryMethod.EMBED, codec, null),
            )
            assertEquals(
                SubtitleDelivery.BurnIn,
                SubtitleDeliveries.jellyfin(SubtitleDeliveryMethod.ENCODE, codec, null),
            )
            assertNull(SubtitleDeliveries.jellyfin(SubtitleDeliveryMethod.DROP, codec, srt))
            assertNull(SubtitleDeliveries.jellyfin(null, codec, srt))
            assertFalse(SubtitleDeliveries.pictureAsFile(SubtitleDeliveryMethod.EXTERNAL, codec, srt))
            for (method in SubtitleDeliveryMethod.entries) assertTrue(SubtitleDeliveries.shows(method, codec, srt))
        }
    }

    @Test
    fun `a Jellyfin picture subtitle inside the stream or burned in shows`() {
        assertEquals(
            SubtitleDelivery.Embedded,
            SubtitleDeliveries.jellyfin(SubtitleDeliveryMethod.EMBED, "PGSSUB", null),
        )
        assertEquals(
            SubtitleDelivery.BurnIn,
            SubtitleDeliveries.jellyfin(SubtitleDeliveryMethod.ENCODE, "PGSSUB", null),
        )
        assertTrue(SubtitleDeliveries.shows(SubtitleDeliveryMethod.EMBED, "PGSSUB", null))
        assertTrue(SubtitleDeliveries.shows(SubtitleDeliveryMethod.ENCODE, "PGSSUB", null))
        assertFalse(SubtitleDeliveries.shows(SubtitleDeliveryMethod.DROP, "PGSSUB", null))
    }

    @Test
    fun `a Silo sidecar is a file for text and burned in for pictures`() {
        fun silo(
            codec: String,
            delivery: String = "sidecar",
            hls: Boolean = false,
        ) = SubtitleDeliveries.silo(false, "off", delivery, false, codec, "http://silo.test/subtitles/0?st=secret", hls)
        assertEquals(SubtitleDelivery.External, silo("subrip"))
        assertEquals(SubtitleDelivery.External, silo("ass", hls = true))
        assertEquals(SubtitleDelivery.BurnIn, silo("hdmv_pgs_subtitle"))
        assertEquals(SubtitleDelivery.BurnIn, silo("dvd_subtitle", delivery = "hls_rendition", hls = true))
        assertEquals(
            "inside the file, Media3 draws it",
            SubtitleDelivery.Embedded,
            silo("hdmv_pgs_subtitle", "embedded"),
        )
        assertEquals(
            "not inside an HLS stream",
            SubtitleDelivery.BurnIn,
            silo("hdmv_pgs_subtitle", "embedded", hls = true),
        )
        assertEquals(SubtitleDelivery.Embedded, silo("subrip", "embedded"))
        assertEquals(SubtitleDelivery.External, silo("subrip", "embedded", hls = true))
    }

    @Test
    fun `a Silo plan that shows a picture subtitle as a file shows nothing`() {
        fun shows(
            mode: String,
            delivery: String,
            codec: String,
        ) = SubtitleDeliveries.siloShows(mode, delivery, codec, "/subtitles/0")
        assertFalse(shows("sidecar", "sidecar", "hdmv_pgs_subtitle"))
        assertFalse(shows("hls_rendition", "hls_rendition", "dvb_subtitle"))
        assertFalse("whatever the plan's word, the file is what arrives", shows("render", "sidecar", "dvd_subtitle"))
        assertTrue("burned in: part of the picture", shows("burn_in", "sidecar", "hdmv_pgs_subtitle"))
        assertTrue(shows("embedded", "embedded", "hdmv_pgs_subtitle"))
        assertTrue("the live Silo's word for a shown subtitle", shows("render", "embedded", "hdmv_pgs_subtitle"))
        assertTrue("words Nixie doesn't know: as 1.5.0", shows("a_new_mode", "a_new_delivery", "hdmv_pgs_subtitle"))
        assertTrue(shows("a_new_mode", "", "hdmv_pgs_subtitle"))
        assertTrue(shows("sidecar", "sidecar", "subrip"))
        assertTrue(shows("render", "sidecar", "webvtt"))
        assertTrue(shows("hls_rendition", "hls_rendition", "webvtt"))
    }

    // TV 1.5.3 (the owner's TV, a real Silo): the played file is the original and the picture subtitle is one of its
    // own streams, which Silo also offers as a file. Media3 reads it from the file's packets; 1.5.2 gave up on it.

    @Test
    fun `a picture subtitle inside the original file that plays is read from the file, whatever Silo's delivery`() {
        fun silo(
            codec: String,
            inFile: Boolean,
            hls: Boolean = false,
            unplayable: Boolean = false,
        ) = SubtitleDeliveries.silo(
            false,
            "off",
            "sidecar",
            unplayable,
            codec,
            "http://silo.test/subtitles/1",
            hls,
            inFile,
        )
        assertEquals(SubtitleDelivery.Embedded, silo("hdmv_pgs_subtitle", inFile = true))
        assertEquals(SubtitleDelivery.Embedded, silo("dvd_subtitle", inFile = true))
        assertEquals(
            "a file of its own: only a burn-in",
            SubtitleDelivery.BurnIn,
            silo("hdmv_pgs_subtitle", inFile = false),
        )
        assertEquals("text keeps Silo's file", SubtitleDelivery.External, silo("subrip", inFile = true))
        assertEquals(
            "one Silo calls unplayable",
            SubtitleDelivery.BurnIn,
            silo("hdmv_pgs_subtitle", inFile = true, unplayable = true),
        )
        assertEquals(
            "Silo burns the shown one in",
            SubtitleDelivery.BurnIn,
            SubtitleDeliveries.silo(
                true,
                "burn_in",
                "sidecar",
                false,
                "hdmv_pgs_subtitle",
                "http://silo.test/s",
                false,
                true,
            ),
        )
    }

    @Test
    fun `a Silo plan that shows a picture subtitle of the played file shows it`() {
        assertTrue(
            SubtitleDeliveries.siloShows("render", "sidecar", "hdmv_pgs_subtitle", "/subtitles/1", inFile = true),
        )
        assertFalse(
            SubtitleDeliveries.siloShows("render", "sidecar", "hdmv_pgs_subtitle", "/subtitles/1", inFile = false),
        )
    }

    @Test
    fun `the log names where a Silo subtitle comes from, in the protocol's words only`() {
        assertEquals(
            "sidecar from embedded (plan: render)",
            SubtitleDeliveries.siloWords("sidecar", "render", "embedded"),
        )
        assertEquals("sidecar from external", SubtitleDeliveries.siloWords("sidecar", null, "external"))
        assertEquals("sidecar from other", SubtitleDeliveries.siloWords("sidecar", null, "Some Title 2026"))
        assertEquals("sidecar", SubtitleDeliveries.siloWords("sidecar", null, ""))
    }

    @Test
    fun `the log line says which way the shown subtitle takes`() {
        val rows = listOf(
            SubtitleDeliveries.Row(
                picture = true,
                "sidecar from embedded (plan: render)",
                SubtitleDelivery.Embedded,
                shown = true,
            ),
        )
        assertEquals(
            "1 subtitle tracks (1x picture sidecar from embedded (plan: render) -> Embedded); " +
                "showing: picture sidecar from embedded (plan: render) -> Embedded, looked for inside the played file",
            SubtitleDeliveries.describe(rows, notShown = false, fromFile = true),
        )
    }

    @Test
    fun `the log names Silo's words only when they are the protocol's`() {
        assertEquals("sidecar", SubtitleDeliveries.siloWords("sidecar", null))
        assertEquals("none", SubtitleDeliveries.siloWords("", null))
        assertEquals("embedded (plan: render)", SubtitleDeliveries.siloWords("embedded", "render"))
        assertEquals("burn_in_only (plan: burn_in)", SubtitleDeliveries.siloWords("burn_in_only", "burn_in"))
        assertEquals(
            "other (plan: other)",
            SubtitleDeliveries.siloWords("Some Title 2026", "http://silo.test/?st=secret"),
        )
        assertEquals("other", SubtitleDeliveries.siloWords("a_new_delivery", null))
    }

    @Test
    fun `the log line counts kinds and deliveries, and carries nothing of the title`() {
        val rows = listOf(
            SubtitleDeliveries.Row(picture = false, "EXTERNAL", SubtitleDelivery.External, shown = false),
            SubtitleDeliveries.Row(picture = false, "EXTERNAL", SubtitleDelivery.External, shown = false),
            SubtitleDeliveries.Row(picture = true, "EXTERNAL", SubtitleDelivery.BurnIn, shown = true),
            SubtitleDeliveries.Row(picture = true, "DROP", null, shown = false),
        )
        assertEquals(
            "4 subtitle tracks (1x picture drop -> dropped, 1x picture external -> BurnIn, " +
                "2x text external -> External); showing: picture external -> BurnIn, which this TV can't show",
            SubtitleDeliveries.describe(rows, notShown = true),
        )
        assertEquals("0 subtitle tracks; showing: none", SubtitleDeliveries.describe(emptyList(), notShown = false))
    }
}
