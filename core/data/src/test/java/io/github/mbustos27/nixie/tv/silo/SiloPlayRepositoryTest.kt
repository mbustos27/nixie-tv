// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackMethod
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackPosition
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.MaxBitrate
import io.github.glacier_jellyfin.androidtv.core.data.settings.PlaybackSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsState
import io.github.glacier_jellyfin.androidtv.core.data.settings.profileKey
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.MediaCapabilityDetector
import io.github.mbustos27.nixie.tv.data.play.DisplayPanel
import io.github.mbustos27.nixie.tv.data.watchnext.WatchNextProgress
import io.github.mbustos27.nixie.tv.silo.SiloPlayRig.Companion.waitFor
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1 (D): Glacier's PlaybackRepository on a Silo profile goes to Silo's own protocol through its `// Nixie` hooks:
 * the open is a v3 start, the reports are sequenced samples and a DELETE, the markers are the skips, and nothing
 * reaches the profile's Jellyfin client (the tripwire stays quiet). Glacier's own playback tests stay as they were.
 */
class SiloPlayRepositoryTest {
    private val rig = SiloPlayRig()
    private val listen = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val film = SiloIds.compat(SiloIdKind.Item, "movie-tmdb-603")

    @After
    fun tearDown() {
        listen.cancel()
        rig.close()
    }

    private fun repository(silo: SiloSession, maxBitrate: MaxBitrate = MaxBitrate.Auto): PlaybackRepository {
        val profiles = mapOf(
            profileKey(
                silo.serverId,
                silo.userId.toString(),
            ) to ProfileSettings(playback = PlaybackSettings(maxBitrate = maxBitrate)),
        )
        val settings = SettingsRepository(SiloPlayRig.MemoryStore(SettingsState(profiles = profiles)), rig.manager)
        val detector = mockk<MediaCapabilityDetector> {
            every { capabilities } returns SiloPlayRig.DEVICE
            every { iec61937() } returns false
            every { hdmiEncodings() } returns emptySet()
        }
        return PlaybackRepository(
            rig.manager,
            detector,
            settings,
            ServerPreferencesRepository(rig.manager),
            rig.jellyfin,
            DisplayPanel(modeSize = { 3840 to 2160 }, uiSize = { 1920 to 1080 }),
        )
    }

    @Test
    fun `on a Silo profile the player's playback is Silo's own, and nothing reaches the Jellyfin client`() =
        runBlocking {
            val silo = rig.signIn()
            val playback = repository(silo, MaxBitrate.M20)
            val positions = CopyOnWriteArrayList<WatchNextProgress>()
            val stopped = CopyOnWriteArrayList<UUID>()
            listen.launch { playback.nixieProgress.collect { positions += it } }
            listen.launch { playback.stopped.collect { stopped += it } }

            val source = playback.open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)
            val start = rig.fake.starts.single()
            val cap = start.getValue("bandwidth_cap_kbps").jsonPrimitive.long
            assertEquals("the bitrate setting is the cap", 20_000L, cap)
            assertEquals(PlaybackMethod.DirectPlay, source.method)
            assertTrue(playback.nixieSilo.plays(source))
            assertNull("no sessions read on Silo", playback.transcodeStatus(source))
            assertNull("no Jellyfin link test", playback.probeBudget())
            assertEquals(2, playback.segments(film).size)

            val play = rig.fake.sessions.getValue(source.playSessionId!!)
            playback.reportStart(source, PlaybackPosition(12_000, paused = false))
            // two at once may cross (the later wins: stale_sample)
            waitFor("the first sample") { play.lastSequence == 1L }
            playback.reportProgress(source, PlaybackPosition(22_000, paused = false))
            waitFor("two samples") { play.lastSequence == 2L }
            waitFor("Watch Next hears them") { positions.size == 2 }
            playback.reportStopped(source, 30_000)
            waitFor("the stop") { play.stops.size == 1 }
            waitFor("the rows hear of it") { stopped == listOf(film) }
            playback.discard(source)

            // ServerPreferencesRepository reads its user at sign-in (GET /Users/Me): stream E's hook, not playback's
            val playbacks = SiloTripwire.trips.filterNot { it == "GET /Users/Me" }
            assertEquals("nothing of playback reached the Jellyfin client", emptyList<String>(), playbacks)
        }
}
