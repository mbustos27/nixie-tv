// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.c

import android.graphics.Rect
import android.view.KeyEvent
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
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV 1.4.1: scrubbing near the end of a title, the seek bar's frame preview (it follows the knob to the right edge)
 * must not sit over the Skip prompt that the closing credits offer (bottom right). The title is the fake's film
 * (120 s, credits from 80 s), scrubbed into its credits, then on to its end.
 */
@RunWith(AndroidJUnit4::class)
class ScrubSkipGate {
    @get:Rule val gate = GateRule()

    @After fun accountsChanged() = Nixie.forgetState()

    @Test fun scrubbingToTheEnd_previewStaysOffTheSkipPrompt() {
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
        // The fake serves the whole gate run: earlier checks' reports of this film (PlayOnceGate's) must not count as this start.
        val reportsBefore = fake.playReports(movie)
        // ... and an earlier theme's scrub left the film near its end: each run starts it from its beginning.
        fake.resumeAt(movie, 0)
        Nixie.forceStop()
        Gate.shell(
            "am start -a $OPEN_TITLE -n ${Gate.pkg}/${Nixie.ACTIVITY} --es server ${ids.getString("server_id")} " +
                "--es user ${ids.getString("user_id")} --es item $movie --ez play true",
        )
        check(waitUntil(PLAY_MS) { fake.playing(movie) && fake.playReports(movie) > reportsBefore }) {
            "the video never started: ${Screen.summary()}"
        }
        // Into the credits (from 80 s) without waiting for them: Right scrubs 30 s a press, three presses land at 90 s.
        Thread.sleep(OPENING_MS)
        Remote.right(3)
        check(waitUntil(CREDITS_MS) { Screen.shows(SKIP) }) {
            "no '$SKIP' prompt within ${CREDITS_MS / 1000} s of scrubbing into the credits: ${Screen.summary()}"
        }
        // Paused, the controls are up and the knob is on the seek bar, and the title cannot end under the scrub. A reading
        // takes longer than the 1.2 s the preview lives after the last key, so a thread keeps it up: Right (to the end, the
        // credits) and Left (30 s back, still in the credits) in turn, keys sent straight. It stops on a Left, so the jump
        // that follows lands inside the credits and the title does not end.
        Gate.device.pressKeyCode(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        check(waitUntil(OSD_MS) { Screen.shows(AUDIO) }) { "the controls never came up on pause: ${Screen.summary()}" }
        var overlap: String? = null
        var seenPreview = false
        var reads = ""
        val keeping = AtomicBoolean(true)
        val keeper = Thread {
            var right = true
            while (keeping.get() || right) {
                Gate.device.pressKeyCode(if (right) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
                right = !right
                Thread.sleep(KEEP_MS)
            }
        }.also { it.start() }
        try {
            for (attempt in 0 until ATTEMPTS) {
                val seen = Screen.seen()
                // The preview's own time ("1:50", mono 24, above the seek bar; its jump beside it can hide behind a prompt that
                // sits over it, so the row's width is estimated). The clock, "Ends at" and the time left are no such text.
                reads += "[time=${seen.count { it.text?.let { t -> TIME.matches(t) } == true }} skip=${seen.count { it.says(SKIP) }}] "
                val time = seen.firstOrNull { it.text?.let { t -> TIME.matches(t) } == true } ?: continue
                val skip = seen.firstOrNull { it.says(SKIP) } ?: continue
                seenPreview = true
                // The app lays out in 1080p dp whatever the screen's density: one dp is displayWidth / 1920 px.
                val density = Gate.device.displayWidth / 1920f
                val rowLeft = time.bounds.left
                val rowRight = time.bounds.right + ((12 + 56) * density).toInt()
                val centerX = (rowLeft + rowRight) / 2
                // The frame (340 x 191 dp) sits above the time row, 10 dp up.
                val frame = Rect(
                    (centerX - 170 * density).toInt(),
                    (time.bounds.top - (10 + 191) * density).toInt(),
                    (centerX + 170 * density).toInt(),
                    (time.bounds.top - 10 * density).toInt(),
                )
                val row = Rect(rowLeft, time.bounds.top, rowRight, time.bounds.bottom)
                if (Rect.intersects(frame, skip.bounds) || Rect.intersects(row, skip.bounds)) {
                    overlap = "frame ${frame.toShortString()} and time row ${row.toShortString()} against the Skip prompt " +
                        skip.bounds.toShortString()
                    Screen.shot("scrub-over-skip")
                    Screen.dump("scrub-over-skip")
                }
                break
            }
        } finally {
            keeping.set(false)
            keeper.join()
        }
        check(seenPreview) { "the scrub preview was never read on screen ($reads): ${Screen.summary()}" }
        check(overlap == null) { "the seek bar's frame preview sits over the Skip prompt: $overlap" }
        Remote.back()
    }

    private companion object {
        const val OPEN_TITLE = "io.github.glacier_jellyfin.androidtv.OPEN_TITLE"
        const val PLAY_MS = 60_000L
        const val CREDITS_MS = 30_000L
        const val OPENING_MS = 5_000L
        const val ATTEMPTS = 16
        const val KEEP_MS = 350L
        const val OSD_MS = 10_000L
        const val AUDIO = "Audio"
        const val SKIP = "Skip credits"
        val TIME = Regex("^\\d+:\\d\\d(:\\d\\d)?$")
    }
}
