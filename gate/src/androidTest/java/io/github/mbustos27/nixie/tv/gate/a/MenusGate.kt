// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.a

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mbustos27.nixie.tv.gate.kit.Fixture
import io.github.mbustos27.nixie.tv.gate.kit.Gate
import io.github.mbustos27.nixie.tv.gate.kit.GateRule
import io.github.mbustos27.nixie.tv.gate.kit.Home
import io.github.mbustos27.nixie.tv.gate.kit.Jellyfin
import io.github.mbustos27.nixie.tv.gate.kit.Nixie
import io.github.mbustos27.nixie.tv.gate.kit.Profiles
import io.github.mbustos27.nixie.tv.gate.kit.Remote
import io.github.mbustos27.nixie.tv.gate.kit.Screen
import io.github.mbustos27.nixie.tv.gate.kit.Settings
import io.github.mbustos27.nixie.tv.gate.kit.SignIn
import io.github.mbustos27.nixie.tv.gate.kit.Themes
import io.github.mbustos27.nixie.tv.gate.kit.TopBar
import io.github.mbustos27.nixie.tv.gate.kit.check
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every menu and dialog item does only what it says, nothing passes through to what is under it, and Back closes it
 * leaving everything as it was: Continue watching's card menu, the quit question, removing a profile, and the
 * settings take-over question after a sign-in.
 */
@RunWith(AndroidJUnit4::class)
class MenusGate {
    @get:Rule val gate = GateRule()

    @Test fun continueWatchingMenu_backAndCancelKeep_removeAndUndo() {
        Nixie.signedIn()
        val title = firstContinueWatchingCard()

        // The menu key opens it; Back closes it and the card keeps the focus.
        Remote.menu()
        check(
            waitUntil(SHEET_MS) { Screen.shows(CW_SHEET) },
        ) { "the menu key on '$title' opened no menu: ${Screen.summary()}" }
        check(
            Screen.focusedText().contains(CANCEL),
        ) { "the card's menu opened with the focus on '${Screen.focusedText()}', not Cancel" }
        // TV 1.4.2: the focus is the menu's only filled button. Remove was filled in the accent too, so with the focus
        // on Cancel two buttons were orange and the one that takes something away looked like the one to press.
        val fills = listOf(CANCEL, CW_SHEET, REMOVE).associateWith { fillOf(it) }
        check(apart(fills.getValue(REMOVE), fills.getValue(CW_SHEET)) < SAME_FILL) {
            "Remove is filled unlike Details with the focus on Cancel: $fills"
        }
        check(apart(fills.getValue(CANCEL), fills.getValue(CW_SHEET)) > OTHER_FILL) {
            "the focused Cancel is not filled apart from the other buttons: $fills"
        }
        check(!Screen.shows(CW_LINE)) { "the menu's line about Remove shows with the focus on Cancel" }
        // TV 1.2 (B8): Hide show is Silo's (its home dismissals); a Jellyfin server's menu has none.
        check(!Screen.shows(HIDE_SHOW)) { "the card's menu on Jellyfin offers '$HIDE_SHOW'" }
        Remote.back()
        check(waitUntil(SHEET_MS) { !Screen.shows(CW_SHEET) }) { "Back did not close the card's menu" }
        check(
            Screen.focusedText().contains(title) && Home.shown(),
        ) { "Back on the card's menu left '${Screen.focusedText()}' focused, not '$title'" }

        // Holding OK opens it too, and does not open the title underneath.
        Remote.longOk()
        check(
            waitUntil(SHEET_MS) { Screen.shows(CW_SHEET) },
        ) { "holding OK on '$title' opened no menu: ${Screen.summary()}" }
        check(Screen.showsIgnoringCase(CONTINUE_ROW)) { "holding OK on '$title' left Home: ${Screen.summary()}" }
        check(
            Screen.focusedText().contains(CANCEL),
        ) { "holding OK pressed past Cancel: the focus is on '${Screen.focusedText()}'" }
        Remote.ok()
        check(waitUntil(SHEET_MS) { !Screen.shows(CW_SHEET) }) { "Cancel did not close the card's menu" }
        check(
            Screen.focusedText().contains(title),
        ) { "Cancel took '$title' away: the focus is on '${Screen.focusedText()}'" }

        // Remove takes out that card only, the focus stays in its place on the Undo card (for 10 s), and OK there puts
        // it back, resume point and all. Should the check stop in between, the resume point is put back on the server.
        val others = rowTitles() - title
        var undone = false
        try {
            Remote.menu()
            Screen.waitFor(CW_SHEET)
            Remote.focusOn(REMOVE, { Remote.right() }, max = 3, keyName = "Right")
            // TV 1.4.2: with the focus on Remove the menu says what Remove does, before the press.
            check(waitUntil(SHEET_MS) { Screen.shows(CW_LINE) }) { "on Remove the menu does not say what it does: ${Screen.summary()}" }
            Remote.ok()
            // The Undo card stands in its place; themes that write on their cards (Cinematic) give it no caption.
            check(Screen.waitFocus(Screen.WAIT_MS) { it.contains(UNDO) }) {
                "after Remove the focus went to '${Screen.focusedText()}', not the Undo card in '$title''s place"
            }
            // OK at once: the Undo card lasts 10 s, and a whole-screen read can take seconds on the emulator (after the
            // 10 s an OK plays the next card, as designed). The rest of the row is compared after the Undo.
            Remote.ok()
            undone = waitUntil(Screen.WAIT_MS) { !Screen.shows(UNDO) && Screen.focusedText().contains(title) }
            check(undone) { "Undo did not bring '$title' back: focus on '${Screen.focusedText()}', row ${rowTitles()}" }
            val row = rowTitles()
            check(others.all { it in row }) { "Remove and Undo of '$title' lost others: ${others - row.toSet()}" }
        } finally {
            if (!undone) runCatching { Jellyfin.restoreResume(Fixture.basics, title) }
        }
    }

