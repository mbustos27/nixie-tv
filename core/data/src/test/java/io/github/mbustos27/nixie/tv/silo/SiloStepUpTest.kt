// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.mbustos27.nixie.tv.silo.SiloPlayRig.Companion.offer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
 * TV 1.1.1 (feature review): on Silo a quality could step down in a play but never back up, and at the lowest rung not
 * even be watched for it (the source then has no lower rung, so no stream bitrate). A play held below Silo's own choice
 * now says so, and a budget that carries a higher rung moves it there by a quality replan; Silo's own choice when the
 * budget carries the file.
 */
class SiloStepUpTest {
    private val rig = SiloPlayRig()
    private val fake = rig.fake
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val playback = SiloPlayback(scope, {}, {}).apply {
        heartbeatMs = 60_000
        startBudgetMs = 4_000
        stopBudgetMs = 4_000
    }
    private val film = SiloIds.compat(SiloIdKind.Item, "movie-tmdb-603")

    private val plan = SiloPlan(
        qualities = listOf(
            SiloQuality("720p", bitrateKbps = 2000),
            SiloQuality("480p", bitrateKbps = 1000),
            SiloQuality("360p", bitrateKbps = 600),
        ),
        source = SiloPlanSource(bitrateKbps = 4000),
    )

    @After
    fun tearDown() {
        scope.cancel()
        rig.close()
    }

    private fun ask(startMs: Long = 0, budget: Int? = null) = SiloOpen(film, startMs, null, null, null, offer(), budget)

    @Test
    fun `the rung above is the highest the budget carries, Silo's own choice when it carries the file`() {
        assertEquals("480p", SiloPlayback.rungAbove("360p", plan, 1_200_000))
        assertEquals("720p", SiloPlayback.rungAbove("360p", plan, 2_500_000))
        assertEquals("720p", SiloPlayback.rungAbove("480p", plan, 2_300_000))
        assertEquals("auto", SiloPlayback.rungAbove("720p", plan, 4_600_000))
    }

    @Test
    fun `a rung is gone back up to only with the 115 percent room the way back to a file needs`() {
        // The review (1.1.1): a budget that just carried a rung stepped up to it, and the next stall stepped it down.
        assertNull("2,000 kbit/s needs 2,300", SiloPlayback.rungAbove("480p", plan, 2_000_000))
        assertNull(SiloPlayback.rungAbove("480p", plan, 2_299_000))
        assertEquals("720p", SiloPlayback.rungAbove("480p", plan, 2_300_000))
        assertNull("1,000 kbit/s needs 1,150", SiloPlayback.rungAbove("360p", plan, 1_100_000))
        assertEquals("the file (4,000) needs 4,600", "720p", SiloPlayback.rungAbove("480p", plan, 4_500_000))
        assertEquals("auto", SiloPlayback.rungAbove("480p", plan, 4_600_000))
    }

    @Test
    fun `a rung Silo names at its own choice is no step down`() = runBlocking {
        // The review (1.1.1): any rung but auto counted as stepped down, so an uncapped transcode "stepped up".
        fake.autoRung = "480p"
        val silo = rig.signIn()
        val own = playback.open(silo, ask())
        assertTrue("Silo's own transcode, at a rung it names", own.isHls)
        assertFalse("not capped: Silo's own choice", playback.steppedDown(own))
        assertNull(playback.stepUpTo(own, 50_000_000))
        // Capped by a stall's budget it is held down, and may go back up.
        assertTrue(playback.carryOver(own, 5_000))
        val low = playback.open(silo, ask(startMs = 5_000, budget = 700_000))
        assertTrue(playback.steppedDown(low))
        assertEquals("720p", playback.stepUpTo(low, 2_500_000))
    }

    @Test
    fun `no rung above - nothing higher fits, Silo's own choice already, or rungs without a rate`() {
        assertNull(SiloPlayback.rungAbove("360p", plan, 700_000))
        assertNull("the lowest is no step up", SiloPlayback.rungAbove("480p", plan, 300_000))
        assertNull(SiloPlayback.rungAbove("720p", plan, 1_500_000))
        assertNull(SiloPlayback.rungAbove("auto", plan, 50_000_000))
        val unrated = plan.copy(qualities = plan.qualities.map { it.copy(bitrateKbps = null) })
        assertNull(SiloPlayback.rungAbove("360p", unrated, 2_500_000))
    }

    @Test
    fun `a play stepped down to the lowest rung is watched, and goes back up by a quality replan`() = runBlocking {
        val silo = rig.signIn()
        val first = playback.open(silo, ask())
        assertFalse("Silo's own choice is no step down", playback.steppedDown(first))
        assertNull(playback.stepUpTo(first, 50_000_000))
        assertTrue(playback.carryOver(first, 5_000))
        val low = playback.open(silo, ask(startMs = 5_000, budget = 500_000))
        assertNull("the lowest rung has no stream bitrate", low.streamBitrate)
        assertTrue("but it is held below Silo's choice", playback.steppedDown(low))
        assertNull("a link no better keeps it", playback.stepUpTo(low, 600_000))
        assertEquals("720p", playback.stepUpTo(low, 2_500_000))
        assertTrue(playback.carryOver(low, 60_000))
        playback.open(silo, ask(startMs = 60_000, budget = 2_500_000))
        val up = fake.sessions.getValue(first.playSessionId!!).replans.last()
        assertEquals(SiloReplans.QUALITY, up.getValue("operation").jsonPrimitive.content)
        assertEquals("720p", up.getValue("quality_preference").jsonPrimitive.content)
        assertEquals(2_500L, up.getValue("bandwidth_cap_kbps").jsonPrimitive.long)
    }

    @Test
    fun `no Silo play, no step up`() = runBlocking {
        val silo = rig.signIn()
        val low = playback.open(silo, ask(budget = 500_000))
        val other = low.copy(playSessionId = "jellyfin-session")
        assertFalse(playback.steppedDown(other))
        assertNull(playback.stepUpTo(other, 50_000_000))
        assertFalse(playback.steppedDown(null))
    }
}
