// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.b

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mbustos27.nixie.tv.gate.kit.Fixture
import io.github.mbustos27.nixie.tv.gate.kit.Gate
import io.github.mbustos27.nixie.tv.gate.kit.GateRule
import io.github.mbustos27.nixie.tv.gate.kit.Home
import io.github.mbustos27.nixie.tv.gate.kit.Nixie
import io.github.mbustos27.nixie.tv.gate.kit.Remote
import io.github.mbustos27.nixie.tv.gate.kit.Screen
import io.github.mbustos27.nixie.tv.gate.kit.check
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV 1.1.1, "Nixie browsing with fewer clicks": F1 (Up next plays on OK, its page is in the card's menu), F3 (an
 * episode's page has Go to show) and F4 (the first Back from a page's titles goes to the top bar, Back there goes home;
 * Movies to Shows is Back, Right, OK). The fixture: Up next holds two shows (`_real-jellyfin.md`).
 */
@RunWith(AndroidJUnit4::class)
class FewerClicksGate {
    @get:Rule val gate = GateRule()

    @Test fun f4_backFromALibrarysTitles_goesToTheBar_thenHome() {
        Pages.home()
        Pages.library(Pages.MOVIES_ENTRY, Pages.MOVIES)
        intoTitles()
        Keys.back()
        check(waitUntil(BACK_MS) { Bar.focused() }) { "Back from the Movies titles left the focus on ${focus()}, not the bar" }
        check(focus().text == Pages.MOVIES_ENTRY) { "Back from the Movies titles put the focus on ${focus()}, not the bar's '${Pages.MOVIES_ENTRY}'" }
        check(Pages.onPage(Pages.MOVIES)) { "Back from the titles left the Movies page: ${Screen.summary()}" }
        Keys.back()
        check(waitUntil(BACK_MS) { Home.shown() }) { "Back on the bar did not go home: ${Screen.summary()}" }
    }

    /**
     * TV 1.5.0: Back as soon as the page shows, before a title has the focus (from fresh data its titles take longest),
     * goes to the bar too, not to Home.
     */
    @Test fun f4_backAsSoonAsALibraryOpens_goesToTheBar_thenHome() {
        Nixie.forgetState()
        Pages.home()
        Bar.enter()
        Rows.focusOn(Pages.MOVIES_ENTRY, max = MAX_ACROSS, keyName = "Right") { Keys.right() }
        Gate.device.pressDPadCenter()
        check(waitUntil(PAGE_MS) { Pages.onPage(Pages.MOVIES) }) { "OK on Movies did not open it: ${Screen.summary()}" }
        val at = focus()
        Log.i("NixieGate", "Back at once, the focus on $at (${at.bounds})")
        Keys.back()
        check(waitUntil(BACK_MS) { Bar.focused() }) { "Back at once, from $at, left the focus on ${focus()}, not the bar" }
        // not taken back by the titles as they come in, and still on Movies
        Thread.sleep(SETTLE_MS)
        check(focus().text == Pages.MOVIES_ENTRY && Pages.onPage(Pages.MOVIES)) {
            "Back at once, from $at, ended on ${focus()}: ${Screen.summary()}"
        }
        Keys.back()
        check(waitUntil(BACK_MS) { Home.shown() }) { "Back on the bar did not go home: ${Screen.summary()}" }
    }

    @Test fun f4_moviesToShows_isBackRightOk() {
        Pages.home()
        Pages.library(Pages.MOVIES_ENTRY, Pages.MOVIES)
        intoTitles()
        Keys.back()
        check(waitUntil(BACK_MS) { Bar.focused() }) { "Back from the Movies titles left the focus on ${focus()}, not the bar" }
        Rows.focusOn(Pages.SHOWS_ENTRY, max = MAX_ACROSS, keyName = "Right") { Keys.right() }
        Rows.okOn(Pages.SHOWS_ENTRY)
        Pages.waitOn(Pages.SHOWS)
    }

    @Test fun f1_upNext_okPlays_andBackComesToTheSameCard() {
        Pages.home()
        val card = upNextCard()
        Remote.ok()
        check(waitUntil(PAGE_MS) { !Home.shown() }) { "OK on Up next's $card did nothing: ${Screen.summary()}" }
        // The player, not the episode's page (whose buttons include Go to show).
        Thread.sleep(SETTLE_MS)
        check(!Screen.shows(GO_TO_SHOW)) { "OK on Up next's $card opened the episode's page, not the player" }
        Keys.back()
        check(waitUntil(PAGE_MS) { Home.shown() }) { "Back from the player did not come home: ${Screen.summary()}" }
        check(waitUntil(BACK_MS) { focus().text.contains(card.name) }) {
            "Back from the player put the focus on ${focus()}, not Up next's $card"
        }
    }