    @Test fun quitQuestion_backAndCancelStay_quitLeaves() {
        Nixie.signedIn()
        askQuit()
        check(
            Screen.focusedText().contains(QUIT),
        ) { "the quit question opened with the focus on '${Screen.focusedText()}', not Quit" }
        Remote.back()
        check(waitUntil(SHEET_MS) { !Screen.shows(QUIT_TITLE) }) { "Back did not close the quit question" }
        check(Nixie.inFront() && Home.shown()) { "Back on the quit question left Home: ${Screen.summary()}" }

        askQuit()
        Remote.focusOn(CANCEL, { Remote.left() }, max = 2, keyName = "Left")
        Remote.ok()
        check(waitUntil(SHEET_MS) { !Screen.shows(QUIT_TITLE) }) { "Cancel did not close the quit question" }
        check(Nixie.inFront() && Home.shown()) { "Cancel on the quit question left Home: ${Screen.summary()}" }

        askQuit()
        Remote.focusOn(QUIT, { Remote.right() }, max = 2, keyName = "Right")
        Remote.ok()
        check(waitUntil(Screen.WAIT_MS) { !Nixie.inFront() }) { "Quit did not leave Nixie: ${Screen.summary()}" }
        // Quitting keeps the sign-in.
        Nixie.launch()
        check(
            waitUntil(Screen.WAIT_MS * 2) { Home.shown() },
        ) { "after Quit, Nixie opened ${Screen.summary()} instead of Home" }
    }

    @Test fun removeProfile_backAndCancelKeep_removeTakesOnlyThatProfile() {
        val first = Fixture.basics
        val second = Fixture.other
        Nixie.signedIn(first)
        TopBar.open(TopBar.PROFILE)
        Profiles.waitShown()
        Profiles.otherUser()
        SignIn.withPassword(second)
        SignIn.landHome()
        Themes.wear(Gate.theme)
        Nixie.forgetState()

        openRemoveProfile()
        Remote.back()
        check(
            waitUntil(SHEET_MS) { !Screen.shows(Settings.REMOVE_TITLE) },
        ) { "Back did not close 'Remove profile from this device?'" }
        check(
            Screen.focusedText() == Settings.REMOVE,
        ) { "Back on the remove question left the focus on '${Screen.focusedText()}', not Remove" }
        check(Home.reach()) { "Home did not come back from Settings" }
        check(Settings.signedInName().contains(second.name)) { "Back on the remove question changed the profile" }

        openRemoveProfile()
        check(
            Screen.focusedText().contains(CANCEL),
        ) { "the remove question opened on '${Screen.focusedText()}', not Cancel" }
        Remote.ok()
        check(
            waitUntil(SHEET_MS) { !Screen.shows(Settings.REMOVE_TITLE) },
        ) { "Cancel did not close the remove question" }
        check(Home.reach()) { "Home did not come back from Settings" }
        check(Settings.signedInName().contains(second.name)) { "Cancel on the remove question removed ${second.name}" }

        openRemoveProfile()
        Remote.down()
        check(
            Screen.focusedText().contains(Settings.REMOVE),
        ) { "below Cancel was '${Screen.focusedText()}', not a Remove" }
        Remote.ok()
        Profiles.waitShown()
        val names = Profiles.names()
        check(second.name !in names) { "Remove left ${second.name} in Who's watching?: $names" }
        check(first.name in names) { "removing ${second.name} took ${first.name} off too: $names" }
        Profiles.pick(first.name)
        check(
            waitUntil(Screen.WAIT_MS * 2) { Home.shown() },
        ) { "${first.name} needed more than a pick after another profile went: ${Screen.summary()}" }
    }

