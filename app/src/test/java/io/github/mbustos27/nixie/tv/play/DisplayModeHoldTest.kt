// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import io.github.glacier_jellyfin.androidtv.player.DisplayModeSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.5.3 ("a black flash every time I leave a show"): Match frame rate keeps the video's picture mode for a short
 * time after the player closes. A next video that fits it changes nothing, one that needs another mode switches once
 * and straight to it, and the TV's own mode comes back when nothing follows, when the app leaves the screen, and when
 * the setting is turned off. The screen and the clock are faked: each `prefer` is one mode change the TV would make.
 */
class DisplayModeHoldTest {
    private val at60 = DisplayModeSpec(1, 3840, 2160, 60f)
    private val at50 = DisplayModeSpec(2, 3840, 2160, 50f)
    private val at2398 = DisplayModeSpec(3, 3840, 2160, 23.976f)
    private val at24 = DisplayModeSpec(4, 3840, 2160, 24f)

    /** The TV: the mode it shows follows what the window prefers (0: its own, 60 Hz). */
    private inner class Tv : DisplayModeHold.Screen {
        val asked = mutableListOf<Int>()
        override val modes = listOf(at60, at50, at2398, at24)
        override var mode = at60

        /** A real TV: the mode it reports stays the old one for a moment after a change. */
        var lags = false
        override fun prefer(id: Int) {
            asked += id
            if (!lags) mode = modes.firstOrNull { it.id == id } ?: at60
        }
    }

    private val player = Any()

    private val tv = Tv()
    private val log = mutableListOf<String>()
    private var now = 0L
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val hold = DisplayModeHold(
        later = { ms, run ->
            val timer = (now + ms) to run
            timers += timer
            val cancel: () -> Unit = { timers.remove(timer) }
            cancel
        },
        log = { log += it },
    )

    private fun pass(ms: Long) {
        now += ms
        timers.filter { it.first <= now }.forEach {
            timers.remove(it)
            it.second()
        }
    }

    private fun play(fps: Float?) = hold.show(player, tv, fps, enabled = true)

    private fun leave() = hold.leave(player)

    // The review (F1): a player opened over another (the launcher's relaunch) is drawn before the old one is gone.

    @Test
    fun `an old player leaving under a new one starts no clock`() {
        val next = Any()
        play(23.976f)
        hold.show(next, tv, 23.976f, enabled = true)
        leave() // the old player's screen goes only now
        assertTrue("a video is playing", timers.isEmpty())
        pass(60_000)
        assertEquals("the mode stays for the whole video", listOf(3), tv.asked)
        hold.leave(next)
        pass(DisplayModeHold.GRACE_MS)
        assertEquals(listOf(3, 0), tv.asked)
    }

    @Test
    fun `the other order - the old player leaves first, then the new one shows`() {
        val next = Any()
        play(23.976f)
        leave()
        hold.show(next, tv, 23.976f, enabled = true)
        pass(60_000)
        assertEquals(listOf(3), tv.asked)
    }

    // The review (F2): right after the TV's own mode was asked back, the TV still reports the video's mode.

    @Test
    fun `a video started right after the TV's own mode came back still gets its switch`() {
        tv.lags = true
        tv.mode = at60
        play(23.976f)
        tv.mode = at2398
        leave()
        pass(DisplayModeHold.GRACE_MS)
        assertEquals(listOf(3, 0), tv.asked) // asked back, but the TV still reports 23.98 Hz
        play(23.976f)
        assertEquals("not taken for a video that fits the TV's own mode", listOf(3, 0, 3), tv.asked)
        leave()
        pass(DisplayModeHold.GRACE_MS)
        assertEquals(
            "and the TV's own mode is still known as 60 Hz",
            "Restored 60 Hz: no video started within 12 s",
            log.last(),
        )
    }

    @Test
    fun `once the TV has settled its own reading counts again`() {
        tv.lags = true
        play(23.976f)
        tv.mode = at2398
        leave()
        pass(DisplayModeHold.GRACE_MS)
        tv.mode = at50 // the TV's own mode was changed meanwhile (its settings)
        pass(DisplayModeHold.SETTLE_MS)
        play(25f)
        assertEquals("25 fps fits 50 Hz", listOf(3, 0), tv.asked)
    }

    @Test
    fun `leaving the player keeps the video's mode, and nothing more in time gives the TV's own back once`() {
        play(23.976f)
        assertEquals(listOf(3), tv.asked)
        leave()
        pass(DisplayModeHold.GRACE_MS - 1)
        assertEquals("still the video's mode", listOf(3), tv.asked)
        pass(1)
        assertEquals(listOf(3, 0), tv.asked)
        pass(60_000)
        assertEquals("once", listOf(3, 0), tv.asked)
        assertEquals(
            listOf(
                "Switching to 3840x2160 23.98 Hz for 23.976 fps",
                "Holding 23.98 Hz for 12 s after the player closed",
                "Restored 60 Hz: no video started within 12 s",
            ),
            log,
        )
    }

