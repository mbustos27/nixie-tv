// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.b

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mbustos27.nixie.tv.gate.kit.Gate
import io.github.mbustos27.nixie.tv.gate.kit.GateRule
import io.github.mbustos27.nixie.tv.gate.kit.Home
import io.github.mbustos27.nixie.tv.gate.kit.Remote
import io.github.mbustos27.nixie.tv.gate.kit.Screen
import io.github.mbustos27.nixie.tv.gate.kit.TopBar
import io.github.mbustos27.nixie.tv.gate.kit.check
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The first-focus rule (TV 1.4.2): no page opens with the focus on a control that changes something (Favorite,
 * Watched, Remove, Hide, Delete, Sign out), so a first OK only plays or browses. On a TV a person's page opened on
 * Favorite, and a show's page once did. One check per kind of page: the page is opened the way a viewer opens it, its
 * late words get time to come, and the focus is read; the report line "first focus" names where it was, per theme.
 */
@RunWith(AndroidJUnit4::class)
class FirstFocusGate {
    @get:Rule val gate = GateRule()

    @Test fun home_andTheCardsMenu() {
        Pages.home()
        Bar.open(TopBar.HOME)
        check(waitUntil(PAGE_MS) { Home.shown() }) { "Home did not show: ${Screen.summary()}" }
        safe("Home")
        if (Bar.focused()) Keys.go { Keys.down() }
        Remote.menu()
        Screen.waitFor(CANCEL, SHEET_MS, "the card's menu on Home's first card")
        Thread.sleep(SHEET_STAY_MS)
        val menu = Screen.focusedText()
        note("the card's menu", menu)
        check(menu.contains(CANCEL)) { "the card's menu opened on '$menu', not on Cancel" }
        Keys.back()
        check(waitUntil(SHEET_MS) { !Screen.shows(CANCEL) }) { "Back did not close the card's menu" }
    }

    @Test fun library_andAMoviesPage() {
        Pages.home()
        Pages.library(Pages.MOVIES_ENTRY, Pages.MOVIES)
        safe("the Movies library")
        Remote.ok()
        check(waitUntil(PAGE_MS) { playOrResume() }) { "OK on a movie's card did not open its page on Play: ${focus()}" }
        safe("a movie's page", mustBe = ::playOrResume)
        Remote.back()
    }

    @Test fun show_episode_andPerson() {
        Pages.home()
        Pages.longShow()
        check(waitUntil(PAGE_MS) { playOrResume() }) { "the show's page opened on ${focus()}, not on Play" }
        safe("a show's page", mustBe = ::playOrResume)

        Pages.season(1)
        safe("a season's episodes")
        Pages.cast()
        Remote.ok()
        Screen.waitFor(SEARCH_LIBRARY, PAGE_MS, "a person's page")
        safe("a person's page")
        check(focus().text.contains(SEARCH_LIBRARY)) { "a person's page opened on ${focus()}, not on Search library" }
        Remote.back()
        check(waitUntil(PAGE_MS) { !Screen.shows(SEARCH_LIBRARY) }) { "Back did not leave the person's page" }

        // Back put the focus on the cast's card again: the episodes are the row above it.
        Rows.focusOn("of season 1", max = 4, keyName = "Up") { Keys.up() }
        Remote.ok()
        Screen.waitFor(GO_TO_SHOW, PAGE_MS, "a season 1 episode's page")
        safe("an episode's page", mustBe = ::playOrResume)
        Remote.back()
    }

    @Test fun collections_search_favorites_andSettings() {
        Pages.home()
        Pages.collections()
        safe("the Collections page")
        Remote.ok()
        check(waitUntil(PAGE_MS) { !Pages.onPage(Pages.COLLECTIONS) && focus().text.isNotBlank() }) {
            "OK on a collection's card did not open its page: ${Screen.summary()}"
        }
        safe("a collection's page")
        Remote.back()

        Bar.open(TopBar.SEARCH)
        check(waitUntil(PAGE_MS) { !Bar.focused() }) { "Search did not take the focus from the bar" }
        safe("Search")

        Bar.open(TopBar.FAVORITES)
        Thread.sleep(STAY_MS)
        safe("Favorites")

        Bar.open(TopBar.SETTINGS)
        Screen.waitFor(ACCOUNT, PAGE_MS, "Settings")
        safe("Settings")
        // Every settings page: the focus moves down the categories, each opens beside them and takes no focus.
        var last = ""
        repeat(MAX_CATEGORIES) {
            val at = focus().text
            if (at == last) return@repeat
            last = at
            check(!changes(at)) { "Settings: the category list has '$at', a control that changes something" }
            Keys.go { Keys.down() }
        }
        Bar.open(TopBar.HOME)
    }

    /** Waits for the page's late words, reads the focus, notes it and fails if it is on a control that changes something. */
    private fun safe(where: String, mustBe: (() -> Boolean)? = null) {
        check(waitUntil(PAGE_MS) { focus().text.isNotBlank() || focus().bounds != null }) { "$where: nothing has the focus" }
        Thread.sleep(STAY_MS)
        val at = focus()
        note(where, at.text)
        check(!changes(at.text)) { "$where opened with the focus on ${at.name}: a first OK would change something" }
        if (mustBe != null) check(mustBe()) { "$where has the focus on $at after its late words came, not on Play" }
    }

    private fun note(where: String, text: String) {
        val line = "first focus | ${Gate.theme} | $where | ${text.split(" | ").firstOrNull().orEmpty().take(NOTE_MAX)}"
        android.util.Log.i("NixieGate", line)
        Gate.out.resolve("first-focus-${Gate.theme}.txt").appendText(line + "\n")
    }

    private fun playOrResume(): Boolean = focus().text.let { it.startsWith(PLAY) || it.startsWith(RESUME) }

    private companion object {
        const val PAGE_MS = 20_000L
        const val SHEET_MS = 6_000L
        const val SHEET_STAY_MS = 800L
        const val MAX_CATEGORIES = 10
        const val NOTE_MAX = 48

        /** Long enough for a page's late words (the next episode, the titles of a collection) to have come. */
        const val STAY_MS = 2_500L
        const val PLAY = "Play"
        const val RESUME = "Resume"
        const val CANCEL = "Cancel"
        const val GO_TO_SHOW = "Go to show"
        const val SEARCH_LIBRARY = "Search library"
        const val ACCOUNT = "Account"

        /** The controls that change something, by the words the focus reads (a button's label or its description). */
        private val CHANGING = Regex(
            "^(Favorite|Unfavorite|Mark (all |season as )?(un)?watched|Remove\\b.*|Hide\\b.*|Delete\\b.*|Sign out|" +
                "Add to favorites|Remove from favorites)$",
        )

        /** A control's own words are in the changing set (a card that merely carries a "Favorite" badge has a title first). */
        fun changes(focusText: String): Boolean = focusText.split(" | ").firstOrNull().orEmpty().trim().let(CHANGING::matches)
    }
}
