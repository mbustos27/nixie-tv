// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackMethod
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.data.settings.MaxBitrate
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.DeviceCapabilities
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.HdrType
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.VideoCodecSupport
import io.github.mbustos27.nixie.tv.jellyfin.NixieRetryAfter
import io.github.mbustos27.nixie.tv.jellyfin.ServerBusyException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.model.api.PlaybackInfoDto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.0.2 (Silo), "from the contract, not yet a live Silo": playback against a server that gives each file its own
 * media-source id, asks to wait with 429/503 and `Retry-After`, and refuses a stream over the account's bitrate limit
 * with `PlaybackUnavailable` (jellycompat-api.md: playback limits, source ids, rate limits).
 */
class SiloPlaybackTest {

    private val film = FakeTitle(
        width = 1920,
        height = 1080,
        videoCodec = "h264",
        videoProfile = "High",
        level = 41,
        bitDepth = 8,
        range = "SDR",
        audioCodec = "aac",
        channels = 2,
        videoBitrate = 4_700_000,
    )

    @After
    fun tearDown() = NixieRetryAfter.clear()

    private fun asked(server: FakePlaybackServer) = server.asked.map { it.maxStreamingBitrate }

    @Test
    fun `a 429 that asks for a second is waited for once, and the title plays`() {
        val calls = AtomicInteger()
        val server = FakePlaybackServer(
            film,
            failure = { if (calls.getAndIncrement() == 0) 429 to mapOf("Retry-After" to listOf("1")) else null },
        )
        val begun = System.nanoTime()
        val source = open(server.repository(device, UHD, FULL_HD))
        assertEquals(PlaybackMethod.DirectPlay, source.method)
        assertTrue("waited the second it was told", System.nanoTime() - begun >= 900_000_000L)
        assertEquals("one refusal, one more ask", 2, server.asked.size)
    }

    @Test
    fun `a wait of 30 seconds is not waited for, said in words and asked once`() {
        val server = FakePlaybackServer(film, failure = { 429 to mapOf("Retry-After" to listOf("30")) })
        val busy = assertThrows(ServerBusyException::class.java) { open(server.repository(device, UHD, FULL_HD)) }
        assertEquals(30, busy.seconds)
        assertEquals(429, busy.status)
        assertEquals("no storm", 1, server.asked.size)
    }

    @Test
    fun `a 503 that keeps saying wait is asked twice at most`() {
        val server = FakePlaybackServer(film, failure = { 503 to mapOf("Retry-After" to listOf("1")) })
        assertThrows(ServerBusyException::class.java) { open(server.repository(device, UHD, FULL_HD)) }
        assertEquals(2, server.asked.size)
    }

    @Test
    fun `a 400 on the first ask is PlaybackUnavailable and nothing is tried after it`() {
        val server = FakePlaybackServer(film, failure = { 400 to emptyMap() })
        assertThrows(PlaybackUnavailableException::class.java) { open(server.repository(device, UHD, FULL_HD)) }
        assertEquals(1, server.asked.size)
    }

    @Test
    fun `a 400 on the smaller ask plays the file, and is remembered like NoCompatibleStream`() {
        FakeLink(notFound = true).use { link ->
            val server = FakePlaybackServer(
                film,
                link.address,
                failure = { if ((it.maxStreamingBitrate ?: AUTO) < AUTO) 400 to emptyMap() else null },
            )
            val repository = server.repository(device, UHD, FULL_HD, maxBitrate = MaxBitrate.Auto, deviceId = "d")
                .apply { lowerBudget(630_000) }
            val first = open(repository)
            assertEquals(PlaybackMethod.DirectPlay, first.method)
            assertTrue(first.smallerRefused)
            assertEquals(listOf(AUTO, 441_000), asked(server))
            val before = server.asked.size
            open(repository)
            assertEquals("remembered: the next title asks once", 1, server.asked.size - before)
        }
    }

    @Test
    fun `a 200 with the error code PlaybackUnavailable is a refusal too, whatever the SDK makes of the word`() {
        val server = FakePlaybackServer(
            film,
            body = { """{"MediaSources":[],"ErrorCode":"PlaybackUnavailable","PlaySessionId":""}""" },
        )
        val thrown = assertThrows(Exception::class.java) { open(server.repository(device, UHD, FULL_HD)) }
        // SDK 1.9.4 reads the unknown code as null: no sources and no code is what comes back (measured here).
        assertTrue("$thrown", thrown is PlaybackUnavailableException)
    }

