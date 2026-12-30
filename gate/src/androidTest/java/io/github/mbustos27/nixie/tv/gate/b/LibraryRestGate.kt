// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.b

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mbustos27.nixie.tv.gate.kit.Gate
import io.github.mbustos27.nixie.tv.gate.kit.GateRule
import io.github.mbustos27.nixie.tv.gate.kit.Nixie
import io.github.mbustos27.nixie.tv.gate.kit.Remote
import io.github.mbustos27.nixie.tv.gate.kit.Screen
import io.github.mbustos27.nixie.tv.gate.kit.SiloFake
import io.github.mbustos27.nixie.tv.gate.kit.Themes
import io.github.mbustos27.nixie.tv.gate.kit.check
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV 1.5.4: a big library on the TV's Silo-native fake whose next page is refused for a while. A pause the server asks
 * for is waited out and the list goes on by itself; a list that stopped says why, and Load the rest goes on with the
 * focus on the last title it had.
 */
@RunWith(AndroidJUnit4::class)
class LibraryRestGate {
    @get:Rule val gate = GateRule()

    @After fun accountsChanged() {
        nextPages(null)
        Nixie.forgetState()
    }

    @Test fun pauseIsWaitedOut_andLoadTheRestKeepsTheFocus() {
        nextPages(null)
        SiloFake.signIn()
        Themes.wear(Gate.theme)
        Pages.fromBar(MOVIE, MOVIES)

        // A pause of 20 s: the list says that it waits, then goes on without a key.
        nextPages("status:429;retry-after=20")
        downUntil("the wait") { Screen.texts().any { it.contains(WAIT) } }
        nextPages(null)
        val waiting = Screen.focusedText()
        check(waiting.isNotEmpty()) { "no title has the focus while the list waits: ${Screen.summary()}" }
        check(waitUntil(WAITED_MS) { Screen.texts().none { it.contains(WAIT) } }) { "the wait never ended: ${Screen.summary()}" }
        check(!Screen.shows(LOAD_THE_REST)) { "the list stopped after the wait: ${Screen.summary()}" }
        check(Screen.focusedText() == waiting) { "the focus left '$waiting' while the list waited: '${Screen.focusedText()}'" }

        // A page that fails: why, then Load the rest.
        nextPages("status:500")
        downUntil(LOAD_THE_REST) { Screen.focusedText().contains(LOAD_THE_REST) }
        nextPages(null)
        check(Screen.texts().any { it.contains(BUSY) }) { "the page does not say why it stopped: ${Screen.summary()}" }
        Screen.shot("library-stopped")
        Remote.ok()
        check(waitUntil(PAGE_MS) { !Screen.shows(LOAD_THE_REST) && Screen.focusedText().isNotEmpty() }) {
            "Load the rest left the focus on nothing: ${Screen.summary()}"
        }
        val last = Screen.focusedText()
        check(!Bar.focused()) { "Load the rest sent the focus to the top bar" }
        Remote.down()
        check(Screen.focusedText() != last && !Bar.focused()) { "Down from '$last' reached no new title: ${Screen.summary()}" }
    }

    private fun downUntil(what: String, there: () -> Boolean) {
        repeat(MAX_ROWS) {
            if (there()) return
            Remote.down()
        }
        check(there()) { "Down x$MAX_ROWS never reached $what: ${Screen.summary()}" }
    }

    /** What the fake answers to every catalog page from now on; null: as always. (Its count= rules are spent for good.) */
    private fun nextPages(rule: String?) {
        val rules = JSONArray()
        if (rule != null) rules.put(JSONArray().put(NEXT_PAGE).put(rule))
        SiloFake.control("latency", JSONObject().put("default", 0).put("rules", rules))
    }

    private companion object {
        const val MOVIE = "Movie" // the library's own entry in the top bar
        const val MOVIES = "Movies"
        const val NEXT_PAGE = "^/api/v2/catalog\\?"
        const val WAIT = "asked Nixie to wait"
        const val BUSY = "The server is busy just now."
        const val LOAD_THE_REST = "Load the rest"
        const val MAX_ROWS = 40
        const val WAITED_MS = 40_000L
        const val PAGE_MS = 20_000L
    }
}
