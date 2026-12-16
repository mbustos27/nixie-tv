// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.b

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
 * TV 1.5: Home's For you rows on a Silo profile (the TV's Silo-native fake, with three taste clusters). The remote walks
 * down through all three and back up, each row keeps its own card, and Back from a title's page returns to its card.
 */
@RunWith(AndroidJUnit4::class)
class ForYouGate {
    @get:Rule val gate = GateRule()

    @After fun accountsChanged() = Nixie.forgetState()

    @Test fun forYouRows_focusGoesThroughThem_andComesBack() {
        signIn()
        Themes.wear(Gate.theme)

        // Down from the top bar, through every For you row
        val down = mutableListOf<String>()
        var presses = 0
        while (down.size < ROWS) {
            check(presses++ < MAX_PRESSES) { "Down x$MAX_PRESSES reached only ${down.size} For you rows: ${Screen.summary()}" }
            Remote.down()
            forYouRow()?.let { if (it !in down) down += it }
        }
        // and back up through the same rows, the other way round
        val up = mutableListOf(down.last())
        repeat(ROWS - 1) {
            Remote.up()
            val row = forYouRow()
            check(row != null) { "Up from '${up.last()}' left the For you rows: ${Screen.summary()}" }
            up.add(row.orEmpty())
        }
        check(up == down.reversed()) { "Up did not go back through the rows: down $down, up $up" }

        // each row keeps its own card: two to the right, to the next row and back
        val first = card()
        Remote.right(2)
        val chosen = card()
        check(chosen != first && forYouRow() == down.first()) { "Right did not move along '${down.first()}': ${Screen.summary()}" }
        Remote.down()
        check(forYouRow() == down[1]) { "Down from '${down.first()}' did not reach '${down[1]}': ${Screen.summary()}" }
        Remote.up()
        check(card() == chosen) { "the row forgot its card: '$chosen' before, '${card()}' after Down and Up" }

        // a title's page and Back: the same card
        Remote.ok()
        check(waitUntil(PAGE_MS) { forYouRow() == null && card() != chosen }) { "OK on a For you card opened nothing" }
        Remote.back()
        check(waitUntil(PAGE_MS) { card() == chosen && forYouRow() == down.first() }) {
            "Back did not return to '$chosen': ${Screen.summary()}"
        }
    }

    /** The focused card's words, without the hint that comes and goes. */
    private fun card(): String = Screen.focusedText().split(" | ").filterNot { it == HINT }.joinToString(" | ")

    /** The For you title of the row that has the focus: the nearest row title above it, when that is a For you one. */
    private fun forYouRow(): String? {
        val top = Screen.focusedBounds()?.top ?: return null
        val title = Screen.seen()
            .filter { seen -> seen.bounds.bottom <= top && ROW_TITLES.any { seen.says(it, ignoreCase = true) } }
            .maxByOrNull { it.bounds.bottom }?.label
        return title?.takeIf { it.startsWith(FOR_YOU, ignoreCase = true) }?.lowercase()
    }

    /** A Silo sign-in from fresh data: the code screen's "Use a password", then name and password. */
    private fun signIn() {
        val user = Fixture.siloUser
        Nixie.clearData()
        Nixie.launch()
        SignIn.addServer(user.server)
        Screen.waitFor(USE_A_PASSWORD, CONNECT_MS)
        Remote.focusOn(USE_A_PASSWORD, { Remote.right() }, max = 2, keyName = "Right")
        Remote.ok()
        Screen.waitFor(USERNAME)
        SignIn.typeIntoFocusedField(user.name)
        // The keyboard's done key signs in with the name alone (a password is optional on Silo): refused, and the form
        // is left in its typing state. Back ends that, then the password goes into its own field, below the name's.
        Thread.sleep(SETTLE_MS)
        if (Screen.shows(TYPING)) Remote.back()
        Remote.up(FORM_UP)
        Remote.focusOn(EMPTY_PASSWORD, { Remote.down() }, max = 2, keyName = "Down")
        SignIn.typeIntoFocusedField(user.password)
        SignIn.landHome()
    }

    private companion object {
        const val ROWS = 3
        const val MAX_PRESSES = 8
        const val FOR_YOU = "Because you"
        const val HINT = "Hold OK for options"
        const val USE_A_PASSWORD = "Use a password"
        const val USERNAME = "USERNAME"
        const val TYPING = "Typing"
        const val SETTLE_MS = 3_000L
        const val EMPTY_PASSWORD = "optional"
        const val FORM_UP = 3
        val ROW_TITLES = listOf(FOR_YOU, "Continue watching", "Up next", "watchlist", "Christmas")
        const val CONNECT_MS = 30_000L
        const val PAGE_MS = 20_000L
    }
}