    @Test
    fun `a 200 PlaybackUnavailable on the smaller ask plays the file and is remembered`() {
        FakeLink(notFound = true).use { link ->
            val server = FakePlaybackServer(
                film,
                link.address,
                body = { dto ->
                    """{"MediaSources":[],"ErrorCode":"PlaybackUnavailable","PlaySessionId":""}"""
                        .takeIf { (dto.maxStreamingBitrate ?: AUTO) < AUTO }
                },
            )
            val repository = server.repository(device, UHD, FULL_HD, maxBitrate = MaxBitrate.Auto, deviceId = "d")
                .apply { lowerBudget(630_000) }
            val first = open(repository)
            assertEquals(PlaybackMethod.DirectPlay, first.method)
            assertTrue(first.smallerRefused)
            val before = server.asked.size
            open(repository)
            assertEquals("remembered: the next title asks once", 1, server.asked.size - before)
        }
    }

    @Test
    fun `a file with an id of its own is asked for by that id when a track is chosen`() {
        val server = FakePlaybackServer(film, sourceId = OWN_ID)
        val source = open(server.repository(device, UHD, FULL_HD), audio = 1, version = OWN_ID)
        assertEquals(PlaybackMethod.DirectPlay, source.method)
        assertEquals(OWN_ID, server.asked.first().mediaSourceId)
    }

    @Test
    fun `an id made from the item's is asked again without it when the server does not know it`() {
        val server = FakePlaybackServer(
            film,
            sourceId = OWN_ID,
            body = {
                """{"MediaSources":[],"ErrorCode":"NoCompatibleStream","PlaySessionId":""}""".takeIf { _ ->
                    it.mediaSourceId == FakePlaybackServer.SOURCE
                }
            },
        )
        val source = open(server.repository(device, UHD, FULL_HD), audio = 1)
        assertEquals(PlaybackMethod.DirectPlay, source.method)
        assertEquals(listOf(FakePlaybackServer.SOURCE, null), server.asked.map { it.mediaSourceId })
    }

    @Test
    fun `a named version refused is not retried without its id`() {
        val server = FakePlaybackServer(
            film,
            sourceId = OWN_ID,
            body = { """{"MediaSources":[],"ErrorCode":"NoCompatibleStream","PlaySessionId":""}""" },
        )
        assertThrows(Exception::class.java) { open(server.repository(device, UHD, FULL_HD), version = OWN_ID) }
        assertEquals(listOf(OWN_ID), server.asked.map { it.mediaSourceId })
        assertNull(null)
        assertFalse(server.asked.isEmpty())
    }

    private fun open(repository: PlaybackRepository, audio: Int? = null, version: String? = null): PlaybackSource =
        runBlocking { repository.open(FakePlaybackServer.ITEM, 0, audio, null, versionId = version) }

    private companion object {
        const val AUTO = 120_000_000
        const val OWN_ID = "0123456789abcdef0123456789abcdef"
        val UHD = 3840 to 2160
        val FULL_HD = 1920 to 1080

        val device = DeviceCapabilities(
            h264 = VideoCodecSupport(4096, 4096, maxLevel = 52, tenBit = false),
            hevc = VideoCodecSupport(4096, 4096, maxLevel = 153, tenBit = true),
            av1 = VideoCodecSupport(3840, 3840, maxLevel = null, tenBit = true),
            vp9 = VideoCodecSupport(4096, 4096, maxLevel = null, tenBit = true),
            otherVideoCodecs = setOf("vp8", "mpeg2video", "vc1", "mpeg4"),
            audioCodecs = setOf("aac", "mp3", "mp2", "flac", "opus", "vorbis", "ac3", "eac3", "dts", "dca", "truehd"),
            maxAudioChannels = 8,
            passthroughAudio = setOf("ac3", "eac3", "truehd"),
            dtsHdPassthrough = false,
            hdr = setOf(HdrType.Hdr10, HdrType.Hdr10Plus, HdrType.Hlg),
            dolbyVisionProfiles = setOf(4, 5, 8),
        )
    }
}
