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
import io.github.mbustos27.nixie.tv.gate.kit.fail
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import org.json.JSONObject
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV 1.5: Home's For you rows on a Silo profile (the TV's Silo-native fake, with three taste clusters). The remote walks
 * down through all three and back up, each row keeps its own card, and Back from a title's page returns to its card.
 * Part of a title played, on Home or in See all, and Back: its card has the focus where it was.
 * A row that holds more than Home shows ends with See all, whose page has Silo's words as its title and more titles than
 * Home; a profile with one taste cluster has one row and no gap below it. (A Jellyfin profile: RowsGate's
 * home_endsAtUpNext_withNoForYouRows.)
 */
@RunWith(AndroidJUnit4::class)
class ForYouGate {
    @get:Rule val gate = GateRule()

    @After fun accountsChanged() = Nixie.forgetState()

    @Test fun forYouRows_focusGoesThroughThem_andComesBack() {
        tasteRows(ROWS)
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

    @Test fun seeAll_opensTheRow_andBackReturnsToIt() {
        tasteRows(ROWS)
        signIn()
        Themes.wear(Gate.theme)
        val row = toForYou()
        val onHome = linkedSetOf(card())
        repeat(HOME_CARDS) {
            Remote.right()
            if (card() != SEE_ALL) onHome += card()
        }
        check(onHome.size == HOME_CARDS && card() == SEE_ALL) {
            "'$row' showed ${onHome.size} titles, then '${card()}', not $HOME_CARDS and See all"
        }

        Remote.ok()
        // The page: Silo's words as its title and a count, which Home's rows don't have.
        check(waitUntil(PAGE_MS) { counted() != null }) { "See all of '$row' opened nothing: ${Screen.summary()}" }
        val count = counted() ?: 0
        check(count > HOME_CARDS) { "See all of '$row' has $count titles, no more than Home" }
        check(Screen.showsIgnoringCase(row)) { "See all of '$row' does not say so: ${Screen.summary()}" }
        check(waitUntil(PAGE_MS) { card() in onHome }) { "See all's first title has not the focus: '${card()}'" }

        Remote.back()
        check(waitUntil(PAGE_MS) { card() == SEE_ALL && forYouRow() == row }) {
            "Back did not return to See all of '$row': ${Screen.summary()}"
        }
    }

    @Test fun partOfATitlePlayed_backReturnsToItsCard_onHomeAndInSeeAll() {
        tasteRows(ROWS)
        signIn()
        Themes.wear(Gate.theme)
        val row = toForYou()
        val first = card()
        val place = left()
        playPart(first)
        check(waitUntil(PAGE_MS) { card() == first && forYouRow() == row }) {
            "Back from playing '$first' did not return to it in '$row': ${Screen.summary()}"
        }
        stays(first, place)

        // See all, whose first title is another one not started: the focus goes to it and comes back to it.
        repeat(HOME_CARDS) { Remote.right() }
        check(card() == SEE_ALL) { "'$row' did not end with See all: '${card()}'" }
        Remote.ok()
        check(waitUntil(PAGE_MS) { counted() != null && card() == first }) {
            "See all of '$row' does not start with '$first', as Home does: '${card()}'"
        }
        Remote.right()
        val second = card()
        check(second != first && onScreen()) { "Right did not move along See all: ${Screen.summary()}" }
        val placeInAll = left()
        playPart(second)
        check(waitUntil(PAGE_MS) { counted() != null && card() == second }) {
            "Back from playing '$second' did not return to it in See all: ${Screen.summary()}"
        }
        stays(second, placeInAll)
    }

    @Test fun oneTasteCluster_hasOneRow_andNoGapBelowIt() {
        tasteRows(1)
        signIn()
        Themes.wear(Gate.theme)
        val row = toForYou()
        Remote.down()
        val below = forYouRow()
        check(below == null || below == row) { "a second For you row '$below' showed for one taste cluster" }
        if (below == null) {
            // Another row (a holiday's) took its place: a card has the focus, and one Up is back on For you.
            check(card().isNotEmpty()) { "Down from '$row' left the focus on nothing: ${Screen.summary()}" }
            Remote.up()
        }
        check(forYouRow() == row) { "Up did not come back to '$row': ${Screen.summary()}" }
    }

    /** Opens the focused card's page, plays its title from its first button for a while, and comes back with Back. */
    private fun playPart(card: String) {
        Remote.ok()
        check(waitUntil(PAGE_MS) { Screen.focusedText().startsWith(PLAY) }) { "'$card' opened no page with Play: ${Screen.summary()}" }
        Remote.ok()
        check(waitUntil(PAGE_MS) { !Screen.focusedText().startsWith(PLAY) }) { "Play on '$card' did nothing: ${Screen.summary()}" }
        Thread.sleep(PLAYED_MS)
        // Back out of the player (once more when its controls were up): the page now offers Resume
        repeat(2) {
            if (!Screen.showsIgnoringCase(RESUME)) Remote.back()
            waitUntil(LEFT_MS) { Screen.showsIgnoringCase(RESUME) }
        }
        check(Screen.showsIgnoringCase(RESUME)) { "'$card' was not started, or its page is not back: ${Screen.summary()}" }
        Remote.back()
    }

    /** The focus is still on [card] at [place], wholly on screen, once the page's rows were read again. */
    private fun stays(card: String, place: Int?) {
        Thread.sleep(READ_AGAIN_MS)
        check(card() == card && onScreen()) { "'$card' lost the focus or its place: ${Screen.summary()}" }
        check(place != null && abs((left() ?: Int.MAX_VALUE) - place) <= SLACK_PX) { "'$card' moved from $place to ${left()}" }
    }

    private fun left(): Int? = Screen.focusedBounds()?.left

    private fun onScreen(): Boolean = Screen.focusedBounds()?.let {
        it.left >= 0 && it.top >= 0 && it.right <= Gate.device.displayWidth && it.bottom <= Gate.device.displayHeight
    } == true

    /** Down from the top bar to the first For you row; its title. */
    private fun toForYou(): String {
        repeat(MAX_PRESSES) {
            Remote.down()
            forYouRow()?.let { return it }
        }
        fail("Down x$MAX_PRESSES reached no For you row: ${Screen.summary()}")
    }

    /** The titles See all's page says it has ("24 titles"); null off that page. */
    private fun counted(): Int? =
        Screen.texts().firstNotNullOfOrNull { COUNT.find(it)?.groupValues?.get(1)?.toInt() }

    /** Leaves the test user of the fake with [count] taste clusters. */
    private fun tasteRows(count: Int) {
        val connection = (URL("${Fixture.silo.address}/__harness/tv-for-you").openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            connection.outputStream.use { it.write(JSONObject().put("rows", count).toString().toByteArray()) }
            check(connection.responseCode == 200) { "the fake refused $count taste clusters (${connection.responseCode})" }
        } finally {
            connection.disconnect()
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
        const val HOME_CARDS = 16
        const val SEE_ALL = "See all"
        const val PLAY = "Play"
        const val RESUME = "Resume"
        const val PLAYED_MS = 15_000L
        const val LEFT_MS = 6_000L
        const val READ_AGAIN_MS = 4_000L
        const val SLACK_PX = 8
        const val TIMEOUT_MS = 20_000
        val COUNT = Regex("^(\\d+)\\+? titles?$", RegexOption.IGNORE_CASE)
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
