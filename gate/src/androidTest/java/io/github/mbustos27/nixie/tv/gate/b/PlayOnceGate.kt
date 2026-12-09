// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.b

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mbustos27.nixie.tv.gate.kit.Fixture
import io.github.mbustos27.nixie.tv.gate.kit.Gate
import io.github.mbustos27.nixie.tv.gate.kit.GateRule
import io.github.mbustos27.nixie.tv.gate.kit.Home
import io.github.mbustos27.nixie.tv.gate.kit.Remote
import io.github.mbustos27.nixie.tv.gate.kit.Screen
import io.github.mbustos27.nixie.tv.gate.kit.Settings
import io.github.mbustos27.nixie.tv.gate.kit.check
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV 1.2.0. Desktop 1.12.4's one press is one pause or play: OK held on the playing picture pauses it once, and held
 * again (on the seek bar, where the pause put the focus) plays it once; the player's log line says what asked each. A
 * long press is a key down, a repeat and a key up: before the fix the repeat paused and played again. And the DTS fix:
 * the playback check's DTS 5.1 sample, at its first start, goes to FFmpeg, and the audio path line names that decoder.
 */
@RunWith(AndroidJUnit4::class)
class PlayOnceGate {
    @get:Rule val gate = GateRule()

    @Test fun heldOk_pausesOnce_thenPlaysOnce_andTheLogSaysWhatAsked() {
        Pages.home()
        val card = upNextCard()
        Remote.ok()
        check(waitUntil(PAGE_MS) { !Home.shown() }) { "OK on Up next's $card did nothing: ${Screen.summary()}" }
        Thread.sleep(PLAYING_MS) // it plays and the controls fade
        val before = asked().size
        Remote.longOk()
        Thread.sleep(SETTLE_MS)
        val first = asked().drop(before)
        check(first == listOf(PAUSE_ON_PICTURE)) { "Holding OK on the playing picture asked $first, not once to pause" }
        Remote.longOk()
        Thread.sleep(SETTLE_MS)
        val second = asked().drop(before + first.size)
        check(second.size == 1 && second[0].startsWith("Play asked by")) {
            "Holding OK on the paused player asked $second, not once to play"
        }
        leavePlayer()
    }

    @Test fun dtsSample_atItsFirstStart_goesToFfmpeg() {
        Pages.home()
        Settings.open()
        Settings.category(Settings.SYSTEM)
        Remote.right()
        // The playback check's own button says just "Check" ("Check for updates" is another row).
        Remote.focusUntil("the playback check's '$CHECK'", MAX_ROWS) {
            if (Screen.focusedText().trim() == CHECK) null else ({ Remote.down() })
        }
        val before = audioPaths().size
        Remote.ok()
        Screen.waitFor(START, PAGE_MS, "the playback check's Start")
        Remote.focusOn(START, { Remote.down() }, max = 3, keyName = "Down")
        Remote.ok()
        Screen.waitFor(CHECKED, CHECK_MS, "the playback check's end ('$CHECKED')")
        val dts = audioPaths().drop(before).filter { it.contains("Audio path: DTS ") }
        check(dts.isNotEmpty()) { "the playback check logged no audio path line for its DTS sample" }
        check(dts.all { " -> ffmpeg " in it }) { "the DTS sample did not start on FFmpeg: $dts" }
        Remote.back()
        check(waitUntil(PAGE_MS) { !Screen.shows(CHECKED) }) { "Back did not close the playback check" }
    }

    /** The player's "… asked by …" lines in the log so far, oldest first. */
    private fun asked(): List<String> = playerLines().map { it.substringAfter(": ").trim() }.filter { " asked by " in it }

    private fun audioPaths(): List<String> = playerLines().filter { "Audio path: " in it }

    private fun playerLines(): List<String> = Gate.shell("logcat -d -v brief -s Player:I").lines()

    private fun leavePlayer() {
        repeat(MAX_BACKS) {
            if (Home.shown()) return
            Keys.back()
            waitUntil(BACK_MS) { Home.shown() }
        }
        check(Home.shown()) { "Back x$MAX_BACKS did not leave the player: ${Screen.summary()}" }
    }

    /** Home's Up next, its first card focused; the card (as FewerClicksGate finds it). */
    private fun upNextCard(): Focus {
        val shows = ServerFacts.nextUpShows(Fixture.basics, UP_NEXT_LIMIT).map { it.take(SHOW_PREFIX) }
        check(shows.isNotEmpty()) { "the fixture's Up next is empty (upnext.py)" }
        if (Bar.focused()) Keys.go { Keys.down() }
        var downs = 0
        while (shows.none { focus().text.contains(it) }) {
            check(downs < MAX_DOWNS) { "Down x$MAX_DOWNS from Home's first row never reached Up next; focus on ${focus()}" }
            Keys.go { Keys.down() }
            downs++
        }
        Pages.firstInRow()
        return focus()
    }

    private companion object {
        const val PAGE_MS = 20_000L
        const val BACK_MS = 6_000L
        const val CHECK_MS = 240_000L
        const val PLAYING_MS = 8_000L
        const val SETTLE_MS = 2_000L
        const val MAX_DOWNS = 4
        const val MAX_BACKS = 4
        const val MAX_ROWS = 40
        const val UP_NEXT_LIMIT = 24
        const val SHOW_PREFIX = 20
        const val PAUSE_ON_PICTURE = "Pause asked by OK on the picture"
        const val CHECK = "Check"
        const val START = "Start"
        const val CHECKED = "Playback checked"
    }
}
