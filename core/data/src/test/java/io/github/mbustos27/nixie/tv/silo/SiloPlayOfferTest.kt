// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.SubtitleBurnIn
import io.github.mbustos27.nixie.tv.silo.SiloPlayRig.Companion.DEVICE
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TV 1.1 (D): the TV's capabilities in v3's terms, a file's two numberings, and quality as a rung. */
class SiloPlayOfferTest {
    private fun JsonElement.strings() = jsonArray.map { it.jsonPrimitive.content }

    private fun JsonObject.delivery(name: String) = getValue("deliveries").jsonObject.getValue(name).jsonObject

    @Test
    fun `the TV's capabilities - its codecs, bounds, HDR and channels, and signed URLs in every delivery`() {
        val offer = SiloPlayOffers.of(DEVICE, SubtitleBurnIn.Auto, null, "1.1.0", "14")
        val caps = offer.capabilities
        assertEquals("declared", caps.getValue("video_evidence").jsonPrimitive.content)
        assertEquals(listOf("h264", "hevc", "mpeg2video"), caps.getValue("codecs_video").strings())
        assertEquals(listOf("aac", "ac3", "eac3", "mp3", "truehd"), caps.getValue("codecs_audio").strings())
        assertEquals("2160p", caps.getValue("max_resolution").jsonPrimitive.content)
        val bounds = caps.getValue("video_decode").jsonArray.map { it.jsonObject }
        val hevc = bounds.single { it.getValue("codec").jsonPrimitive.content == "hevc" }
        assertEquals(listOf("8", "10"), hevc.getValue("bit_depths").strings())
        assertEquals(3840, hevc.getValue("max_width").jsonPrimitive.int)
        val hdr = caps.getValue("hdr_details").jsonObject
        assertTrue(hdr.getValue("hdr10").jsonPrimitive.boolean)
        assertFalse(hdr.getValue("hlg").jsonPrimitive.boolean)
        assertEquals(listOf("5", "8"), hdr.getValue("dolby_vision_profiles").strings())

        val context = offer.context
        assertEquals("tv", context.getValue("form_factor").jsonPrimitive.content)
        assertEquals(3, context.getValue("protocol_version").jsonPrimitive.int)
        for (name in listOf("original_http", "progressive", "hls")) {
            val d = context.delivery(name)
            assertFalse(
                "$name: media by st, never by the session's token",
                d.getValue("auth_header_refresh").jsonPrimitive.boolean,
            )
            assertEquals(8, d.getValue("max_channels").jsonPrimitive.int)
            assertEquals(emptyList<String>(), d.getValue("audio_passthrough_codecs").strings())
        }
        val hls = context.delivery("hls")
        assertEquals("as Silo's web player says it", listOf("hls"), hls.getValue("containers").strings())
        assertEquals(listOf("hevc", "h264"), hls.getValue("video_codecs").strings())
        assertEquals(
            "the receiver's bitstreams first",
            listOf("eac3", "ac3", "aac"),
            hls.getValue("audio_decode_codecs").strings(),
        )
        assertFalse(hls.getValue("subtitles").jsonObject.getValue("embedded_text").jsonPrimitive.boolean)
        assertEquals(
            listOf(SiloPlayOffers.CLIENT_AUDIO),
            context.delivery("original_http").getValue("validated_claims").strings(),
        )
        val original = context.delivery("original_http").getValue("subtitles").jsonObject
        assertTrue(original.getValue("font_attachments").jsonPrimitive.boolean)
        assertNull("Auto: no cap", offer.bandwidthCapKbps)
        assertTrue("paused_timeout_v1" in offer.features && "seek_reanchor_v1" in offer.features)
    }

    @Test
    fun `the settings narrow it - the cap, a TrueHD the server converts, and burned-in subtitles`() {
        val offer = SiloPlayOffers.of(
            DEVICE.copy(convertTrueHd = true),
            SubtitleBurnIn.Always,
            20_000_000,
            "1.1.0",
            null,
        )
        assertEquals(20_000L, offer.bandwidthCapKbps)
        assertFalse("truehd" in offer.capabilities.getValue("codecs_audio").strings())
        val subtitles = offer.context.delivery("original_http").getValue("subtitles").jsonObject
        assertTrue("every subtitle burned in", subtitles.values.none { it.jsonPrimitive.boolean })
        val pictures = SiloPlayOffers.of(
            DEVICE,
            SubtitleBurnIn.PictureFormats,
            null,
            "1",
            null,
        ).context.delivery("original_http").getValue("subtitles").jsonObject
        assertFalse(pictures.getValue("embedded_bitmap").jsonPrimitive.boolean)
        assertTrue(pictures.getValue("ass_styling").jsonPrimitive.boolean)
        assertFalse("no OS version made up", "os_version" in offer.context.getValue("device").jsonObject)
    }

