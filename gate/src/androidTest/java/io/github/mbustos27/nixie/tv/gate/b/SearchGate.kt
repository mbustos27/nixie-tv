// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.b

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mbustos27.nixie.tv.gate.kit.Gate
import io.github.mbustos27.nixie.tv.gate.kit.GateRule
import io.github.mbustos27.nixie.tv.gate.kit.Home
import io.github.mbustos27.nixie.tv.gate.kit.Nixie
import io.github.mbustos27.nixie.tv.gate.kit.Remote
import io.github.mbustos27.nixie.tv.gate.kit.Screen
import io.github.mbustos27.nixie.tv.gate.kit.SignIn
import io.github.mbustos27.nixie.tv.gate.kit.TopBar
import io.github.mbustos27.nixie.tv.gate.kit.check
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV 1.2, F6 ("Nixie browsing with fewer clicks": a title cost 15 to 35 presses on the search keypad): the search page
 * opens with the focus on the system keyboard's key, so OK brings up the TV's own keyboard (with its voice key, where
 * it has one); the TV's search intents open the search page with their words; the remote's search key opens it. The
 * fixture: "Harbour" finds the show Harbour Lights (`_real-jellyfin.md`).
 */
@RunWith(AndroidJUnit4::class)
class SearchGate {
    @get:Rule val gate = GateRule()

    @Test fun f6_searchOpensOnTheKeyboardKey_okBringsUpTheKeyboard() {
        Pages.home()
        Bar.open(TopBar.SEARCH)
        check(Screen.waitFocus(PAGE_MS) { it.contains(KEYBOARD) }) {
            "the search page opened with the focus on '${Screen.focusedText()}', not the system keyboard's key"
        }
        SignIn.typeIntoFocusedField(QUERY)
        Screen.waitFor("for “$QUERY”", PAGE_MS, "the results' heading for '$QUERY' typed on the system keyboard")
        check(Screen.waitFocus(BACK_MS) { it.contains(KEYBOARD) }) {
            "after the system keyboard closed, the focus went to '${Screen.focusedText()}', not its key"
        }
    }

    @Test fun f6_androidsSearchIntent_opensSearchWithItsWords_backGoesHome() {
        Pages.home()
        intent(ANDROID_SEARCH)
        resultsShown("Android's search intent")
        // The page opens on the keypad's keyboard key: Back from the keypad takes the focus to the bar first, as on
        // the search page opened from the bar, and the next Back goes home, beneath the page.
        Keys.back()
        check(waitUntil(BACK_MS) { Bar.focused() && !Home.shown() }) {
            "the first Back on the search page an intent opened did not take the focus to the bar: " +
                "'${Screen.focusedText()}', ${Screen.summary()}"
        }
        Keys.back()
        check(waitUntil(PAGE_MS) { Home.shown() }) {
            "Back from the search page an intent opened did not go home: ${Screen.summary()}"
        }
    }

    @Test fun f6_googlesSearchAction_opensSearchWithItsWords() {
        Pages.home()
        intent(GOOGLE_SEARCH)
        resultsShown("Google's search action")
    }

    @Test fun f6_theRemotesSearchKey_opensSearchOnTheKeyboardKey() {
        Pages.home()
        Nixie.requireInFront("pressing the search key")
        Gate.shell("input keyevent KEYCODE_SEARCH")
        check(waitUntil(PAGE_MS) { Nixie.inFront() && Screen.shows(SUGGESTIONS) }) {
            val front = Gate.device.currentPackageName
            "the search key opened no search page in Nixie ($front in front): ${Screen.summary()}"
        }
        check(Screen.waitFocus(PAGE_MS) { it.contains(KEYBOARD) }) {
            "the search key's page put the focus on '${Screen.focusedText()}', not the system keyboard's key"
        }
    }

    /** Sends the TV's search [action] for [QUERY] to Nixie, as the launcher or the assistant does. */
    private fun intent(action: String) {
        Nixie.requireInFront("sending a search intent")
        Gate.shell("am start -a $action --es query $QUERY -n ${Gate.pkg}/${Nixie.ACTIVITY}")
    }

    private fun resultsShown(what: String) {
        check(waitUntil(PAGE_MS) { Nixie.inFront() && Screen.shows("for “$QUERY”") }) {
            "$what for '$QUERY' showed no results for it: ${Screen.summary()}"
        }
        check(Screen.shows(Shows.SHORT)) { "$what for '$QUERY' did not list ${Shows.SHORT}: ${Screen.summary()}" }
        check(Screen.waitFocus(PAGE_MS) { it.contains(KEYBOARD) }) {
            "$what's page put the focus on '${Screen.focusedText()}', not the system keyboard's key"
        }
    }

    private companion object {
        const val PAGE_MS = 20_000L
        const val BACK_MS = 6_000L
        const val QUERY = "Harbour"
        const val KEYBOARD = "System keyboard"
        const val SUGGESTIONS = "Suggestions"
        const val ANDROID_SEARCH = "android.intent.action.SEARCH"
        const val GOOGLE_SEARCH = "com.google.android.gms.actions.SEARCH_ACTION"
    }
}
