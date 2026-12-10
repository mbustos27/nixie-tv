// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.b

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mbustos27.nixie.tv.gate.kit.Gate
import io.github.mbustos27.nixie.tv.gate.kit.GateRule
import io.github.mbustos27.nixie.tv.gate.kit.Remote
import io.github.mbustos27.nixie.tv.gate.kit.Screen
import io.github.mbustos27.nixie.tv.gate.kit.Settings
import io.github.mbustos27.nixie.tv.gate.kit.check
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV 1.2.0: a DTS track the box has to decode starts on FFmpeg, at its first start too, and the audio path line names
 * that decoder. On the onn 4K Plus the box's own DTS decoder took the first start and gave 2 of 6 channels. The
 * playback check plays its DTS 5.1 sample through the same player as a title.
 */
@RunWith(AndroidJUnit4::class)
class DtsFirstStartGate {
    @get:Rule val gate = GateRule()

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

    private fun audioPaths(): List<String> =
        Gate.shell("logcat -d -v brief -s Player:I").lines().filter { "Audio path: " in it }

    private companion object {
        const val PAGE_MS = 20_000L
        const val CHECK_MS = 240_000L
        const val MAX_ROWS = 40
        const val CHECK = "Check"
        const val START = "Start"
        const val CHECKED = "Playback checked"
    }
}