    @Test
    fun `E-AC-3 has Silo convert TrueHD only - its codec list keeps DTS, so DTS-HD comes as it is`() {
        // TV 1.2 (the TV 1.1.1 sound review's Minor 4): 1.1.1's notes say so; Silo's list names codecs, not DTS-HD
        val device = DEVICE.copy(audioCodecs = DEVICE.audioCodecs + "dts", convertTrueHd = true, convertDtsHd = true)
        val codecs = SiloPlayOffers.of(device, SubtitleBurnIn.Auto, null, "1.2.0", null)
            .capabilities.getValue("codecs_audio").strings()
        assertFalse("truehd" in codecs)
        assertTrue("dts" in codecs)
    }

    private val version = SiloWatchVersion(
        fileId = "4242",
        videoTracks = listOf(SiloVideoTrack(codec = "h264")),
        audioTracks = listOf(
            SiloAudioTrack(codec = "aac", language = "eng", title = "English", default = true),
            SiloAudioTrack(codec = "ac3", language = "eng", title = "Director's Commentary"),
        ),
        subtitleTracks = listOf(
            SiloSubtitleTrack(
                index = 3,
                codec = "subrip",
                language = "eng",
                title = "English Forced",
                forced = true,
                default = true,
            ),
            SiloSubtitleTrack(index = 4, codec = "subrip", language = "eng", title = "English"),
            SiloSubtitleTrack(index = 5, codec = "subrip", language = "spa", external = true),
        ),
    )

    @Test
    fun `a file's tracks in both numberings - Glacier's by stream, Silo's sidecars first`() {
        val map = SiloTrackMap(version)
        assertEquals(1, map.audioIndex(0))
        assertEquals(1, map.audioOrdinal(2))
        assertNull(map.audioOrdinal(3))
        assertEquals("the sidecar first", 0, map.subtitleOrdinal(5))
        assertEquals(1, map.subtitleOrdinal(3))
        assertEquals(2, map.subtitleOrdinal(4))
        assertEquals(listOf(5, 3, 4), (0..2).map(map::subtitleIndex))
        assertEquals("a downloaded one after the file's own", 6, map.subtitleIndex(3))
        assertEquals(SiloTrackIdentity("file:4242:subtitle:0", 0), map.subtitleIdentity(5))
        assertNull("off", map.subtitleIdentity(-1))
        val tracks = map.audioTracks()
        assertTrue("Glacier's name rules apply", tracks[1].commentary)
        val choices = map.choices()!!
        assertEquals("the main track, not the commentary", 1, choices.defaultAudio)
        assertEquals(listOf(3, 4, 5), choices.subtitles.map { it.index })
        assertTrue(choices.subtitles.first().forced)
    }

    @Test
    fun `quality is a rung of the plan - the highest within the cap, auto without one`() {
        val plan = SiloPlan(
            qualities = listOf(
                SiloQuality("720p", bitrateKbps = 2000),
                SiloQuality("480p", bitrateKbps = 1000),
                SiloQuality("360p", bitrateKbps = 600),
            ),
            source = SiloPlanSource(bitrateKbps = 4000),
        )
        assertEquals("auto", SiloPlayback.qualityFor(null, plan))
        assertEquals("the cap carries the file", "auto", SiloPlayback.qualityFor(5000, plan))
        assertEquals("480p", SiloPlayback.qualityFor(1500, plan))
        assertEquals("720p", SiloPlayback.qualityFor(2000, plan))
        assertEquals("the lowest when none fits", "360p", SiloPlayback.qualityFor(100, plan))
        assertEquals("auto", SiloPlayback.qualityFor(1500, plan.copy(qualities = emptyList())))
    }

    @Test
    fun `only a signed URL plays - no account credential, no session header`() {
        assertTrue(SiloPlaySources.signed(SiloStream(url = "/api/v2/stream/s?st=abc")))
        assertFalse(SiloPlaySources.signed(SiloStream(url = "/api/v2/stream/s")))
        assertFalse(SiloPlaySources.signed(SiloStream(url = "/api/v2/stream/s?st=abc&api_key=k")))
        assertFalse(
            SiloPlaySources.signed(
                SiloStream(url = "/api/v2/stream/s?st=abc", headers = mapOf("Authorization" to "Bearer x")),
            ),
        )
        assertTrue(
            "the stream's own header",
            SiloPlaySources.signed(SiloStream(url = "/api/v2/stream/s", headers = mapOf("X-Stream-Key" to "k"))),
        )
        assertEquals(
            "/api/v2/playback/s/headers",
            SiloPlayUrls.pathOnSilo("http://h:1", "http://h:1/api/v2/playback/s/headers"),
        )
        assertNull("never another host", SiloPlayUrls.pathOnSilo("http://h:1", "http://other:1/api/v2/x"))
    }

