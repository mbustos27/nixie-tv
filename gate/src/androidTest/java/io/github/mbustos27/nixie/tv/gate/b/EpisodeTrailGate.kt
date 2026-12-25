// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.b

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mbustos27.nixie.tv.gate.kit.Fixture
import io.github.mbustos27.nixie.tv.gate.kit.GateRule
import io.github.mbustos27.nixie.tv.gate.kit.Home
import io.github.mbustos27.nixie.tv.gate.kit.Remote
import io.github.mbustos27.nixie.tv.gate.kit.Screen
import io.github.mbustos27.nixie.tv.gate.kit.check
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The episode trail: an episode's page has its show and its season as crumbs, one Up from Play, each a press; the
 * season's opens the show on that season with the episode's card focused, and Back from either puts the focus on the
 * crumb again. An episode's card menu on Home has "Go to Season N" and "Go to show", one Up from Cancel, and Back from
 * the page they open puts the focus on the card again. The fixture: the long show's season 2, and Up next's shows.
 */
@RunWith(AndroidJUnit4::class)
class EpisodeTrailGate {
    @get:Rule val gate = GateRule()

    @Test fun seasonCrumb_opensTheShowOnTheEpisode_andBackRestoresTheCrumb() {
        Pages.home()
        Pages.longShow()
        Pages.season(2)
        val card = focus()
        Remote.ok()
        Screen.waitFor(GO_TO_SHOW, PAGE_MS, "a season 2 episode's page")
        check(!focus().text.contains(GO_TO_SEASON)) { "the episode's page opened on a crumb, not on Play: ${focus()}" }

        Keys.go { Keys.up() }
        check(focus().text.contains("$GO_TO_SEASON 2")) { "Up from Play is ${focus()}, not the season's crumb" }
        Remote.ok()
        check(waitUntil(PAGE_MS) { onShowsSeason(2) }) { "the season's crumb did not open the show on season 2: ${Screen.summary()}" }
        check(waitUntil(LAND_MS) { focus().text.contains(card.name) }) {
            "the show's page put the focus on ${focus()}, not on the episode's card ${card.name}"
        }

        Keys.back()
        Screen.waitFor(GO_TO_SHOW, PAGE_MS, "the episode's page again after Back from the show")
        check(waitUntil(BACK_MS) { focus().text.contains("$GO_TO_SEASON 2") }) {
            "Back from the show put the focus on ${focus()}, not the season's crumb"
        }
    }

    @Test fun showCrumb_opensTheShow_andBackRestoresTheCrumb() {
        Pages.home()
        Pages.longShow()
        Pages.season(2)
        Remote.ok()
        Screen.waitFor(GO_TO_SHOW, PAGE_MS, "a season 2 episode's page")

        Keys.go { Keys.up() }
        Keys.go { Keys.left() }
        // The crumb reads "Go to show <name>"; the page's button is "Go to show" alone, in the row below.
        val crumb = focus()
        check(crumb.text.contains("$GO_TO_SHOW ")) { "Up, Left from Play is $crumb, not the show's crumb" }
        Keys.go { Keys.left() }
        check(focus().text == crumb.text) { "Left from the show's crumb left the line for ${focus()}" }
        Remote.ok()
        check(waitUntil(PAGE_MS) { onShowsSeason(2) }) { "the show's crumb did not open the show on season 2: ${Screen.summary()}" }
        // TV 1.4.2: on the season's chip, never on a button that changes something (on a TV it was Favorite).
        check(waitUntil(LAND_MS) { onSeasonChip(2) }) {
            "the show's page put the focus on ${focus()}, not on season 2's chip"
        }
        Thread.sleep(STAY_MS)
        check(onSeasonChip(2)) { "the focus left season 2's chip for ${focus()}" }

        Keys.back()
        Screen.waitFor(GO_TO_SHOW, PAGE_MS, "the episode's page again after Back from the show")
        check(waitUntil(BACK_MS) { focus().text == crumb.text }) {
            "Back from the show put the focus on ${focus()}, not the show's crumb"
        }
    }