    @Test fun takeOverSettingsQuestion_backCloses_andHomeStays() {
        val user = Fixture.basics
        Nixie.clearData()
        Nixie.launch()
        SignIn.addServer(user.server)
        SignIn.withPassword(user)
        val offered = waitUntil(
            TAKE_OVER_MS,
        ) { Screen.shows(SignIn.RESTORE_TITLE) || Home.shown() } && Screen.shows(SignIn.RESTORE_TITLE)
        assumeTrue("the server keeps no settings of ${user.name} from another device yet", offered)
        Remote.back()
        check(
            waitUntil(SHEET_MS) { !Screen.shows(SignIn.RESTORE_TITLE) },
        ) { "Back did not close 'Take over your settings?'" }
        check(
            waitUntil(Screen.WAIT_MS) { Home.shown() },
        ) { "Back on 'Take over your settings?' left no Home: ${Screen.summary()}" }
        Nixie.forgetState()
    }

    /** From Home: the first card of Continue watching, focused; its title. */
    private fun firstContinueWatchingCard(): String {
        TopBar.focus(TopBar.HOME)
        Remote.down()
        // The card says its hint ("Hold OK for options"), its title and its year: the title is the line that is neither.
        val title = Screen.focusedText().split(
            " | ",
        ).firstOrNull { !it.startsWith(HOLD_HINT) && !it.matches(YEAR) }.orEmpty()
        check(title.isNotBlank() && Screen.showsIgnoringCase(CONTINUE_ROW)) {
            "Down from the top bar did not land on a Continue watching card: '${Screen.focusedText()}'"
        }
        return title
    }

    /** The titles in Continue watching that the screen shows (its cards' first lines). */
    private fun rowTitles(): List<String> {
        val header = Screen.boundsOf(CONTINUE_ROW, ignoreCase = true) ?: return emptyList()
        val next = Screen.boundsOf(Home.UP_NEXT, ignoreCase = true)
        return Screen.seen().mapNotNull { seen ->
            val b = seen.bounds
            val text = seen.text
            if (text != null && b.top > header.bottom && (next == null || b.bottom < next.top) && !text.matches(
                    YEAR,
                )
            ) {
                text
            } else {
                null
            }
        }.distinct()
    }

    /** Back from Home until the quit question shows (the first Back may only move the focus up to the bar). */
    private fun askQuit() {
        check(Home.reach()) { "no Home to quit from" }
        repeat(MAX_BACKS) {
            if (Screen.shows(QUIT_TITLE)) return
            Remote.back()
            waitUntil(SHEET_MS) { Screen.shows(QUIT_TITLE) }
        }
        check(Screen.shows(QUIT_TITLE)) { "Back from Home never asked '$QUIT_TITLE': ${Screen.summary()}" }
    }

    /** The fill of the menu button whose words are exactly [label]: its color just inside its left end, as R, G, B. */
    private fun fillOf(label: String): List<Int> {
        val seen = Screen.seen().firstOrNull { it.text == label || it.description == label }
        val words = checkNotNull(seen) { "the menu shows no '$label' button: ${Screen.summary()}" }.bounds
        val shot = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()) { "no screenshot" }
        // The node is the button, or its words inside it: either way this point is on the button's fill, clear of
        // the words and of a rounded end.
        val x = if (words.height() >= BUTTON_MIN_PX) words.left + FILL_INSET_PX else words.left - FILL_INSET_PX / 2
        val pixel = shot.getPixel(x.coerceIn(0, shot.width - 1), words.centerY().coerceIn(0, shot.height - 1))
        return listOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
    }

    /** How far apart two fills are: the largest difference of a channel. */
    private fun apart(a: List<Int>, b: List<Int>): Int = a.indices.maxOf { kotlin.math.abs(a[it] - b[it]) }

    private fun openRemoveProfile() {
        Settings.openAccount()
        Settings.controlOf(REMOVE_ROW)
        Remote.ok()
        check(
            waitUntil(SHEET_MS) { Screen.shows(Settings.REMOVE_TITLE) },
        ) { "Remove opened no question: ${Screen.summary()}" }
    }

    private companion object {
        // TV 1.1.1 (F1): the card's menu (Cancel, Details, Remove). TV 1.4.2: known by its Details button, which no
        // other screen of these checks shows (its line about Remove is there only while the focus is on Remove).
        const val CW_SHEET = "Details"
        const val CW_LINE = "Remove takes it out of Continue watching"
        const val CONTINUE_ROW = "Continue watching"
        const val CANCEL = "Cancel"
        const val REMOVE = "Remove"
        const val HIDE_SHOW = "Hide show"
        const val UNDO = "Select to undo"
        const val QUIT_TITLE = "Quit Nixie?"
        const val QUIT = "Quit"
        const val REMOVE_ROW = "Remove from this device"
        const val SHEET_MS = 5_000L
        const val BUTTON_MIN_PX = 44
        const val FILL_INSET_PX = 16
        const val SAME_FILL = 14
        const val OTHER_FILL = 40
        const val TAKE_OVER_MS = 60_000L
        const val MAX_BACKS = 3
        const val HOLD_HINT = "Hold OK"
        val YEAR = Regex("^\\d{4}$")
    }
}