    @Test fun f1_upNextsMenu_hasDetails_noRemove() {
        Pages.home()
        val card = upNextCard()
        Remote.menu()
        Screen.waitFor(DETAILS, SHEET_MS, "the card's menu (Details) on Up next's $card")
        check(!Screen.shows(REMOVE_CW)) { "Up next's menu offers '$REMOVE_CW'" }
        // TV 1.2 (B8): Hide show is Silo's (its home dismissals); a Jellyfin server's menu has none.
        check(!Screen.shows(HIDE_SHOW)) { "Up next's menu on Jellyfin offers '$HIDE_SHOW'" }
        check(Screen.focusedText().contains(CANCEL)) { "Up next's menu opened on '${Screen.focusedText()}', not Cancel" }
        Remote.focusOn(DETAILS, { Remote.right() }, max = 2, keyName = "Right")
        Remote.ok()
        // Details: the episode's page, with its way up to the show (F3).
        // The card's menu has a Go to show of its own (the episode trail), so the menu has to be gone first.
        check(waitUntil(PAGE_MS) { !Screen.shows(CANCEL) && Screen.shows(GO_TO_SHOW) }) {
            "the episode's page (Go to show) did not show after Details on $card: ${Screen.summary()}"
        }
        Keys.back()
        check(waitUntil(PAGE_MS) { Home.shown() }) { "Back from the episode's page did not come home: ${Screen.summary()}" }
        check(waitUntil(BACK_MS) { focus().text.contains(card.name) }) {
            "Back from the episode's page put the focus on ${focus()}, not Up next's $card"
        }
    }

    @Test fun f3_episodePage_goToShow_opensTheShowOnItsSeason() {
        Pages.home()
        Pages.longShow()
        Pages.season(2)
        Remote.ok()
        Screen.waitFor(GO_TO_SHOW, PAGE_MS, "Go to show on a season 2 episode's page")
        Rows.focusOn(GO_TO_SHOW, max = MAX_ACROSS, keyName = "Right") { Keys.right() }
        Rows.okOn(GO_TO_SHOW)
        // The show's page has no Go to show, and lists season 2's episodes.
        check(waitUntil(PAGE_MS) { !Screen.shows(GO_TO_SHOW) && Screen.texts().any { "of season 2," in it } }) {
            "Go to show did not open the show on season 2: ${Screen.summary()}"
        }
        Keys.back()
        Screen.waitFor(GO_TO_SHOW, PAGE_MS, "the episode's page again after Back from the show")
    }

    /** From the bar or Home's first row: Down into the titles, off the bar and the tabs. */
    private fun intoTitles() {
        var downs = 0
        while (Bar.focused() || (focus().bounds?.height() ?: 0) < POSTER_MIN_PX) {
            check(downs < MAX_DOWNS) { "Down x$MAX_DOWNS never reached the titles; focus on ${focus()}" }
            Keys.go { Keys.down() }
            downs++
        }
    }

    /** Home's Up next, its first card focused; the card. */
    private fun upNextCard(): Focus {
        val shows = nextUpShows()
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

    private fun nextUpShows(): List<String> =
        ServerFacts.nextUpShows(Fixture.basics, UP_NEXT_LIMIT).map { it.take(SHOW_PREFIX) }.also {
            check(it.isNotEmpty()) { "the fixture's Up next is empty (upnext.py)" }
        }

    private companion object {
        const val PAGE_MS = 20_000L
        const val BACK_MS = 6_000L
        const val SHEET_MS = 5_000L
        const val SETTLE_MS = 2_000L
        const val MAX_DOWNS = 4
        const val MAX_ACROSS = 6
        const val POSTER_MIN_PX = 200
        const val UP_NEXT_LIMIT = 24
        const val SHOW_PREFIX = 20
        const val GO_TO_SHOW = "Go to show"
        const val DETAILS = "Details"
        const val CANCEL = "Cancel"
        const val REMOVE_CW = "Remove"
        const val HIDE_SHOW = "Hide show"
    }
}
