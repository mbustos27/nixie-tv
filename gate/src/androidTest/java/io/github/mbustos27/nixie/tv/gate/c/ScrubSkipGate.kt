// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.c

import android.graphics.Rect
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
        Nixie.forceStop()
        Gate.shell(
            "am start -a $OPEN_TITLE -n ${Gate.pkg}/${Nixie.ACTIVITY} --es server ${ids.getString("server_id")} " +
                "--es user ${ids.getString("user_id")} --es item $movie --ez play true",
        )
        check(waitUntil(PLAY_MS) { fake.playing(movie) }) { "the video never started: ${Screen.summary()}" }
        // Into the credits (from 80 s) without waiting for them: Right scrubs 30 s a press, three presses land at 90 s.
        Thread.sleep(OPENING_MS)
        Remote.right(3)
        check(waitUntil(CREDITS_MS) { Screen.shows(SKIP) }) {
            "no '$SKIP' prompt within ${CREDITS_MS / 1000} s of scrubbing into the credits: ${Screen.summary()}"
        }
        // Paused, the controls are up and the knob is on the seek bar, and the title cannot end under the scrub. Left then
        // Right (keys sent straight, no waiting for a focus move: the jump follows 1.2 s after the last one) put the knob
        // back where it was, inside the credits, with the frame preview up for that second.
        Gate.device.pressKeyCode(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        check(waitUntil(OSD_MS) { Screen.shows(AUDIO) }) { "the controls never came up on pause: ${Screen.summary()}" }
        var overlap: String? = null
        var seenPreview = false
        for (attempt in 0 until ATTEMPTS) {
            Gate.device.pressKeyCode(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
            Gate.device.pressKeyCode(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
            val seen = Screen.seen()
            val delta = seen.firstOrNull { it.text?.let { t -> DELTA.matches(t) } == true } ?: continue
            val skip = seen.firstOrNull { it.says(SKIP) } ?: continue
            seenPreview = true
            // The app lays out in 1080p dp whatever the screen's density: one dp is displayWidth / 1920 px.
            val density = Gate.device.displayWidth / 1920f
            val time = seen.filter { it.text?.let { t -> TIME.matches(t) } == true }
                .minByOrNull { kotlin.math.abs(it.bounds.centerY() - delta.bounds.centerY()) }
            val rowLeft = minOf(delta.bounds.left, time?.bounds?.left ?: delta.bounds.left)
            val rowRight = maxOf(delta.bounds.right, time?.bounds?.right ?: delta.bounds.right)
            val centerX = (rowLeft + rowRight) / 2
            // The frame (340 x 191 dp) sits above the time row, 10 dp up.
            val frame = Rect(
                (centerX - 170 * density).toInt(),
                (delta.bounds.top - (10 + 191) * density).toInt(),
                (centerX + 170 * density).toInt(),
                (delta.bounds.top - 10 * density).toInt(),
            )
            val row = Rect(rowLeft, delta.bounds.top, rowRight, delta.bounds.bottom)
            if (Rect.intersects(frame, skip.bounds) || Rect.intersects(row, skip.bounds)) {
                overlap = "frame ${frame.toShortString()} and time row ${row.toShortString()} against the Skip prompt " +
                    skip.bounds.toShortString()
                Screen.shot("scrub-over-skip")
                Screen.dump("scrub-over-skip")
            }
            break
        }
        check(seenPreview) { "the scrub preview was never read on screen: ${Screen.summary()}" }
        check(overlap == null) { "the seek bar's frame preview sits over the Skip prompt: $overlap" }
        Remote.back()
    }

    private companion object {
        const val OPEN_TITLE = "io.github.glacier_jellyfin.androidtv.OPEN_TITLE"
        const val PLAY_MS = 60_000L
        const val CREDITS_MS = 30_000L
        const val OPENING_MS = 5_000L
        const val ATTEMPTS = 6
        const val OSD_MS = 10_000L
        const val AUDIO = "Audio"
        const val SKIP = "Skip credits"
        val DELTA = Regex("^\\+\\d+:\\d\\d(:\\d\\d)?\$") // "+0:20": a jump forward (the time left is "\u22120:39")
        val TIME = Regex("^\\d+:\\d\\d(:\\d\\d)?$")
    }
}
