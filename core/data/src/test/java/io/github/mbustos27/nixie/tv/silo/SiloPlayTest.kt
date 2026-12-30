// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackMethod
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackPosition
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.data.playback.SegmentKind
import io.github.glacier_jellyfin.androidtv.core.data.playback.SubtitleDelivery
import io.github.mbustos27.nixie.tv.data.watchnext.WatchNextProgress
import io.github.mbustos27.nixie.tv.silo.SiloPlayRig.Companion.offer
import io.github.mbustos27.nixie.tv.silo.SiloPlayRig.Companion.waitFor
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * TV 1.1 (D): playback on Silo's protocol v3 against [SiloPlayFake]: the start (signed URLs, `start_position` always),
 * the plan as Glacier's source, sequenced progress, the heartbeat (paused too, never before the player's first
 * position), the stop (one `stop_id`, retried, no sample after it), the replans (seek, track, quality), a session Silo
 * ended (restarted once; an administrator's left alone), the link before it runs out, and the refusals.
 */
class SiloPlayTest {
    private val rig = SiloPlayRig()
    private val fake = rig.fake
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val progress = CopyOnWriteArrayList<WatchNextProgress>()
    private val stopped = CopyOnWriteArrayList<UUID>()

    /** How many watched marks Silo had taken each time a play's end was told ([stopped]). */
    private val marksWhenTold = CopyOnWriteArrayList<Int>()

    /** Time moved on for the play's clock (ms): the link's half, the pre-start wait, a given-back open's wait. */
    private val shift = AtomicLong()
    private val playback = SiloPlayback(
        scope,
        { progress += it },
        {
            marksWhenTold += fake.watchedMarks.get()
            stopped += it
        },
    ).apply {
        now = { System.currentTimeMillis() + shift.get() }
        heartbeatMs = 60_000
        startBudgetMs = 4_000
        stopBudgetMs = 4_000
    }
    private val film = SiloIds.compat(SiloIdKind.Item, "movie-tmdb-603")
    private val fileGuid = SiloIds.compat(SiloIdKind.MediaSource, "4242").toString().replace("-", "")

    @After
    fun tearDown() {
        scope.cancel()
        rig.close()
    }

    private fun ask(
        startMs: Long = 0,
        audio: Int? = null,
        subtitle: Int? = null,
        version: String? = null,
        budget: Int? = null,
    ) = SiloOpen(film, startMs, audio, subtitle, version, offer(), budget)

    private fun session(source: PlaybackSource) = fake.sessions.getValue(source.playSessionId!!)

    private fun JsonObject.num(name: String) = getValue(name).jsonPrimitive.double

    @Test
    fun `a start asks for signed URLs and sends its start position, 0 too`() = runBlocking {
        val silo = rig.signIn()
        val source = playback.open(silo, ask(startMs = 0))
        val body = fake.starts.single()
        assertEquals("start_position is sent at 0", 0.0, body.num("start_position"), 0.0)
        assertEquals(3, body.getValue("protocol_version").jsonPrimitive.int)
        assertEquals("p-main", body.getValue("profile_id").jsonPrimitive.content)
        assertEquals(fake.installation, body.getValue("installation_id").jsonPrimitive.content)
        assertEquals("4242", body.getValue("file_id").jsonPrimitive.content)
        assertEquals("auto", body.getValue("quality_preference").jsonPrimitive.content)
        assertFalse("no cap at Auto", "bandwidth_cap_kbps" in body)
        assertFalse("Silo chooses the version when none was named", "allow_alternate_versions" in body)
        val deliveries = body.getValue("client_playback_context").jsonObject.getValue("deliveries").jsonObject
        assertEquals(setOf("original_http", "progressive", "hls"), deliveries.keys)
        deliveries.values.forEach {
            assertFalse(
                "signed URLs only",
                it.jsonObject.getValue("auth_header_refresh").jsonPrimitive.boolean,
            )
        }
        assertEquals(
            listOf("hls"),
            deliveries.getValue("hls").jsonObject.getValue("containers").jsonArray.map { it.jsonPrimitive.content },
        )

        assertEquals(PlaybackMethod.DirectPlay, source.method)
        assertTrue("absolute on Silo's address", source.url.startsWith(rig.silo.address + "/api/v2/stream/"))
        assertTrue("the plan's signed reference, as it came", "?st=" in source.url)
        assertTrue("no session token for the player", source.headers.keys.none { it.equals("Authorization", true) })
        assertEquals(session(source).id, source.playSessionId)
        assertFalse(source.isHls)

        playback.open(silo, ask(startMs = 754_500, version = fileGuid))
        val second = fake.starts[1]
        assertEquals(754.5, second.num("start_position"), 0.0)
        assertFalse("the named file only", second.getValue("allow_alternate_versions").jsonPrimitive.boolean)
    }

    @Test
    fun `the plan is the player's source - tracks in Glacier's numbering, each subtitle as it comes`() = runBlocking {
        val silo = rig.signIn()
        // Glacier's numbering of the file: video 0, audio 1 and 2, embedded subtitles 3 and 4, the sidecar 5
        val source = playback.open(silo, ask(audio = 2, subtitle = 5))
        val body = fake.starts.single()
        assertEquals(1, body.getValue("audio_track_index").jsonPrimitive.int)
        assertEquals("file:4242:audio:1", body.getValue("audio_track_id").jsonPrimitive.content)
        assertEquals(
            "Silo's combined order: the sidecar first",
            0,
            body.getValue("subtitle_track_index").jsonPrimitive.int,
        )
        assertEquals(2, source.audioIndex)
        assertEquals(5, source.subtitleIndex)
        assertEquals(listOf(1, 2), source.audioTracks.map { it.index })
        assertEquals(listOf("eng", "ger"), source.audioTracks.map { it.language })
        val subtitles = source.subtitles.associateBy { it.track.index }
        assertEquals(SubtitleDelivery.Embedded, subtitles.getValue(3).delivery)
        assertEquals(SubtitleDelivery.Embedded, subtitles.getValue(4).delivery)
        assertEquals(SubtitleDelivery.External, subtitles.getValue(5).delivery)
        assertTrue(subtitles.getValue(5).url!!.startsWith(rig.silo.address + "/api/v2/stream/"))
        // F (live on the QA Silo): a sidecar carries no st and answers 401 to the player; the stream's st opens it
        val st = source.url.substringAfter('?').split('&').single { it.startsWith("st=") }
        assertTrue("the sidecar carries the stream's st", subtitles.getValue(5).url!!.endsWith("&$st"))
        assertTrue("all audio in the original file", source.allAudioInStream)
        assertEquals(listOf<String>(), source.file!!.transcodeReasons)
        assertEquals(4_000_000, source.streamBitrate)
    }

    @Test
    fun `progress takes the next sequence each time, and a conflict is sent once more under the next`() = runBlocking {
        val silo = rig.signIn()
        val source = playback.open(silo, ask())
        val play = session(source)
        playback.started(source, PlaybackPosition(5_000, paused = false))
        waitFor("the first sample") { play.lastSequence == 1L }
        playback.progress(source, PlaybackPosition(10_000, paused = false))
        waitFor("the second") { play.lastSequence == 2L }
        fake.conflicts.set(1)
        playback.progress(source, PlaybackPosition(15_000, paused = true))
        waitFor("the conflict sent again under the next sequence") { play.lastSequence == 4L }
        assertEquals(listOf(1L, 2L, 3L, 4L), play.samples.map { it.getValue("sequence").jsonPrimitive.long })
        assertEquals(15.0, play.samples.last().num("position"), 0.0)
        assertTrue(play.samples.last().getValue("is_paused").jsonPrimitive.boolean)
        waitFor("three positions for Watch Next") { progress.size == 3 }
    }

    @Test
    fun `the heartbeat reports paused too, from the player's first real position, never before it`() = runBlocking {
        playback.heartbeatMs = 40
        val silo = rig.signIn()
        val source = playback.open(silo, ask(startMs = 0))
        val play = session(source)
        delay(300)
        assertTrue("no sample before the player's first position (a start at 0)", play.samples.isEmpty())
        playback.started(source, PlaybackPosition(42_000, paused = true))
        waitFor("paused heartbeats") { play.samples.size >= 4 }
        assertTrue(
            "paused: the spot stays",
            play.samples.take(4).all { it.num("position") == 42.0 && it.getValue("is_paused").jsonPrimitive.boolean },
        )
        playback.progress(source, PlaybackPosition(60_000, paused = false))
        val before = play.samples.size
        waitFor("playing heartbeats") { play.samples.size >= before + 3 }
        assertTrue("playing: moved on from the player's last report", play.samples.last().num("position") > 60.0)
        assertTrue("Watch Next hears only the player's own", progress.size <= 2)
    }

    @Test
    fun `a stop is one DELETE with its stop_id, sent again while Silo is busy, and no sample goes after it`() =
        runBlocking {
            playback.heartbeatMs = 40
            fake.progressDelayMs = 60 // a heartbeat's sample is in flight when the stop begins
            val silo = rig.signIn()
            val source = playback.open(silo, ask())
            val play = session(source)
            playback.started(source, PlaybackPosition(30_000, paused = false))
            waitFor("heartbeats on their way") { play.samples.size >= 3 }
            fake.failNext("stop", FakeSilo.problem(503, "unavailable").copy(headers = mapOf("Retry-After" to "1")))
            playback.stopped(source, 31_000)
            repeat(5) {
                playback.progress(source, PlaybackPosition(32_000L + it, paused = false)) // the player, during the stop
                delay(100)
            }
            waitFor("the stop sent again") { rig.silo.count("DELETE /api/v2/playback/${play.id}") == 2 }
            val stopId = Regex("\"stop_id\":\"([^\"]+)\"")
            val ids = rig.silo.seen.filter { it.method == "DELETE" }.map { stopId.find(it.body)!!.groupValues[1] }
            assertEquals("one stop_id for every try", 1, ids.toSet().size)
            UUID.fromString(ids.first())
            val stop = play.stops.single()
            assertEquals(31.0, stop.num("position"), 0.0)
            val last = stop.getValue("sequence").jsonPrimitive.long
            delay(300)
            val sequences = play.samples.map { it.getValue("sequence").jsonPrimitive.long }
            assertTrue("no sample takes a sequence after the stop's ($last): $sequences", sequences.all { it < last })
            assertTrue("no player report during the stop went out", play.samples.none { it.num("position") >= 32.0 })
            waitFor("the title's rows hear of the stop") { stopped == listOf(film) }
            waitFor("Watch Next gets the last spot") { progress.any { it.final && it.positionMs == 31_000L } }
            assertFalse(playback.plays(source))
        }

    @Test
    fun `a session carried over for an open that never comes is stopped`() = runBlocking {
        playback.heartbeatMs = 40
        playback.carryMs = 200
        val silo = rig.signIn()
        val source = playback.open(silo, ask())
        playback.started(source, PlaybackPosition(8_000, paused = false))
        assertTrue(playback.carryOver(source, 9_000))
        waitFor("stopped after the wait") { session(source).stops.size == 1 }
        assertEquals("at the spot it was carried at", 9.0, session(source).stops.single().num("position"), 0.0)
        // the play is forgotten once Silo's answer to the stop is read, a moment after the fake counts the stop
        waitFor("and nothing plays it any more") { !playback.plays(source) }
    }

    @Test
    fun `a stop before the player's first position sends no sample`() = runBlocking {
        val silo = rig.signIn()
        val source = playback.open(silo, ask(startMs = 0))
        playback.stopped(source, 0)
        waitFor("stopped") { session(source).stops.size == 1 }
        val stop = session(source).stops.single()
        assertFalse("no position Silo would keep", "position" in stop || "sequence" in stop)
    }

    @Test
    fun `a seek outside the plan's window is a seek_reanchor replan of the same session`() = runBlocking {
        fake.delivery = SiloDeliveries.TRANSCODE_HLS
        val silo = rig.signIn()
        val source = playback.open(silo, ask())
        playback.started(source, PlaybackPosition(1_000, paused = false))
        assertFalse("inside the window [0, 300] s", playback.reanchors(source, 100_000))
        assertTrue("outside it", playback.reanchors(source, 400_000))
        assertTrue(playback.carryOver(source, 400_000))
        val next = playback.open(silo, ask(startMs = 400_000))
        val replan = session(source).replans.single()
        assertEquals(SiloReplans.SEEK, replan.getValue("operation").jsonPrimitive.content)
        assertEquals(400.0, replan.num("position_seconds"), 0.0)
        assertEquals("one start: the session goes on", 1, fake.starts.size)
        assertEquals(source.playSessionId, next.playSessionId)
        assertNotEquals("a new stream reference", source.url, next.url)
        assertTrue(next.isHls)
        assertEquals(PlaybackMethod.Transcode, next.method)
        assertEquals(listOf("codec_transcode", "video_to_h264", "audio_to_aac"), next.file!!.transcodeReasons)
    }

    @Test
    fun `a track that needs a new stream is a track_change replan`() = runBlocking {
        fake.delivery = SiloDeliveries.TRANSCODE_HLS
        val silo = rig.signIn()
        val source = playback.open(silo, ask(audio = 1))
        assertEquals(1, source.audioIndex)
        assertTrue(playback.carryOver(source, 10_000))
        val next = playback.open(silo, ask(startMs = 10_000, audio = 2))
        val replan = session(source).replans.single()
        assertEquals(SiloReplans.TRACK, replan.getValue("operation").jsonPrimitive.content)
        val audio = replan.getValue("selected_tracks").jsonObject.getValue("audio").jsonObject
        assertEquals(1, audio.getValue("index").jsonPrimitive.int)
        assertEquals("file:4242:audio:1", audio.getValue("id").jsonPrimitive.content)
        assertEquals(2, next.audioIndex)
    }

    @Test
    fun `a lower quality is one of the plan's rungs, by a quality_change replan`() = runBlocking {
        val silo = rig.signIn()
        val source = playback.open(silo, ask())
        assertEquals("the file's bitrate, with rungs below it", 4_000_000, source.streamBitrate)
        assertTrue(playback.carryOver(source, 5_000))
        val next = playback.open(silo, ask(startMs = 5_000, budget = 1_500_000))
        val replan = session(source).replans.single()
        assertEquals(SiloReplans.QUALITY, replan.getValue("operation").jsonPrimitive.content)
        assertEquals(
            "the highest rung within the budget",
            "480p",
            replan.getValue("quality_preference").jsonPrimitive.content,
        )
        assertEquals(1_500L, replan.getValue("bandwidth_cap_kbps").jsonPrimitive.long)
        assertEquals(PlaybackMethod.Transcode, next.method)
        assertEquals(480, next.pictureHeight)
        assertEquals(1_000_000, next.streamBitrate)
    }

    @Test
    fun `a session Silo ended starts again once, from the viewer's spot with the same audio`() = runBlocking {
        val silo = rig.signIn()
        val source = playback.open(silo, ask(audio = 2))
        val first = session(source)
        playback.started(source, PlaybackPosition(20_000, paused = false))
        waitFor("a sample") { first.lastSequence == 1L }
        fake.ended(first.id, FakeSilo.problem(404, "not_found"))
        val asked = async { withTimeout(5_000) { playback.asks.first() } }
        delay(50)
        playback.progress(source, PlaybackPosition(25_000, paused = false))
        assertEquals(SiloPlayAsk.Reopen(first.id, SiloPlayAsk.Why.Restart), asked.await())
        waitFor("the title's rows hear of the end") { film in stopped }
        assertTrue(playback.carryOver(source, 25_000))
        val next = playback.open(silo, ask(startMs = 25_000))
        assertEquals(2, fake.starts.size)
        val restart = fake.starts[1]
        assertEquals(25.0, restart.num("start_position"), 0.0)
        assertEquals("the same audio", 1, restart.getValue("audio_track_index").jsonPrimitive.int)
        assertNotEquals(first.id, next.playSessionId)
    }

    @Test
    fun `an administrator's end is left alone`() = runBlocking {
        val silo = rig.signIn()
        val source = playback.open(silo, ask())
        val play = session(source)
        playback.started(source, PlaybackPosition(20_000, paused = false))
        waitFor("a sample") { play.lastSequence == 1L }
        fake.ended(play.id, FakeSilo.problem(410, "playback_session_ended"))
        val asked = async { kotlinx.coroutines.withTimeoutOrNull(600) { playback.asks.first() } }
        playback.progress(source, PlaybackPosition(25_000, paused = false))
        assertNull("not started again by itself", asked.await())
        assertTrue(playback.carryOver(source, 25_000))
        try {
            playback.open(silo, ask(startMs = 25_000))
            fail("an administrator's end plays no more")
        } catch (e: SiloPlayRefused) {
            assertEquals(SiloRefusal.AdminEnded, e.kind)
        }
        assertEquals(1, fake.starts.size)
    }

    @Test
    fun `a long pause Silo ended starts again only when play goes on`() = runBlocking {
        val silo = rig.signIn()
        val source = playback.open(silo, ask())
        val play = session(source)
        playback.started(source, PlaybackPosition(20_000, paused = true))
        waitFor("a sample") { play.lastSequence == 1L }
        fake.ended(play.id, FakeSilo.problem(410, "playback_session_paused_timeout"))
        val asked = async { kotlinx.coroutines.withTimeoutOrNull(3_000) { playback.asks.first() } }
        playback.progress(source, PlaybackPosition(20_000, paused = true))
        delay(400)
        assertFalse("paused: no restart yet", asked.isCompleted)
        playback.progress(source, PlaybackPosition(20_000, paused = false))
        assertEquals(SiloPlayAsk.Reopen(play.id, SiloPlayAsk.Why.Restart), asked.await())
    }

    @Test
    fun `the link is made new before it runs out, once a plan and never in its first half`() = runBlocking {
        fake.expiresIn = 60 // every plan's link is due within the 90 s ahead
        playback.heartbeatMs = 40
        val silo = rig.signIn()
        val source = playback.open(silo, ask())
        val asks = CopyOnWriteArrayList<SiloPlayAsk>()
        val listening = scope.launch { playback.asks.collect { asks += it } }
        playback.started(source, PlaybackPosition(10_000, paused = false))
        delay(300)
        assertTrue("not in the plan's first half (30 of 60 s)", asks.isEmpty())
        shift.set(31_000)
        waitFor("asked in the second half") { asks.size == 1 }
        assertEquals(SiloPlayAsk.Reopen(source.playSessionId!!, SiloPlayAsk.Why.Link), asks.single())
        delay(300)
        assertEquals("once for this plan", 1, asks.size)
        assertTrue(playback.carryOver(source, 12_000))
        playback.open(silo, ask(startMs = 12_000))
        val replan = session(source).replans.single()
        assertEquals(SiloReplans.SEEK, replan.getValue("operation").jsonPrimitive.content)
        assertEquals(12.0, replan.num("position_seconds"), 0.0)
        playback.started(source, PlaybackPosition(12_000, paused = false))
        delay(400)
        assertEquals("the new plan's link is due at once too, but it isn't asked for in its first half", 1, asks.size)
        listening.cancel()
    }

    // TV 1.5.4: Home reads its rows when a play's end is told. Told before the mark, it read the title as unwatched.
    @Test
    fun `a title played to its end is told once, after its watched mark`() = runBlocking {
        val source = playback.open(rig.signIn(), ask())
        playback.started(source, PlaybackPosition(5_000, paused = false))
        playback.stopped(source, 6_000, watched = true)
        waitFor("told") { stopped.isNotEmpty() }
        delay(200)
        assertEquals(listOf(film), stopped.toList())
        assertEquals("after the mark", listOf(1), marksWhenTold.toList())
    }

    @Test
    fun `a watched mark that fails is told all the same`() = runBlocking {
        fake.failNext("watched", FakeSilo.problem(422, "invalid"))
        val source = playback.open(rig.signIn(), ask())
        playback.started(source, PlaybackPosition(5_000, paused = false))
        playback.stopped(source, 6_000, watched = true)
        waitFor("told") { stopped.isNotEmpty() }
        assertEquals("after the mark was asked for", listOf(1), marksWhenTold.toList())
    }

    @Test
    fun `a stop that fails is told too`() = runBlocking {
        fake.failNext("stop", FakeSilo.problem(422, "invalid"))
        val source = playback.open(rig.signIn(), ask())
        playback.started(source, PlaybackPosition(5_000, paused = false))
        playback.stopped(source, 6_000)
        waitFor("told") { stopped.isNotEmpty() }
        assertEquals(listOf(film), stopped.toList())
    }

    @Test
    fun `a replan that fails stops the session it carried, so no session runs on with no owner`() = runBlocking {
        val silo = rig.signIn()
        val source = playback.open(silo, ask())
        val play = session(source)
        playback.started(source, PlaybackPosition(5_000, paused = false))
        fake.failNext("replan", FakeSilo.problem(422, "invalid"))
        assertTrue(playback.carryOver(source, 6_000))
        try {
            playback.open(silo, ask(startMs = 6_000))
            fail("the replan failed")
        } catch (e: SiloError) {
            assertEquals(422, e.status)
        }
        waitFor("its session stopped") { play.stops.size == 1 }
        // the play is forgotten once Silo's answer to the stop is read, a moment after the fake counts the stop
        waitFor("and nothing plays it any more") { !playback.plays(source) }
    }

    @Test
    fun `a start whose subtitles-off replan fails stops its session`() = runBlocking {
        fake.burnInDefault = true
        fake.failNext("replan", FakeSilo.problem(422, "invalid"))
        val silo = rig.signIn()
        try {
            playback.open(silo, ask(subtitle = -1))
            fail("the replan failed")
        } catch (e: SiloError) {
            assertEquals(422, e.status)
        }
        val play = fake.sessions.values.single()
        waitFor("its session stopped") { play.stops.size == 1 }
    }

    @Test
    fun `before the player's first position a start past 0 is kept alive at that start, and one at 0 is not`() =
        runBlocking {
            playback.heartbeatMs = 40
            val silo = rig.signIn()
            val past = session(playback.open(silo, ask(startMs = 100_000)))
            val zero = session(playback.open(silo, ask(startMs = 0)))
            delay(300)
            assertTrue("nothing before the wait", past.samples.isEmpty() && zero.samples.isEmpty())
            shift.set(31_000)
            waitFor("the start past 0 kept alive") { past.samples.size >= 2 }
            val paused = past.samples.all { it.getValue("is_paused").jsonPrimitive.boolean }
            val atStart = paused && past.samples.all { it.num("position") == 100.0 }
            assertTrue("at the start, paused", atStart)
            assertTrue("never a 0 the player didn't give", zero.samples.isEmpty())
            shift.set(121_000)
            waitFor("no player ever came: both stopped") { past.stops.size == 1 && zero.stops.size == 1 }
        }

    @Test
    fun `an open given back stays for the retry that plays it, and one no retry takes is stopped`() = runBlocking {
        playback.heartbeatMs = 40
        val silo = rig.signIn()
        val taken = playback.open(silo, ask())
        playback.giveBack(taken) // the first caller stopped waiting
        playback.started(taken, PlaybackPosition(1_000, paused = false)) // the retry's player plays it
        val left = playback.open(silo, ask(startMs = 5_000))
        playback.giveBack(left)
        shift.set(91_000)
        waitFor("the one no retry took is stopped") { session(left).stops.size == 1 }
        delay(200)
        assertTrue("the retried one plays on", playback.plays(taken) && session(taken).stops.isEmpty())
        val again = playback.open(silo, ask(startMs = 6_000))
        playback.giveBack(again)
        playback.open(silo, ask(startMs = 7_000)) // the account starts another title first
        waitFor("a given-back open is stopped before the next start") { session(again).stops.size == 1 }
    }

    // TV 1.5.4: a start copies the account's running stops while they end on other threads.
    @Test
    fun `the last stop ending while a start copies the running ones is no failure`() {
        val ending = object : java.util.AbstractCollection<Int>() {
            override val size = 1 // read first; the one stop is gone by the time it is taken
            override fun iterator() = mutableListOf<Int>().iterator()
        }
        assertEquals(emptyList<Int>(), SiloPlayback.snapshot(ending))
    }

    @Test
    fun `the next title's start waits for the last one's stop`() = runBlocking {
        val silo = rig.signIn()
        val first = playback.open(silo, ask())
        playback.started(first, PlaybackPosition(5_000, paused = false))
        fake.stopDelayMs = 500
        playback.stopped(first, 6_000)
        delay(50)
        playback.open(silo, ask(startMs = 0))
        val answered = fake.stopAnsweredAt
        val after = answered != 0L && fake.startsArrivedAt.last() >= answered
        assertTrue("the start went after the stop was answered", after)
        assertEquals(1, session(first).stops.size)
    }

    @Test
    fun `a failed stream is replanned once as failure_recovery`() = runBlocking {
        val silo = rig.signIn()
        val source = playback.open(silo, ask())
        assertTrue(playback.recovers(source))
        assertFalse("once per session", playback.recovers(source))
        assertTrue(playback.carryOver(source, 3_000))
        playback.open(silo, ask(startMs = 3_000))
        val replan = session(source).replans.single()
        assertEquals(SiloReplans.FAILURE, replan.getValue("operation").jsonPrimitive.content)
        assertEquals(1, replan.getValue("attempt_count").jsonPrimitive.int)
        assertEquals(1, replan.getValue("attempted_plan_keys").jsonArray.size)
        assertEquals(
            "playback_failed",
            replan.getValue("failure").jsonObject.getValue("classification").jsonPrimitive.content,
        )
    }

    @Test
    fun `a plan whose media needs the session's token is refused, and its session stopped`() = runBlocking {
        fake.unsigned = true
        val silo = rig.signIn()
        try {
            playback.open(silo, ask())
            fail("refused")
        } catch (e: SiloPlayRefused) {
            assertEquals(SiloRefusal.HeaderAuthenticated, e.kind)
        }
        assertEquals(1, fake.sessions.values.single().stops.size)
    }

    @Test
    fun `a terminal refusal is the words' kind, not a failure`() = runBlocking {
        fake.terminal = "stream_limit_reached"
        val silo = rig.signIn()
        try {
            playback.open(silo, ask())
            fail("refused")
        } catch (e: SiloPlayRefused) {
            assertEquals(SiloRefusal.StreamLimit, e.kind)
            assertEquals("stream_limit_reached", e.reason)
        }
    }

    @Test
    fun `a start Silo is too busy for is sent again unchanged`() = runBlocking {
        fake.failNext("start", FakeSilo.problem(503, "unavailable").copy(headers = mapOf("Retry-After" to "1")))
        val silo = rig.signIn()
        playback.open(silo, ask())
        val attempts = rig.silo.seen.filter { it.method == "POST" && it.path == "/api/v2/playback/start" }
            .map { Regex("\"playback_attempt_id\":\"([^\"]+)\"").find(it.body)!!.groupValues[1] }
        assertEquals(2, attempts.size)
        assertEquals("the same attempt, so Silo makes one session", 1, attempts.toSet().size)
        assertEquals(1, fake.sessions.size)
    }

    @Test
    fun `credits with no end run to the file's end, an intro with no start starts at 0, as the page reads`() =
        runBlocking {
            // F (the review's Minor 7): the named markers and the occurrences, each with one side missing
            fake.markers = """"marker_segments":[],"intro":{"end_seconds":70},"credits":{"start_seconds":560}"""
            val silo = rig.signIn()
            assertEquals(
                "Skip credits from 560 s to the file's end (600 s)",
                listOf(SegmentKind.Intro to (0L to 70_000L), SegmentKind.Outro to (560_000L to 600_000L)),
                playback.segments(silo, film).map { it.kind to (it.startMs to it.endMs) },
            )
            fake.markers = """"marker_segments":[{"kind":"credits","start_seconds":540}]"""
            assertEquals(
                listOf(SegmentKind.Outro to (540_000L to 600_000L)),
                playback.segments(silo, film).map { it.kind to (it.startMs to it.endMs) },
            )
        }

    @Test
    fun `Silo's own seek previews become a trickplay of signed tiles, and none when Silo has none`() = runBlocking {
        val silo = rig.signIn()
        assertNull("no flag, no previews", playback.trickplay(silo, film, null))
        fake.trickplayAnswer = FakeSilo.Answer(
            200,
            """{"file_id":"4242","interval_ms":10000,"thumbnail_count":120,"thumbnail_width":320,"thumbnail_height":180,
            "tile_columns":10,"tile_rows":10,"sheets":[{"index":1,"url":"/media/trick/1.jpg?st=b"},{"index":0,"url":"https://cdn.example/trick/0.jpg?st=a"}]}""",
        )
        val previews = playback.trickplay(silo, film, fileGuid)!!
        assertEquals(
            listOf(320, 180, 10, 10, 120),
            listOf(previews.width, previews.height, previews.columns, previews.rows, previews.count),
        )
        assertEquals(10_000L, previews.intervalMs)
        assertEquals(
            "sheets in order, a relative one made absolute",
            listOf("https://cdn.example/trick/0.jpg?st=a", "${silo.siloUrl}/media/trick/1.jpg?st=b"),
            previews.tileUrls,
        )
        assertTrue("signed tiles are fetched with no headers", previews.signed)
        fake.trickplayAnswer = FakeSilo.Answer(
            200,
            """{"file_id":"4242","interval_ms":10000,"thumbnail_count":120,"thumbnail_width":320,"thumbnail_height":180,
            "tile_columns":10,"tile_rows":10,"sheets":[{"index":0,"url":"/media/trick/0.jpg"}]}""",
        )
        assertNull("a sheet short of the count cannot be cut", playback.trickplay(silo, film, null))
    }

    @Test
    fun `a remux that starts mid-file says where the stream's 0 is, and the file's markers are the skips`() =
        runBlocking {
            fake.delivery = SiloDeliveries.REMUX_PROGRESSIVE
            val silo = rig.signIn()
            val source = playback.open(silo, ask(startMs = 100_000))
            assertEquals(98_000L, playback.offsetMs(source))
            assertEquals(PlaybackMethod.DirectStream, source.method)
            val segments = playback.segments(silo, film)
            assertEquals(
                listOf(SegmentKind.Intro to (10_000L to 70_000L), SegmentKind.Outro to (560_000L to 600_000L)),
                segments.map { it.kind to (it.startMs to it.endMs) },
            )
            assertEquals(
                "h264 in mkv plays as it is",
                setOf(fileGuid),
                playback.directVersions(silo, film, SiloPlayRig.DEVICE),
            )
        }
}