    @Test
    fun `a next video with the same frame rate within that time changes nothing`() {
        play(23.976f)
        leave()
        pass(5_000)
        play(null) // the next title opens: its frame rate is not known yet
        play(23.976f)
        pass(60_000)
        assertEquals("one change for both videos", listOf(3), tv.asked)
        assertEquals("Kept 23.98 Hz for 23.976 fps: held since the last video", log.last())
        leave()
        pass(DisplayModeHold.GRACE_MS)
        assertEquals("the time counts from the second video's end", listOf(3, 0), tv.asked)
    }

    @Test
    fun `the next episode inside the player, with the same frame rate, changes nothing`() {
        play(23.976f)
        play(null)
        play(23.976f)
        assertEquals(listOf(3), tv.asked)
        assertTrue("no time runs while the player shows", timers.isEmpty())
    }

    @Test
    fun `a next video that needs another mode switches once, straight to it`() {
        play(23.976f)
        leave()
        pass(3_000)
        play(25f)
        assertEquals("never by way of 60 Hz", listOf(3, 2), tv.asked)
        assertEquals("Switching to 3840x2160 50 Hz for 25.0 fps (straight from 23.98 Hz)", log.last())
        leave()
        pass(DisplayModeHold.GRACE_MS)
        assertEquals(listOf(3, 2, 0), tv.asked)
    }

    @Test
    fun `a next video that fits the TV's own mode gives it back`() {
        play(23.976f)
        leave()
        play(60f)
        assertEquals(listOf(3, 0), tv.asked)
        assertEquals("Restored 60 Hz: 60.0 fps fits it", log.last())
        pass(60_000)
        assertEquals(listOf(3, 0), tv.asked)
    }

    @Test
    fun `standby or the app leaving the screen within that time gives the TV's own mode back at once`() {
        play(23.976f)
        leave()
        pass(2_000)
        hold.stopped()
        assertEquals(listOf(3, 0), tv.asked)
        assertEquals("Restored 60 Hz: the app left the screen", log.last())
        pass(60_000)
        hold.started()
        assertEquals("nothing later, and nothing on the way back", listOf(3, 0), tv.asked)
    }

    @Test
    fun `the app leaving the screen while a video shows gives the mode back, and coming back asks for it again`() {
        play(23.976f)
        hold.stopped()
        assertEquals(listOf(3, 0), tv.asked)
        play(23.976f) // the player draws again while away: nothing is asked of a screen the app is not on
        assertEquals(listOf(3, 0), tv.asked)
        hold.started()
        pass(DisplayModeHold.BACK_MS)
        assertEquals(listOf(3, 0, 3), tv.asked)
        pass(60_000)
        assertEquals("once", listOf(3, 0, 3), tv.asked)
    }

    // TV 1.5.4 (the 1.5.3 review, F4): Home during a film, then another title from the launcher.

    @Test
    fun `another title from the launcher during a film gets its mode straight, not the old film's first`() {
        val next = Any()
        play(23.976f)
        hold.stopped()
        hold.started() // the old player still shows for a moment
        hold.show(next, tv, null, enabled = true)
        leave()
        pass(2_000)
        hold.show(next, tv, 25f, enabled = true)
        assertEquals("one switch for the new title", listOf(3, 0, 2), tv.asked)
        pass(60_000)
        assertEquals(listOf(3, 0, 2), tv.asked)
    }

    @Test
    fun `back in the app and away again before the film's mode was asked for - nothing is asked`() {
        play(23.976f)
        hold.stopped()
        hold.started()
        hold.stopped()
        pass(60_000)
        assertEquals(listOf(3, 0), tv.asked)
    }

    // TV 1.5.4 (F3): Live TV, a trailer or music within the time after a film asks for no mode of its own.

    @Test
    fun `Live TV after a film gives the TV's own mode back as it starts, not 12 s into it`() {
        play(23.976f)
        leave()
        pass(3_000)
        hold.giveBack()
        assertEquals(listOf(3, 0), tv.asked)
        pass(60_000)
        assertEquals("nothing while it plays", listOf(3, 0), tv.asked)
    }

    @Test
    fun `the other order - it opens before the player's screen is gone`() {
        play(23.976f)
        hold.giveBack()
        leave()
        pass(60_000)
        assertEquals(listOf(3, 0), tv.asked)
    }

    @Test
    fun `music with nothing held changes nothing`() {
        hold.giveBack()
        assertEquals(emptyList<Int>(), tv.asked)
        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun `the setting turned off within that time gives the TV's own mode back at once`() {
        play(23.976f)
        leave()
        hold.settingChanged()
        assertEquals(listOf(3, 0), tv.asked)
        assertEquals("Restored 60 Hz: Match frame rate was changed", log.last())
        pass(60_000)
        assertEquals(listOf(3, 0), tv.asked)
    }

    @Test
    fun `a player opened with the setting off gives a held mode back, and never switches`() {
        play(23.976f)
        leave()
        hold.show(player, tv, 23.976f, enabled = false)
        assertEquals(listOf(3, 0), tv.asked)
        leave()
        hold.show(player, tv, 25f, enabled = false)
        pass(60_000)
        assertEquals(listOf(3, 0), tv.asked)
    }

    @Test
    fun `a video that fits the TV's own mode holds nothing`() {
        play(60f)
        leave()
        pass(60_000)
        assertEquals(emptyList<Int>(), tv.asked)
        assertEquals(emptyList<String>(), log)
    }
}
