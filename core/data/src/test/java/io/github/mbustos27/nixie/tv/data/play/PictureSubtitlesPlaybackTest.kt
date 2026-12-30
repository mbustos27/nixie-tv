// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

import io.github.glacier_jellyfin.androidtv.core.data.media.Track
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackMethod
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.data.playback.SubtitleDelivery
import io.github.glacier_jellyfin.androidtv.core.data.settings.MaxBitrate
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.DeviceCapabilities
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.HdrType
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.VideoCodecSupport
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.model.api.PlaybackInfoDto
import org.jellyfin.sdk.model.api.SubtitleDeliveryMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.5.2: a picture subtitle (PGS, VobSub, DVB, XSUB) the server offers as a separate file, through the real
 * [io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository] against a server that decides like
 * Jellyfin's. Jellyfin offers such a file when it takes the codec for text (it knows pictures by a short list of names).
 * The TV can't read that file: 1.5.0 listed it as a separate file all the same, and picking it showed nothing, silently.
 */
class PictureSubtitlesPlaybackTest {
    /** Subtitles 2 (SubRip, a file next to the video), 3 (ASS in the file), 4 (VobSub as an .idx file, text to the server). */
    private val film = FakeTitle(
        width = 1920,
        height = 1080,
        subtitles = listOf(
            FakeSubtitle("subrip", external = true),
            FakeSubtitle("ass"),
            FakeSubtitle("idx", external = true),
        ),
    )

    @Test
    fun `a picture subtitle offered as a file is listed as burned in, never as a file`() {
        val server = FakePlaybackServer(film)
        val source = open(server, subtitle = null)

        assertEquals(PlaybackMethod.DirectPlay, source.method)
        val picture = source.subtitles.single { it.track.index == 4 }
        assertEquals(SubtitleDelivery.BurnIn, picture.delivery)
        assertNull("no address the player could side-load", picture.url)
        assertNull(source.subtitleIndex)
        assertFalse(source.subtitleNotShown)
        assertEquals("nothing shows, so nothing is asked twice", 1, server.asked.size)
    }

    @Test
    fun `picking it asks the server for a burn-in, and it shows`() {
        val server = FakePlaybackServer(film)
        val source = open(server, subtitle = 4)

        // Asked as usual, then for a burn-in (a transcode is asked for twice: without the bitrate setting, then with it).
        assertTrue("the first ask offers files", SubtitleDeliveryMethod.EXTERNAL in server.asked[0].methods())
        assertEquals(listOf(false, true, true), server.asked.map { it.burnsOnly() })
        assertEquals(listOf(4, 4, 4), server.asked.map { it.subtitleStreamIndex })
        assertEquals(PlaybackMethod.Transcode, source.method)
        assertTrue("SubtitleMethod=Encode" in source.url)
        assertEquals(4, source.subtitleIndex)
        assertEquals(SubtitleDelivery.BurnIn, source.subtitles.single { it.track.index == 4 }.delivery)
        assertFalse(source.subtitleNotShown)
    }

    @Test
    fun `the same when it is the subtitle the title starts with`() {
        val server = FakePlaybackServer(film.copy(defaultSubtitle = 4))
        val source = open(server, subtitle = null)

        assertEquals(listOf(false, true, true), server.asked.map { it.burnsOnly() })
        assertTrue("the server's own pick is left to it", server.asked.all { it.subtitleStreamIndex == null })
        assertEquals(PlaybackMethod.Transcode, source.method)
        assertEquals(4, source.subtitleIndex)
        assertFalse(source.subtitleNotShown)
    }

    @Test
    fun `a server that still offers a file - said, subtitles off, and not asked a third time`() {
        val stubborn = FakeSubtitle("idx", external = true, alwaysFile = true)
        val server = FakePlaybackServer(film.copy(subtitles = film.subtitles.dropLast(1) + stubborn))
        val source = open(server, subtitle = 4)

        assertEquals("as usual, for a burn-in, never again", listOf(false, true), server.asked.map { it.burnsOnly() })
        assertTrue(source.subtitleNotShown)
        assertNull("nothing shows, so nothing is marked as showing", source.subtitleIndex)
        assertEquals(SubtitleDelivery.BurnIn, source.subtitles.single { it.track.index == 4 }.delivery)
    }