    @Test
    fun `a plan's URLs on a Silo served under a sub-path, byte for byte - desktop's rule`() {
        val base = "http://h:1/silo/"
        val signed = SiloPlayUrls.resolve(base, "/api/v2/stream/s?st=a%2Bb")
        assertEquals("http://h:1/silo/api/v2/stream/s?st=a%2Bb", signed)
        val underApi = SiloPlayUrls.resolve(base, "/stream/s?st=x")
        assertEquals("under the API root", "http://h:1/silo/api/v2/stream/s?st=x", underApi)
        assertEquals("http://h:1/silo/api/v2/stream/s", SiloPlayUrls.resolve(base, "stream/s"))
        assertEquals("http://cdn:2/x?st=y", SiloPlayUrls.resolve(base, "http://cdn:2/x?st=y"))
        assertNull(SiloPlayUrls.resolve(base, " "))
        assertEquals(
            "Silo's own path left out: the client adds it",
            "/api/v2/playback/s/headers?k=v",
            SiloPlayUrls.pathOnSilo(base, "/api/v2/playback/s/headers?k=v"),
        )
    }

    // ---- F (the review's Minors 3 and 4): the stream's st goes only to Silo's own sidecars

    @Test
    fun `a sidecar on another host is left alone, never given the stream's st`() {
        val stream = "http://h:1/silo/api/v2/stream/s?st=abc"
        assertEquals(
            "http://other:1/silo/api/v2/stream/s/subtitles/0?file_id=1",
            SiloPlayUrls.sidecar(SUB_BASE, "http://other:1/silo/api/v2/stream/s/subtitles/0?file_id=1", stream),
        )
        assertEquals(
            "Silo's own sidecar gets it",
            "http://h:1/silo/api/v2/stream/s/subtitles/0?file_id=1&st=abc",
            SiloPlayUrls.sidecar(SUB_BASE, "/api/v2/stream/s/subtitles/0?file_id=1", stream),
        )
    }

    @Test
    fun `a sidecar outside Silo's base path or its streams is left alone`() {
        val stream = "http://h:1/silo/api/v2/stream/s?st=abc"
        for (outside in listOf(
            "http://h:1/api/v2/stream/s/subtitles/0?file_id=1", // another app at the host's root
            "http://h:1/silo-x/api/v2/stream/s/subtitles/0?file_id=1", // a path that only starts like Silo's
            "http://h:1/silo/api/v2/other/s?file_id=1", // Silo's, but not a stream
        )) {
            assertEquals(outside, outside, SiloPlayUrls.sidecar(SUB_BASE, outside, stream))
        }
        assertNull("/silo-x is not under /silo", SiloPlayUrls.pathOnSilo(SUB_BASE, "http://h:1/silo-x/api/v2/x"))
        assertNull("nor is the host's root", SiloPlayUrls.pathOnSilo(SUB_BASE, "http://h:1/api/v2/x"))
    }

    @Test
    fun `a sidecar with its own st keeps it, and gets no second one`() {
        val own = "http://h:1/silo/api/v2/stream/s/subtitles/0?file_id=1&st=own"
        assertEquals(own, SiloPlayUrls.sidecar(SUB_BASE, own, "http://h:1/silo/api/v2/stream/s?st=abc"))
    }

    @Test
    fun `the player's stream and sidecars come from Silo's address with its sub-path`() {
        val folder = java.nio.file.Files.createTempDirectory("nixie-silo-urls").toFile()
        try {
            val sessions = SiloSessions.standalone(
                io.github.glacier_jellyfin.androidtv.core.data.AccountRepository(
                    SiloPlayRig.MemoryStore(io.github.glacier_jellyfin.androidtv.core.data.AccountState()),
                ),
            )
            val ids = SiloIdMap(folder, "srv")
            val silo = SiloSession("srv", "http://h:1/silo", "acct", SiloActing("p"), ids, sessions)
            val sidecar = SiloSubtitleEntry(
                trackId = "file:4242:subtitle:0",
                combinedIndex = 0,
                source = "external",
                delivery = "sidecar",
                url = "/stream/s/subtitles/0.vtt?st=x",
            )
            val plan = SiloPlan(
                planId = "p1",
                delivery = SiloDeliveries.ORIGINAL,
                stream = SiloStream(url = "/api/v2/stream/s?st=a%2Bb", protocol = "http_progressive"),
                subtitle = SiloSubtitleDecision(inventory = listOf(sidecar)),
            )
            val sidecarTrack = SiloSubtitleTrack(index = 2, external = true)
            val version = SiloWatchVersion(fileId = "4242", subtitleTracks = listOf(sidecarTrack))
            val play = SiloPlay(
                silo, java.util.UUID.randomUUID(), "movie-tmdb-603", "a", "i", "s", listOf(version), false,
                SiloPlayRig.offer(), plan, SiloTrackMap(version), false,
            )
            val source = SiloPlaySources.source(play)
            assertEquals("http://h:1/silo/api/v2/stream/s?st=a%2Bb", source.url)
            assertEquals("http://h:1/silo/api/v2/stream/s/subtitles/0.vtt?st=x", source.subtitles.single().url)
        } finally {
            folder.deleteRecursively()
        }
    }

    private companion object {
        const val SUB_BASE = "http://h:1/silo/"
    }
}