    /**
     * TV 1.4.2: a page opens on its Play button and stays there. A show's Play gets its words a moment after the page
     * ("Play S1 E1" once the next episode is known), and with them the focus fell to Favorite.
     */
    @Test fun pages_openOnPlay_andStayThere() {
        Pages.home()
        Pages.longShow()
        check(waitUntil(PAGE_MS) { focus().text.contains(PLAY) || focus().text.contains(RESUME) }) {
            "the show's page opened on ${focus()}, not on Play"
        }
        Thread.sleep(STAY_MS)
        check(focus().text.contains(PLAY) || focus().text.contains(RESUME)) { "the focus left the show's Play for ${focus()}" }

        Pages.season(2)
        Remote.ok()
        Screen.waitFor(GO_TO_SHOW, PAGE_MS, "a season 2 episode's page")
        Thread.sleep(STAY_MS)
        check(focus().text.contains(PLAY) || focus().text.contains(RESUME)) { "the episode's page opened on ${focus()}, not on Play" }
        // Up to the trail, into the show and back twice, then the same episode again: Play again, not the crumb.
        Keys.go { Keys.up() }
        Keys.go { Keys.left() }
        Remote.ok()
        check(waitUntil(PAGE_MS) { onShowsSeason(2) }) { "the show's crumb did not open the show: ${Screen.summary()}" }
        Keys.back()
        Screen.waitFor(GO_TO_SHOW, PAGE_MS, "the episode's page again after Back from the show")
        Keys.back()
        check(waitUntil(PAGE_MS) { onShowsSeason(2) }) { "Back from the episode's page did not show the show: ${Screen.summary()}" }
        check(waitUntil(BACK_MS) { focus().text.contains("of season 2") }) { "Back put the focus on ${focus()}, not the episode's card" }
        Remote.ok()
        Screen.waitFor(GO_TO_SHOW, PAGE_MS, "the episode's page, opened again")
        Thread.sleep(STAY_MS)
        check(focus().text.contains(PLAY) || focus().text.contains(RESUME)) {
            "the episode's page, opened again, has the focus on ${focus()}, not on Play"
        }
    }

    @Test fun cardMenu_goToSeason_opensTheShow_andBackRestoresTheCard() {
        Pages.home()
        val card = upNextCard()
        Remote.menu()
        Screen.waitFor(DETAILS, SHEET_MS, "the card's menu (Details) on Up next's $card")
        check(Screen.focusedText().contains(CANCEL)) { "Up next's menu opened on '${Screen.focusedText()}', not Cancel" }

        Keys.go { Keys.up() }
        check(focus().text.contains(GO_TO_SEASON)) { "Up from Cancel is ${focus()}, not the season's entry" }
        Remote.ok()
        check(waitUntil(PAGE_MS) { !Home.shown() && !Screen.shows(CANCEL) && Screen.texts().any { "of season " in it } }) {
            "Go to season did not open the show's page on a season: ${Screen.summary()}"
        }
        check(!Screen.shows(GO_TO_SHOW)) { "Go to season opened the episode's page, not the show's" }

        Keys.back()
        check(waitUntil(PAGE_MS) { Home.shown() }) { "Back from the show's page did not come home: ${Screen.summary()}" }
        check(waitUntil(BACK_MS) { focus().text.contains(card.name) }) {
            "Back from the show's page put the focus on ${focus()}, not Up next's $card"
        }
    }

    @Test fun cardMenu_goToShow_isBesideGoToSeason() {
        Pages.home()
        val card = upNextCard()
        Remote.menu()
        Screen.waitFor(DETAILS, SHEET_MS, "the card's menu (Details) on Up next's $card")
        Keys.go { Keys.up() }
        Keys.go { Keys.right() }
        check(focus().text.contains(GO_TO_SHOW)) { "Up, Right from Cancel is ${focus()}, not Go to show" }
        Keys.go { Keys.down() }
        check(Screen.focusedText().contains(CANCEL)) { "Down from the menu's ways up is '${Screen.focusedText()}', not Cancel" }
        Keys.back()
        check(waitUntil(BACK_MS) { !Screen.shows(CANCEL) && focus().text.contains(card.name) }) {
            "Back from the menu put the focus on ${focus()}, not Up next's $card"
        }
    }

    /** The focus is on [season]'s chip in the show's season row (not a crumb, not an episode's card). */
    private fun onSeasonChip(season: Int): Boolean = focus().text.let { it.contains("Season $season") && !it.contains(GO_TO_SEASON) }

    /** The show's page (no Go to show button), listing [season]'s episodes. */
    private fun onShowsSeason(season: Int): Boolean =
        !Screen.shows(GO_TO_SHOW) && Screen.texts().any { "of season $season," in it }

    /** Home's Up next, its first card focused; the card. */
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
        const val SHEET_MS = 5_000L

        /** The landing waits six seconds for its card at most; a little more for the emulator. */
        const val LAND_MS = 10_000L
        const val MAX_DOWNS = 4
        const val UP_NEXT_LIMIT = 24
        const val SHOW_PREFIX = 20
        /** Long enough for a page's late words (the next episode, the progress) to have come. */
        const val STAY_MS = 2_500L
        const val PLAY = "Play"
        const val RESUME = "Resume"
        const val GO_TO_SHOW = "Go to show"
        const val GO_TO_SEASON = "Go to Season"
        const val DETAILS = "Details"
        const val CANCEL = "Cancel"
    }
}
