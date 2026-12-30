// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.Track
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackMethod
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackPosition
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.data.playback.SubtitleDelivery
import io.github.glacier_jellyfin.androidtv.core.data.settings.MaxBitrate
import io.github.glacier_jellyfin.androidtv.core.data.settings.PlaybackSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsState
import io.github.glacier_jellyfin.androidtv.core.data.settings.profileKey
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.MediaCapabilityDetector
import io.github.mbustos27.nixie.tv.data.play.DisplayPanel
import io.github.mbustos27.nixie.tv.data.play.SubtitleDeliveries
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
import org.junit.Assert.assertFalse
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

    // TV 1.5.2: a picture subtitle (PGS) Silo has as a sidecar file. The TV can't read that file; 1.5.0 listed it as a
    // file all the same, and picking it showed nothing, silently. Glacier's index 5 is the sidecar.

    @Test
    fun `a picture sidecar is listed as burned in, never as a file`() = runBlocking {
        rig.fake.sidecarCodec = "hdmv_pgs_subtitle"
        rig.fake.delivery = SiloDeliveries.REMUX_PROGRESSIVE // not the original file (1.5.3: there the player looks)
        val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)

        val picture = source.subtitles.single { it.track.index == 5 }
        assertEquals(SubtitleDelivery.BurnIn, picture.delivery)
        assertNull("no address the player could side-load", picture.url)
        assertNull(source.subtitleIndex)
        assertFalse(source.subtitleNotShown)
        assertEquals(
            "the text tracks inside the file stay as they were",
            listOf(SubtitleDelivery.Embedded, SubtitleDelivery.Embedded),
            source.subtitles.filter { it.track.index != 5 }.map { it.delivery },
        )
    }

    @Test
    fun `a text sidecar stays a file, picked or not`() = runBlocking {
        val playback = repository(rig.signIn())
        val picked = playback.open(film, 0, audioIndex = null, subtitleIndex = 5, versionId = null)

        val text = picked.subtitles.single { it.track.index == 5 }
        assertEquals(SubtitleDelivery.External, text.delivery)
        assertTrue(text.url!!.startsWith(rig.silo.address + "/api/v2/stream/"))
        assertEquals(5, picked.subtitleIndex)
        assertFalse(picked.subtitleNotShown)
        assertEquals(1, rig.fake.starts.size)
    }

    @Test
    fun `picking a picture sidecar that Silo burns in shows it`() = runBlocking {
        rig.fake.sidecarCodec = "hdmv_pgs_subtitle"
        rig.fake.sidecarAnswer = SiloPlayFake.SIDECAR_BURN
        val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = 5, versionId = null)

        assertEquals(5, source.subtitleIndex)
        assertEquals(SubtitleDelivery.BurnIn, source.subtitles.single { it.track.index == 5 }.delivery)
        assertFalse(source.subtitleNotShown)
        assertEquals(1, rig.fake.starts.size)
    }

    @Test
    fun `Silo can't burn a picture sidecar in - the title plays without it, says so, and asks once more only`() =
        runBlocking {
            rig.fake.sidecarCodec = "hdmv_pgs_subtitle"
            rig.fake.sidecarAnswer = SiloPlayFake.SIDECAR_REFUSE
            val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = 5, versionId = null)

            assertTrue(source.subtitleNotShown)
            assertNull("nothing shows, so nothing is marked as showing", source.subtitleIndex)
            assertEquals("the refused start, then one without subtitles", 2, rig.fake.starts.size)
            assertNull(rig.fake.starts.last()["subtitle_track_index"])
        }

    @Test
    fun `the same when it is picked while the title plays - a refused replan, then one start`() = runBlocking {
        rig.fake.sidecarCodec = "hdmv_pgs_subtitle"
        rig.fake.sidecarAnswer = SiloPlayFake.SIDECAR_REFUSE
        val playback = repository(rig.signIn())
        val playing = playback.open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)
        assertTrue(playback.nixieSilo.carryOver(playing, 9_000))

        val source = playback.open(film, 9_000, audioIndex = null, subtitleIndex = 5, versionId = null)

        assertTrue(source.subtitleNotShown)
        assertNull(source.subtitleIndex)
        assertEquals(1, rig.fake.sessions.getValue(playing.playSessionId!!).replans.size)
        assertEquals("the first start, then one without subtitles", 2, rig.fake.starts.size)
    }

    @Test
    fun `a plan that shows a picture sidecar as a file - said, and marked off`() = runBlocking {
        rig.fake.sidecarCodec = "hdmv_pgs_subtitle"
        rig.fake.delivery = SiloDeliveries.REMUX_HLS // not the original file (1.5.3: there the player looks)
        val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = 5, versionId = null)

        assertTrue(source.subtitleNotShown)
        assertNull(source.subtitleIndex)
        // TV 1.5.3: asked once more, on the same session, with an offer that shows no picture subtitles on the TV
        assertEquals(1, rig.fake.starts.size)
        assertEquals(1, rig.fake.sessions.getValue(source.playSessionId!!).replans.size)
    }

    // TV 1.5.3 (the owner's TV against a real Silo, 2026-12-28): the original file plays (original_http) and the
    // subtitle Silo shows by itself (plan mode "render") is a picture stream of that file, listed as a sidecar. 1.5.2
    // said "can't be shown" at the start. Glacier's 3 and 4 are the streams inside the file, Silo's ordinals 1 and 2.

    private fun insideAsSidecars(first: String, second: String? = null) {
        rig.fake.embeddedCodec = first
        rig.fake.secondEmbeddedCodec = second
        rig.fake.embeddedMode = "render"
        rig.fake.embeddedDelivery = "sidecar"
    }

    @Test
    fun `a picture subtitle of the original file that Silo lists as a sidecar is read from the file`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.defaultSubtitle = 1
        val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)

        assertEquals(PlaybackMethod.DirectPlay, source.method)
        assertEquals("the one Silo shows", 3, source.subtitleIndex)
        assertFalse(source.subtitleNotShown)
        val inside = source.subtitles.filter { it.track.index != 5 }
        assertEquals(listOf(SubtitleDelivery.Embedded, SubtitleDelivery.Embedded), inside.map { it.delivery })
        assertEquals("no file is side-loaded for them", listOf(null, null), inside.map { it.url })
        assertEquals(0, source.subtitleOrdinal(3))
        assertEquals(1, source.subtitleOrdinal(4))
        assertEquals("nothing is asked twice", 1, rig.fake.starts.size)
        assertTrue(rig.fake.sessions.getValue(source.playSessionId!!).replans.isEmpty())
    }

    @Test
    fun `its place among the file's streams counts the text ones Silo sends as files`() = runBlocking {
        insideAsSidecars("subrip", second = "hdmv_pgs_subtitle")
        val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = 4, versionId = null)

        assertEquals(4, source.subtitleIndex)
        assertEquals(SubtitleDelivery.External, source.subtitles.single { it.track.index == 3 }.delivery)
        assertEquals(SubtitleDelivery.Embedded, source.subtitles.single { it.track.index == 4 }.delivery)
        assertEquals("the second subtitle stream of the file, as Media3 lists them", 1, source.subtitleOrdinal(4))
    }

    @Test
    fun `subtitles kept off ask for none, and nothing is said`() = runBlocking {
        rig.fake.sidecarCodec = "hdmv_pgs_subtitle"
        rig.fake.defaultSubtitle = 0
        val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = -1, versionId = null)

        assertNull(source.subtitleIndex)
        assertFalse(source.subtitleNotShown)
        assertEquals(1, rig.fake.starts.size)
        assertTrue(rig.fake.sessions.getValue(source.playSessionId!!).replans.isEmpty())
    }

    // The review (M1): what a real Silo says about where a subtitle comes from is not known, so nothing rests on it.
    // Whenever the original file plays, every picture subtitle is one the player looks for among the file's tracks.

    @Test
    fun `on the original file every picture subtitle is looked for in the file, whatever Silo says of its source`() =
        runBlocking {
            insideAsSidecars("hdmv_pgs_subtitle")
            rig.fake.embeddedSource = "stored"
            rig.fake.sidecarCodec = "dvd_subtitle" // Silo calls this one external, and the file's list a sidecar
            rig.fake.defaultSubtitle = 1
            val playback = repository(rig.signIn())
            val source = playback.open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)

            assertEquals(3, source.subtitleIndex)
            assertFalse(source.subtitleNotShown)
            assertEquals(
                listOf(SubtitleDelivery.Embedded, SubtitleDelivery.Embedded, SubtitleDelivery.Embedded),
                source.subtitles.map { it.delivery },
            )
            val pictures = source.nixieFilePictures!!
            assertEquals(listOf(3, 4, 5), pictures.map { it.index })
            assertEquals(listOf("eng", "ger", "spa"), pictures.map { it.language })
            assertEquals(
                "the plan's stream_index, where it gives one",
                listOf(3, 4, null),
                pictures.map { it.streamIndex },
            )
            assertEquals("the hint is only a hint", listOf(true, true, false), pictures.map { it.hinted })
            assertEquals(1, rig.fake.starts.size)
        }

    @Test
    fun `text subtitles and other streams are not such candidates`() = runBlocking {
        insideAsSidecars("subrip", second = "hdmv_pgs_subtitle")
        val playback = repository(rig.signIn())
        val original = playback.open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)
        assertEquals(listOf(4), original.nixieFilePictures!!.map { it.index })
        playback.discard(original)

        rig.fake.delivery = SiloDeliveries.REMUX_HLS
        val remux = playback.open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)
        assertNull("only the original file has its own streams", remux.nixieFilePictures)
    }

    // The review (M2): the burn-in ask is an extra. Whatever goes wrong with it, the title plays without the
    // subtitle from the same position and says so, as 1.5.2 did.

    @Test
    fun `an error on the burn-in ask does not end the play`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.delivery = SiloDeliveries.REMUX_HLS
        rig.fake.defaultSubtitle = 1
        rig.fake.failNext("replan", FakeSilo.problem(422, "invalid_request"))
        val playback = repository(rig.signIn())
        val source = playback.open(film, 42_000, audioIndex = null, subtitleIndex = null, versionId = null)

        assertTrue(source.subtitleNotShown)
        assertNull(source.subtitleIndex)
        assertEquals("the first start, then one more", 2, rig.fake.starts.size)
        assertEquals(
            "from the same position",
            "42.0",
            rig.fake.starts.last().getValue("start_position").jsonPrimitive.content,
        )
        waitFor("the first session is stopped") { rig.fake.sessions.values.count { !it.stopped } == 1 }
    }

    @Test
    fun `the same when the player asked for the burn-in and the ask fails`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.defaultSubtitle = 1
        val playback = repository(rig.signIn())
        val first = playback.open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)
        assertTrue(playback.nixieSilo.burnPictures(first))
        assertTrue(playback.nixieSilo.carryOver(first, 9_000))
        rig.fake.failNext("replan", FakeSilo.problem(422, "invalid_request"))
        val source = playback.open(film, 9_000, audioIndex = null, subtitleIndex = 3, versionId = null)

        assertTrue(source.subtitleNotShown)
        assertNull(source.subtitleIndex)
        assertEquals(2, rig.fake.starts.size)
    }

    // The review (a): Silo may answer the burn-in ask with a plan that shows no subtitle. That is "not shown" too:
    // said, and never taken for the viewer turning subtitles off.

    @Test
    fun `a burn-in ask answered with no subtitle is said, not taken for subtitles off`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.delivery = SiloDeliveries.REMUX_HLS
        rig.fake.defaultSubtitle = 1
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_OFF
        val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)

        assertNull(source.subtitleIndex)
        assertTrue(source.subtitleNotShown)
        assertEquals(1, rig.fake.starts.size)
    }

    // The player may not list the file's picture track after all (it tells: burnPictures). Then, and only then, the
    // subtitle is asked for as a burn-in, on the same session.

    @Test
    fun `a file's picture subtitle the player can't reach is asked for as a burn-in, once`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.defaultSubtitle = 1
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_BURN
        val playback = repository(rig.signIn())
        val first = playback.open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)
        assertEquals(SubtitleDelivery.Embedded, first.subtitles.single { it.track.index == 3 }.delivery)

        assertTrue(playback.nixieSilo.burnPictures(first))
        assertFalse("only once for a play", playback.nixieSilo.burnPictures(first))
        assertTrue(playback.nixieSilo.carryOver(first, 9_000))
        val source = playback.open(film, 9_000, audioIndex = null, subtitleIndex = 3, versionId = null)

        assertEquals(3, source.subtitleIndex)
        assertFalse(source.subtitleNotShown)
        assertEquals(SubtitleDelivery.BurnIn, source.subtitles.single { it.track.index == 3 }.delivery)
        assertEquals(1, rig.fake.starts.size)
        val replan = rig.fake.sessions.getValue(source.playSessionId!!).replans.single()
        assertEquals(SiloReplans.TRACK, replan.getValue("operation").jsonPrimitive.content)
        assertEquals("no picture subtitles offered", setOf("false"), bitmapOffers(replan).toSet())
    }

    @Test
    fun `Silo plans the file again for it - said, and nothing more is asked`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.defaultSubtitle = 1
        val playback = repository(rig.signIn())
        val first = playback.open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)
        assertTrue(playback.nixieSilo.burnPictures(first))
        assertTrue(playback.nixieSilo.carryOver(first, 9_000))
        val source = playback.open(film, 9_000, audioIndex = null, subtitleIndex = 3, versionId = null)

        assertTrue(source.subtitleNotShown)
        assertNull("not selected from the file a second time", source.subtitleIndex)
        assertEquals(1, rig.fake.starts.size)
        assertEquals(1, rig.fake.sessions.getValue(source.playSessionId!!).replans.size)
    }

    // Not the original file (a remux over HLS carries no subtitles inside): the stream is asked for again on the same
    // session, with an offer that shows no picture subtitles on the TV, so Silo burns it in or says it can't.

    private fun bitmapOffers(request: kotlinx.serialization.json.JsonObject): List<String> =
        (request.getValue("client_playback_context") as kotlinx.serialization.json.JsonObject)
            .getValue("deliveries").let { it as kotlinx.serialization.json.JsonObject }.values.flatMap { delivery ->
                val subtitles = (delivery as kotlinx.serialization.json.JsonObject).getValue("subtitles")
                    as kotlinx.serialization.json.JsonObject
                listOf("embedded_bitmap", "sidecar_bitmap").map { subtitles.getValue(it).jsonPrimitive.content }
            }

    @Test
    fun `a picture subtitle that is not in the played stream is asked for again as a burn-in, and shows`() =
        runBlocking {
            insideAsSidecars("hdmv_pgs_subtitle")
            rig.fake.delivery = SiloDeliveries.REMUX_HLS
            rig.fake.defaultSubtitle = 1
            rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_BURN
            val playback = repository(rig.signIn())
            val source = playback.open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)

            assertEquals(3, source.subtitleIndex)
            assertFalse(source.subtitleNotShown)
            assertEquals(SubtitleDelivery.BurnIn, source.subtitles.single { it.track.index == 3 }.delivery)
            assertEquals("the same session", 1, rig.fake.starts.size)
            val replan = rig.fake.sessions.getValue(source.playSessionId!!).replans.single()
            assertEquals(SiloReplans.TRACK, replan.getValue("operation").jsonPrimitive.content)
            assertEquals("no picture subtitles offered", setOf("false"), bitmapOffers(replan).toSet())
            assertTrue("the first ask offered them inside a file", "true" in bitmapOffers(rig.fake.starts.single()))
        }

    @Test
    fun `Silo refuses that burn-in - the title plays without the subtitle, and says so`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.delivery = SiloDeliveries.REMUX_HLS
        rig.fake.defaultSubtitle = 1
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_REFUSE
        val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = null, versionId = null)

        assertTrue(source.subtitleNotShown)
        assertNull(source.subtitleIndex)
        assertEquals("the first start, its refused burn-in, then one start more", 2, rig.fake.starts.size)
        waitFor("the first session is stopped") { rig.fake.sessions.values.count { !it.stopped } == 1 }
        assertFalse(rig.fake.sessions.getValue(source.playSessionId!!).stopped)
    }

    // TV 1.5.4: a show's kept picture subtitle. The last episode told what Silo makes of it, so the next one asks once.

    private val pictureTrack = Track(index = 3, language = "eng", codec = "hdmv_pgs_subtitle", channels = null)

    private suspend fun PlaybackRepository.episode(kept: Boolean): PlaybackSource {
        nixiePictures.opens(film, "show", pictureTrack, kept)
        return open(film, 0, audioIndex = null, subtitleIndex = 3, versionId = null)
    }

    private fun replansOf(source: PlaybackSource) = rig.fake.sessions.getValue(source.playSessionId!!).replans

    @Test
    fun `the next episode's kept picture subtitle is asked for as a burn-in from the start`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.delivery = SiloDeliveries.REMUX_HLS
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_BURN
        val playback = repository(rig.signIn())
        val first = playback.episode(kept = true)
        assertEquals("the first one: as usual, then as a burn-in", 1, replansOf(first).size)
        playback.reportStopped(first, 0)

        val second = playback.episode(kept = true)
        assertEquals(3, second.subtitleIndex)
        assertEquals("one ask", 0, replansOf(second).size)
        assertEquals(setOf("false"), bitmapOffers(rig.fake.starts.last()).toSet())
        playback.reportStopped(second, 0)

        val picked = playback.episode(kept = false)
        assertEquals("a pick of the viewer's is asked for in full", 1, replansOf(picked).size)
        assertTrue("true" in bitmapOffers(rig.fake.starts.last()))
    }

    @Test
    fun `one Silo can't burn in is not asked for as a burn-in again at the next episode`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.delivery = SiloDeliveries.REMUX_HLS
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_REFUSE
        val playback = repository(rig.signIn())
        val first = playback.episode(kept = true)
        assertTrue(first.subtitleNotShown)
        assertEquals("a start, its refused burn-in, a start without", 2, rig.fake.starts.size)
        playback.reportStopped(first, 0)

        val second = playback.episode(kept = true)
        assertTrue("still said", second.subtitleNotShown)
        assertEquals("one start", 3, rig.fake.starts.size)
        assertEquals("and no burn-in ask", 0, replansOf(second).size)
        playback.reportStopped(second, 0)

        // the file itself plays this time: the subtitle is read from it, whatever the last episode came to
        rig.fake.delivery = SiloDeliveries.ORIGINAL
        val third = playback.episode(kept = true)
        assertEquals(3, third.subtitleIndex)
        assertFalse(third.subtitleNotShown)
    }

    @Test
    fun `a burn-in ask that failed for another reason is asked again at the next episode`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.delivery = SiloDeliveries.REMUX_HLS
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_BURN
        rig.fake.failNext("replan", FakeSilo.problem(422, "invalid_request"))
        val playback = repository(rig.signIn())
        val first = playback.episode(kept = true)
        assertTrue(first.subtitleNotShown)
        playback.reportStopped(first, 0)

        assertEquals(3, playback.episode(kept = true).subtitleIndex)
    }

    // The 1.5.4 review, A: a stall's rung needed the burn-in, not the show's files.
    @Test
    fun `a burn-in at a lower rung is not the next episode's when its original fits`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_BURN
        val playback = repository(rig.signIn())
        playback.nixieKeepBudget(2_500_000)
        rig.fake.autoRung = "720p"
        val held = playback.episode(kept = true)
        val burned = held.subtitles.single { it.track.index == 3 }
        assertEquals("burned in at the rung", SubtitleDelivery.BurnIn, burned.delivery)
        playback.reportStopped(held, 0)

        playback.nixieKeepBudget(50_000_000)
        rig.fake.autoRung = null
        val next = playback.episode(kept = true)
        assertTrue("the usual ask", "true" in bitmapOffers(rig.fake.starts.last()))
        assertEquals(PlaybackMethod.DirectPlay, next.method)
        assertEquals(SubtitleDelivery.Embedded, next.subtitles.single { it.track.index == 3 }.delivery)
    }

    // The 1.5.4 review, B: the next episode's start is a burn-in ask, and it fails.

    private suspend fun burnedShow(): PlaybackRepository {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.delivery = SiloDeliveries.REMUX_HLS
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_BURN
        val playback = repository(rig.signIn())
        playback.reportStopped(playback.episode(kept = true), 0)
        return playback
    }

    @Test
    fun `the next episode's burn-in start that fails is that start's failure, not a second start`() = runBlocking {
        val playback = burnedShow()
        val before = rig.fake.starts.size
        rig.fake.failNext("start", FakeSilo.problem(422, "invalid_request"))
        assertTrue(runCatching { playback.episode(kept = true) }.isFailure)
        assertEquals("nothing started without the subtitle", before, rig.fake.starts.size)
        assertEquals("and the next try has it", 3, playback.episode(kept = true).subtitleIndex)
    }

    @Test
    fun `the next episode can't be burned in - asked for as usual, and its own subtitle shows`() = runBlocking {
        val playback = burnedShow()
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_REFUSE
        rig.fake.delivery = SiloDeliveries.ORIGINAL
        val next = playback.episode(kept = true)
        assertEquals(3, next.subtitleIndex)
        assertFalse(next.subtitleNotShown)
        assertEquals(SubtitleDelivery.Embedded, next.subtitles.single { it.track.index == 3 }.delivery)
    }

    // The 1.5.4 review, G: the burn-in ask finds the session ended, and a new one answers it.
    @Test
    fun `a session lost in the burn-in ask - the new play's next audio track is one replan too`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.delivery = SiloDeliveries.REMUX_HLS
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_BURN
        rig.fake.failNext("replan", FakeSilo.problem(404, "not_found"))
        val playback = repository(rig.signIn())
        val first = playback.open(film, 0, audioIndex = 1, subtitleIndex = 3, versionId = null)
        assertEquals("a new session", 2, rig.fake.starts.size)
        assertEquals(SubtitleDelivery.BurnIn, first.subtitles.single { it.track.index == 3 }.delivery)
        assertTrue(playback.nixieSilo.carryOver(first, 9_000))

        val second = playback.open(film, 9_000, audioIndex = 2, subtitleIndex = 3, versionId = null)
        assertEquals("one, not two", 1, replansOf(second).size)
        assertEquals(3, second.subtitleIndex)
    }

    // TV 1.5.4 (the 1.5.3 review, S3): a burned-in picture subtitle, then another rung or audio track: one replan.

    @Test
    fun `another audio track with a burned-in picture subtitle is one replan`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.delivery = SiloDeliveries.REMUX_HLS // the container: no audio track brings the file back
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_BURN
        val playback = repository(rig.signIn())
        val first = playback.open(film, 0, audioIndex = 1, subtitleIndex = 3, versionId = null)
        assertEquals(1, replansOf(first).size)
        assertTrue(playback.nixieSilo.carryOver(first, 9_000))

        val second = playback.open(film, 9_000, audioIndex = 2, subtitleIndex = 3, versionId = null)
        assertEquals("one more, not two", 2, replansOf(second).size)
        assertEquals(3, second.subtitleIndex)
        assertEquals(2, second.audioIndex)
        assertEquals(SubtitleDelivery.BurnIn, second.subtitles.single { it.track.index == 3 }.delivery)
    }

    @Test
    fun `a lower rung is one replan, and the full quality brings the file and its own subtitle back`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.withoutBitmap = SiloPlayFake.SIDECAR_BURN
        val playback = repository(rig.signIn())
        val file = playback.open(film, 0, audioIndex = null, subtitleIndex = 3, versionId = null)
        assertEquals("the file itself", 0, replansOf(file).size)
        playback.nixieKeepBudget(2_500_000)
        assertTrue(playback.nixieSilo.carryOver(file, 4_000))
        val capped = playback.open(film, 4_000, audioIndex = null, subtitleIndex = 3, versionId = null)
        assertEquals("a rung, then with the subtitle burned in", 2, replansOf(capped).size)

        playback.nixieKeepBudget(1_200_000)
        assertTrue(playback.nixieSilo.carryOver(capped, 9_000))
        val lower = playback.open(film, 9_000, audioIndex = null, subtitleIndex = 3, versionId = null)
        assertEquals("one more, not two", 3, replansOf(lower).size)
        assertEquals(SubtitleDelivery.BurnIn, lower.subtitles.single { it.track.index == 3 }.delivery)

        playback.nixieKeepBudget(50_000_000)
        assertTrue(playback.nixieSilo.carryOver(lower, 19_000))
        val full = playback.open(film, 19_000, audioIndex = null, subtitleIndex = 3, versionId = null)
        assertEquals(PlaybackMethod.DirectPlay, full.method)
        assertEquals(SubtitleDelivery.Embedded, full.subtitles.single { it.track.index == 3 }.delivery)
        assertEquals(4, replansOf(full).size)
    }

    // TV 1.5.4 (S4): an administrator's end of the play in the middle of the burn-in ask is no word on the subtitle.
    @Test
    fun `a play an administrator ends during the burn-in ask is not started again`() = runBlocking {
        insideAsSidecars("hdmv_pgs_subtitle")
        rig.fake.delivery = SiloDeliveries.REMUX_HLS
        rig.fake.failNext("replan", FakeSilo.problem(410, "playback_session_ended"))
        val refused = runCatching {
            repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = 3, versionId = null)
        }.exceptionOrNull()

        assertEquals(SiloRefusal.AdminEnded, (refused as SiloPlayRefused).kind)
        assertEquals(1, rig.fake.starts.size)
    }

    // The review: only a picture subtitle that comes as a separate file can't show. One inside the file is drawn by the
    // player as in 1.5.0, whatever word the plan has for it (the live Silo answers "render").

    @Test
    fun `a picture subtitle inside the file shows, with the mode the live Silo answers`() = runBlocking {
        rig.fake.embeddedCodec = "hdmv_pgs_subtitle"
        rig.fake.embeddedMode = "render"
        val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = 3, versionId = null)

        assertEquals(3, source.subtitleIndex)
        assertFalse(source.subtitleNotShown)
        assertEquals(SubtitleDelivery.Embedded, source.subtitles.single { it.track.index == 3 }.delivery)
    }

    @Test
    fun `a picture subtitle with words Nixie doesn't know still counts as shown, as in 1_5_0`() = runBlocking {
        rig.fake.embeddedCodec = "hdmv_pgs_subtitle"
        rig.fake.embeddedMode = "a_new_mode"
        rig.fake.embeddedDelivery = "a_new_delivery"
        val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = 3, versionId = null)

        assertEquals(3, source.subtitleIndex)
        assertFalse(source.subtitleNotShown)
    }

    // The review: a start can't say "subtitles off", so the start without the subtitle leaves the choice to Silo. When
    // Silo then picks the refused one itself, that second refusal is the play's failure: nothing is asked a third time.

    @Test
    fun `Silo refuses its own default too - a refusal after two starts, no third`() = runBlocking {
        rig.fake.sidecarCodec = "hdmv_pgs_subtitle"
        rig.fake.sidecarAnswer = SiloPlayFake.SIDECAR_REFUSE
        rig.fake.sidecarIsDefault = true
        val refused = runCatching {
            repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = 5, versionId = null)
        }.exceptionOrNull()

        assertTrue(refused is SiloPlayRefused)
        assertEquals(SubtitleDeliveries.SILO_CANNOT_BURN, (refused as SiloPlayRefused).reason)
        assertEquals(2, rig.fake.starts.size)
        assertTrue("no session is left behind", rig.fake.sessions.isEmpty())
    }

    @Test
    fun `TV 1_5_5 - subtitles Silo refuses for another reason - it plays without them and says so`() = runBlocking {
        rig.fake.sidecarCodec = "srt"
        rig.fake.sidecarAnswer = SiloPlayFake.SIDECAR_REFUSE
        rig.fake.refusal = "subtitle_track_unavailable"
        val source = repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = 5, versionId = null)

        assertNull(source.subtitleIndex)
        assertTrue(source.subtitleNotShown)
        assertTrue(source.nixieSubtitleRefused)
        assertEquals(2, rig.fake.starts.size)
        assertEquals("the refused session is not left behind", 1, rig.fake.sessions.size)
    }

    @Test
    fun `TV 1_5_5 - the same when they are picked while the title plays`() = runBlocking {
        rig.fake.sidecarCodec = "srt"
        val playback = repository(rig.signIn())
        val first = playback.open(film, 0, audioIndex = null, subtitleIndex = -1, versionId = null)
        assertTrue(playback.nixieSilo.carryOver(first, 9_000))
        rig.fake.sidecarAnswer = SiloPlayFake.SIDECAR_REFUSE
        rig.fake.refusal = "subtitle_artifact_unavailable"
        val source = playback.open(film, 9_000, audioIndex = null, subtitleIndex = 5, versionId = null)

        assertTrue(source.nixieSubtitleRefused)
        assertNull(source.subtitleIndex)
        val from = rig.fake.starts.last()["start_position"]!!.jsonPrimitive.content.toDouble()
        assertEquals("from where it was", 9.0, from, 0.01)
    }

    @Test
    fun `a refusal of the subtitles without them too stays a refusal, after two starts`() = runBlocking {
        rig.fake.terminal = "subtitle_track_unavailable"
        val refused = runCatching {
            repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = 5, versionId = null)
        }.exceptionOrNull()

        assertTrue(refused is SiloPlayRefused)
        assertEquals(2, rig.fake.starts.size)
    }

    @Test
    fun `a refusal of anything else is not asked again without the subtitle`() = runBlocking {
        rig.fake.terminal = "stream_limit_reached"
        val refused = runCatching {
            repository(rig.signIn()).open(film, 0, audioIndex = null, subtitleIndex = 5, versionId = null)
        }.exceptionOrNull()

        assertEquals(SiloRefusal.StreamLimit, (refused as SiloPlayRefused).kind)
        assertEquals(1, rig.fake.starts.size)
    }
}