    @Test
    fun `a server that refuses the burn-in - the title plays without, and says so`() {
        val server = FakePlaybackServer(
            film,
            refuses = { _, choice -> choice is Choice.EncodeVideo && FakePlaybackServer.SUBTITLE in choice.reasons },
        )
        val source = open(server, subtitle = 4)

        assertEquals(listOf(false, true), server.asked.map { it.burnsOnly() })
        assertEquals("the answer before the refusal plays", PlaybackMethod.DirectPlay, source.method)
        assertTrue(source.subtitleNotShown)
        assertNull(source.subtitleIndex)
    }

    @Test
    fun `text subtitles are asked for and delivered as before`() {
        val beside = FakePlaybackServer(film)
        val sideLoaded = open(beside, subtitle = 2)
        assertEquals("asked once", 1, beside.asked.size)
        assertEquals(PlaybackMethod.DirectPlay, sideLoaded.method)
        assertEquals(2, sideLoaded.subtitleIndex)
        assertFalse(sideLoaded.subtitleNotShown)
        val text = sideLoaded.subtitles.single { it.track.index == 2 }
        assertEquals(SubtitleDelivery.External, text.delivery)
        val folder = "http://home.invalid/Videos/${FakePlaybackServer.ITEM}/${FakePlaybackServer.SOURCE}"
        assertEquals("$folder/Subtitles/2/0/Stream.subrip?ApiKey=t", text.url)

        val inside = FakePlaybackServer(film)
        val embedded = open(inside, subtitle = 3)
        assertEquals("asked once", 1, inside.asked.size)
        assertEquals(PlaybackMethod.DirectPlay, embedded.method)
        assertEquals(3, embedded.subtitleIndex)
        assertFalse(embedded.subtitleNotShown)
        assertEquals(SubtitleDelivery.Embedded, embedded.subtitles.single { it.track.index == 3 }.delivery)
        assertEquals(
            listOf(SubtitleDelivery.External, SubtitleDelivery.Embedded, SubtitleDelivery.BurnIn),
            embedded.subtitles.map { it.delivery },
        )
    }

    @Test
    fun `a picture subtitle the server burns in by itself is asked for once`() {
        // PGS next to the video: Jellyfin knows the name, finds no file profile for pictures and burns it in.
        val server = FakePlaybackServer(film.copy(subtitles = listOf(FakeSubtitle("PGSSUB", external = true))))
        val source = open(server, subtitle = 2)

        assertTrue("never asked for a burn-in of everything", server.asked.none { it.burnsOnly() })
        assertEquals(PlaybackMethod.Transcode, source.method)
        assertEquals(2, source.subtitleIndex)
        assertEquals(SubtitleDelivery.BurnIn, source.subtitles.single().delivery)
        assertFalse(source.subtitleNotShown)
    }

    // TV 1.5.4: a show's kept picture subtitle at the next episode.

    private fun PlaybackRepository.episode(kept: Boolean): PlaybackSource = runBlocking {
        nixiePictures.opens(FakePlaybackServer.ITEM, "show", Track(4, "eng", "idx", channels = null), kept)
        open(FakePlaybackServer.ITEM, 0, null, 4)
    }

    @Test
    fun `the next episode's kept picture subtitle is asked for as a burn-in only`() {
        val server = FakePlaybackServer(film)
        val playback = server.repository(DEVICE, mode = 1920 to 1080, ui = 1920 to 1080)
        playback.episode(kept = true)
        assertEquals("the first episode", listOf(false, true, true), server.asked.map { it.burnsOnly() })
        server.asked.clear()
        val next = playback.episode(kept = true)
        assertEquals(listOf(true, true), server.asked.map { it.burnsOnly() })
        assertEquals(4, next.subtitleIndex)
        server.asked.clear()
        playback.episode(kept = false)
        assertEquals("a pick of the viewer's: in full", listOf(false, true, true), server.asked.map { it.burnsOnly() })
    }

