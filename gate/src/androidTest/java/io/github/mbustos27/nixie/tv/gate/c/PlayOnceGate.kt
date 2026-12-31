// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.c

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mbustos27.nixie.tv.gate.kit.Fixture
import io.github.mbustos27.nixie.tv.gate.kit.Gate
import io.github.mbustos27.nixie.tv.gate.kit.GateRule
import io.github.mbustos27.nixie.tv.gate.kit.Nixie
import io.github.mbustos27.nixie.tv.gate.kit.Remote
import io.github.mbustos27.nixie.tv.gate.kit.Screen
import io.github.mbustos27.nixie.tv.gate.kit.SignIn
import io.github.mbustos27.nixie.tv.gate.kit.Themes
import io.github.mbustos27.nixie.tv.gate.kit.check
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV 1.2.0, desktop 1.12.4's one press is one pause or play: OK held on the playing picture (the controls hidden)
 * pauses it once, and held again plays it once; the player's log line says what asked each. A held OK is a key down,
 * a repeat and a key up: before the fix the repeat paused and played again. The video is the refusing fake's (the
 * main test server's titles point nowhere), started as RefusedTranscodeGate starts it.
 */
@RunWith(AndroidJUnit4::class)
class PlayOnceGate {
    @get:Rule val gate = GateRule()

    @After fun accountsChanged() = Nixie.forgetState()

    @Test fun heldOk_onThePlayingPicture_pausesOnce_thenPlaysOnce() {
        val server = Fixture.refusing
        val fake = RefusedTranscodeGate.RefusingServer(server.address)
        Nixie.clearData()
        Nixie.launch()
        SignIn.addServer(server)
        SignIn.withPassword(Fixture.refusingUser)
        SignIn.landHome()
        Themes.wear(Gate.theme)
        val ids = fake.ids()
        val movie = ids.getString("movie_id")
        // The fake keeps its state for the whole gate run: an earlier theme's checks left the film near its end, and it
        // was over before OK was held.
        fake.resumeAt(movie, 0)
        val playedBefore = fake.playReports(movie)
        Nixie.forceStop()
        Gate.shell(
            "am start -a $OPEN_TITLE -n ${Gate.pkg}/${Nixie.ACTIVITY} --es server ${ids.getString("server_id")} " +
                "--es user ${ids.getString("user_id")} --es item $movie --ez play true",
        )
        check(waitUntil(PLAY_MS) { fake.playReports(movie) > playedBefore }) {
            "the video never started within ${PLAY_MS / 1000} s: ${Screen.summary()}"
        }
        // Past the video's opening, where a Skip pill holds the focus and OK skips (the picture showed 22 s after it).
        Thread.sleep(PAST_OPENING_MS)
        check(waitUntil(OSD_MS) { !Screen.shows(AUDIO) && !Screen.shows(SKIP) }) {
            "the player's controls or a Skip pill never went: ${Screen.summary()}"
        }

        val before = asked().size
        Remote.longOk()
        Thread.sleep(SETTLE_MS)
        val first = asked().drop(before)
        check(first == listOf(PAUSE_ON_PICTURE)) {
            "Holding OK on the playing picture asked $first, not once to pause; the player's last lines: ${lastLines()}"
        }
        Remote.longOk()
        Thread.sleep(SETTLE_MS)
        val second = asked().drop(before + first.size)
        check(second.size == 1 && second[0].startsWith("Play asked by")) {
            "Holding OK on the paused player asked $second, not once to play; the player's last lines: ${lastLines()}"
        }
        Remote.back()
    }

    /** The player's "… asked by …" lines in the log so far, oldest first. */
    private fun asked(): List<String> = Gate.shell("logcat -d -v brief -s Player:I").lines()
        .map { it.substringAfter("): ").trim() }
        .filter { " asked by " in it }

    private fun lastLines(): List<String> =
        Gate.shell("logcat -d -v brief -s Player:I").lines().filter { it.isNotBlank() }.takeLast(LAST_LINES)

    private companion object {
        const val OPEN_TITLE = "io.github.glacier_jellyfin.androidtv.OPEN_TITLE"
        const val PLAY_MS = 60_000L
        const val OSD_MS = 20_000L
        const val SETTLE_MS = 2_000L
        const val PAST_OPENING_MS = 35_000L
        const val LAST_LINES = 6
        const val SKIP = "Skip"
        const val AUDIO = "Audio"
        const val PAUSE_ON_PICTURE = "Pause asked by OK on the picture"
    }
}