    // The 1.5.4 review, A: the last episode's file could not play as it was, so its subtitle came apart from it.
    @Test
    fun `a burn-in for a file the TV can't play as it is is not the next episode's`() {
        val inside = film.copy(subtitles = film.subtitles.dropLast(1) + FakeSubtitle("idx"))
        val server = FakePlaybackServer(inside.copy(container = "asf"))
        val playback = server.repository(DEVICE, mode = 1920 to 1080, ui = 1920 to 1080)
        val first = playback.episode(kept = true)
        assertTrue("burned in", server.asked.last().burnsOnly())
        assertEquals(4, first.subtitleIndex)
        server.asked.clear()
        server.title = inside
        val next = playback.episode(kept = true)
        assertEquals("the usual ask, once", listOf(false), server.asked.map { it.burnsOnly() })
        assertEquals(PlaybackMethod.DirectPlay, next.method)
        assertEquals(SubtitleDelivery.Embedded, next.subtitles.single { it.track.index == 4 }.delivery)
    }

    @Test
    fun `one the server refused to burn in is not asked for as a burn-in at the next episode`() {
        val server = FakePlaybackServer(
            film,
            refuses = { _, choice -> choice is Choice.EncodeVideo && FakePlaybackServer.SUBTITLE in choice.reasons },
        )
        val playback = server.repository(DEVICE, mode = 1920 to 1080, ui = 1920 to 1080)
        playback.episode(kept = true)
        assertEquals("the first episode", listOf(false, true), server.asked.map { it.burnsOnly() })
        server.asked.clear()
        val next = playback.episode(kept = true)
        assertEquals("asked once", listOf(false), server.asked.map { it.burnsOnly() })
        assertTrue("and still said", next.subtitleNotShown)
    }

    // TV 1.5.4 (the 1.5.2 review): the second ask measured the link again beside the first one's measurement.
    @Test
    fun `the ask for a burn-in shares the link measurement of the ask it follows`() {
        FakeLink(bitsPerSecond = 200_000_000, firstByteMs = 700).use { link ->
            val server = FakePlaybackServer(film, link.address)
            runBlocking {
                server.repository(DEVICE, 1920 to 1080, 1920 to 1080, maxBitrate = MaxBitrate.Auto)
                    .open(FakePlaybackServer.ITEM, 0, null, 4)
                delay(500) // a second measurement would have asked by now
            }
            assertTrue("both asks were made", server.asked.size > 1)
            assertEquals(1, link.measurements.get())
        }
    }

    private fun PlaybackInfoDto.methods(): Set<SubtitleDeliveryMethod> =
        deviceProfile!!.subtitleProfiles.map { it.method }.toSet()

    /** The ask's profile leaves the server one way to deliver a subtitle: burned into the picture. */
    private fun PlaybackInfoDto.burnsOnly(): Boolean = methods() == setOf(SubtitleDeliveryMethod.ENCODE)

    private fun open(server: FakePlaybackServer, subtitle: Int?): PlaybackSource = runBlocking {
        server.repository(DEVICE, mode = 1920 to 1080, ui = 1920 to 1080)
            .open(FakePlaybackServer.ITEM, 0, null, subtitle)
    }

    private companion object {
        /** A box that plays the film as it is. */
        val DEVICE = DeviceCapabilities(
            h264 = VideoCodecSupport(4096, 4096, maxLevel = 52, tenBit = false),
            hevc = VideoCodecSupport(4096, 4096, maxLevel = 153, tenBit = true),
            av1 = null,
            vp9 = null,
            otherVideoCodecs = emptySet(),
            audioCodecs = setOf("aac", "ac3", "eac3"),
            maxAudioChannels = 8,
            passthroughAudio = setOf("ac3", "eac3"),
            dtsHdPassthrough = false,
            hdr = setOf(HdrType.Hdr10),
            dolbyVisionProfiles = emptySet(),
        )
    }
}
