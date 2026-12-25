// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import android.app.Application
import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import android.view.KeyEvent.KEYCODE_DPAD_LEFT
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Nixie: holding OK on a Continue watching card opens the Remove sheet; the held key removes nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class NixieRemoveSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private val item = MediaItem(
        id = UUID(3, 3),
        kind = ItemKind.Movie,
        title = "Harbor Lights",
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = null,
        genres = emptyList(),
        overview = null,
        parentTitle = null,
        seasonNumber = null,
        episodeNumber = null,
        progress = 0.4f,
        remainingMinutes = 30,
        unwatchedCount = null,
        isFavorite = false,
        played = false,
        childCount = null,
        quality = null,
        posterUrl = null,
        thumbUrl = null,
        backdropUrl = null,
    )

    private var removed = 0
    private var cancelled = 0
    private var details = 0
    private var hidden = 0

    /**
     * The card, focusable like a Continue watching card, and the sheet open for it. TV 1.1.1 (F1): [menu] makes it the
     * card's menu, with Details; [removable] off is Up next's menu. TV 1.2 (B8): [hideable] is an episode's card on Silo.
     */
    private fun sheet(
        menu: Boolean = false,
        removable: Boolean = true,
        hideable: Boolean = false,
        of: MediaItem = item,
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    val card = remember { FocusRequester() }
                    var asked by remember { mutableStateOf<MediaItem?>(of) }
                    Column {
                        // Home has more to focus than the card: the bar, the hero, other rows.
                        Box(Modifier.size(200.dp).testTag("bar").focusable())
                        Box(Modifier.size(200.dp).testTag("card").focusRequester(card).focusable())
                    }
                    NixieRemoveSheetHost(
                        asked,
                        onRemove = {
                            removed++
                            asked = null
                        },
                        onCancel = {
                            cancelled++
                            asked = null
                        },
                        returnTo = { card },
                        onDetails = if (menu) {
                            {
                                details++
                                asked = null
                            }
                        } else {
                            null
                        },
                        removable = { removable },
                        hideable = { hideable },
                        onHide = {
                            hidden++
                            asked = null
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun ok(action: Int, repeat: Int) = key(KEYCODE_DPAD_CENTER, action, repeat)

    private fun key(
        code: Int,
        action: Int = ACTION_DOWN,
        repeat: Int = 0,
    ) {
        compose.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(0, 0, action, code, repeat)))
        compose.waitForIdle()
    }

    @Test
    fun `the sheet opens on Cancel, not on Remove`() {
        sheet()
        compose.onNodeWithText("Cancel").assertIsFocused()
    }

    @Test
    fun `the held OK that opened the sheet presses nothing in it`() {
        sheet()
        // The remote repeats OK while it is held, then lets go.
        ok(ACTION_DOWN, repeat = 5)
        ok(ACTION_DOWN, repeat = 6)
        ok(ACTION_UP, repeat = 0)
        assertEquals(0 to 0, removed to cancelled)
        // A new press works.
        ok(ACTION_DOWN, repeat = 0)
        ok(ACTION_UP, repeat = 0)
        assertEquals(0 to 1, removed to cancelled)
    }

    @Test
    fun `after Remove the focus goes back to the card's place, where the Undo card stands`() {
        sheet()
        compose.onNodeWithText("Remove").performClick()
        compose.waitForIdle()
        assertEquals(1, removed)
        compose.onNodeWithTag("card").assertIsFocused()
    }

    @Test
    fun `TV 1_1_1 - the card's menu opens on Cancel, and its Details opens the page without removing`() {
        sheet(menu = true)
        compose.onNodeWithText("Cancel").assertIsFocused()
        compose.onNodeWithText("Remove").assertExists()
        compose.onNodeWithText("Details").performClick()
        compose.waitForIdle()
        assertEquals(Triple(1, 0, 0), Triple(details, removed, cancelled))
    }

    @Test
    fun `TV 1_1_1 - Up next's menu has Details and no Remove`() {
        sheet(menu = true, removable = false)
        compose.onNodeWithText("Details").assertExists()
        compose.onNodeWithText("Remove").assertDoesNotExist()
        compose.onNodeWithText("Remove takes it out", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Cancel").assertIsFocused()
    }

    @Test
    fun `TV 1_1_1 - Remove in the card's menu still removes`() {
        sheet(menu = true)
        compose.onNodeWithText("Remove").performClick()
        compose.waitForIdle()
        assertEquals(Triple(0, 1, 0), Triple(details, removed, cancelled))
        compose.onNodeWithTag("card").assertIsFocused()
    }

    @Test
    fun `TV 1_2 - on Silo an episode's menu has Hide show, says what it does before a press, and opens on Cancel`() {
        sheet(menu = true, hideable = true)
        compose.onNodeWithText("Hide show").assertExists()
        compose.onNodeWithText("Cancel").assertIsFocused()
        compose.onNodeWithText("Hide show").assertIsNotFocused()
        // TV 1.4.2: the line is the focused button's. On Cancel there is none; on Remove, Remove's; on Hide show, its.
        compose.onNodeWithTag(NIXIE_CARD_MENU_LINE_TAG).assertTextEquals("")
        repeat(2) { key(KEYCODE_DPAD_RIGHT) }
        compose.onNodeWithText("Remove").assertIsFocused()
        compose.onNodeWithText("Remove takes it out of Continue watching", substring = true).assertExists()
        compose.onNodeWithText("dropped the show", substring = true).assertDoesNotExist()
        key(KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Hide show").assertIsFocused()
        compose.onNodeWithText(
            "out of Continue watching and Up next until you watch it again",
            substring = true,
        ).assertExists()
        compose.onNodeWithText("Silo may tell it you dropped the show", substring = true).assertExists()
        compose.onNodeWithText("Remove takes it out", substring = true).assertDoesNotExist()
        assertEquals(listOf(0, 0), listOf(hidden, removed))
        // Back on a button that takes nothing away, the line goes.
        repeat(3) { key(KEYCODE_DPAD_LEFT) }
        compose.onNodeWithText("Cancel").assertIsFocused()
        compose.onNodeWithTag(NIXIE_CARD_MENU_LINE_TAG).assertTextEquals("")
    }

    @Test
    fun `TV 1_2 - Hide show hides, removes nothing, and gives the focus back to the card's place`() {
        sheet(menu = true, hideable = true)
        compose.onNodeWithText("Hide show").performClick()
        compose.waitForIdle()
        assertEquals(listOf(1, 0, 0, 0), listOf(hidden, removed, cancelled, details))
        compose.onNodeWithTag("card").assertIsFocused()
    }

    @Test
    fun `TV 1_2 - the remote reaches Hide show from Cancel and presses it, the held OK pressing nothing`() {
        sheet(menu = true, hideable = true)
        ok(ACTION_DOWN, repeat = 4) // the hold that opened the menu
        ok(ACTION_UP, repeat = 0)
        repeat(3) { key(KEYCODE_DPAD_RIGHT) }
        compose.onNodeWithText("Hide show").assertIsFocused()
        ok(ACTION_DOWN, repeat = 0)
        ok(ACTION_UP, repeat = 0)
        assertEquals(listOf(1, 0, 0), listOf(hidden, removed, cancelled))
        compose.onNodeWithTag("card").assertIsFocused()
    }

    @Test
    fun `TV 1_2 - Up next's menu on Silo has Hide show and no Remove`() {
        sheet(menu = true, removable = false, hideable = true)
        compose.onNodeWithText("Hide show").assertExists()
        compose.onNodeWithText("Remove").assertDoesNotExist()
        repeat(2) { key(KEYCODE_DPAD_RIGHT) }
        compose.onNodeWithText("Hide show").assertIsFocused()
        compose.onNodeWithText("until you watch it again", substring = true).assertExists()
    }

    @Test
    fun `TV 1_2 - no Hide show on a card that can't be hidden (Jellyfin, a film)`() {
        sheet(menu = true)
        compose.onNodeWithText("Hide show").assertDoesNotExist()
        compose.onNodeWithText("dropped the show", substring = true).assertDoesNotExist()
    }

    private fun episodeOf(show: String) = item.copy(
        kind = ItemKind.Episode,
        title = "The Lamp Room",
        parentTitle = show,
        seasonNumber = 8,
        episodeNumber = 17,
    )

    @Test
    fun `TV 1_4_2 - an episode's menu names its show and, on a line of its own, which episode`() {
        sheet(menu = true, of = episodeOf("Harbor Lights"))
        compose.onNodeWithTag(NIXIE_CARD_MENU_TITLE_TAG).assertTextEquals("Harbor Lights")
        compose.onNodeWithTag(NIXIE_CARD_MENU_EPISODE_TAG).assertTextEquals("S8 E17")
    }

    @Test
    fun `TV 1_4_2 - a film's menu is headed by its title alone`() {
        sheet(menu = true)
        compose.onNodeWithTag(NIXIE_CARD_MENU_TITLE_TAG).assertTextEquals("Harbor Lights")
        compose.onNodeWithTag(NIXIE_CARD_MENU_EPISODE_TAG).assertDoesNotExist()
    }

    @Test
    fun `TV 1_4_2 - a very long show name does not cut the episode's code off`() = codeSurvives("S8 E17")

    @Test
    @Config(qualifiers = "de-w960dp-h540dp-land-television-xhdpi")
    fun `TV 1_4_2 - a very long show name does not cut the episode's code off, in German`() = codeSurvives("S8 F17")

    @Test
    @Config(qualifiers = "es-w960dp-h540dp-land-television-xhdpi")
    fun `TV 1_4_2 - a very long show name does not cut the episode's code off, in Spanish`() = codeSurvives("T8 E17")

    /**
     * The review of 1.4.2: the heading was "show · S8 E17" in two lines, so a name longer than two lines cut the code
     * off. With a 60-character name the code is drawn whole, inside the menu, under a name of two lines at most.
     */
    private fun codeSurvives(code: String) {
        assertEquals(60, LONG_SHOW.length)
        sheet(menu = true, hideable = true, of = episodeOf(LONG_SHOW))
        val menu = compose.onNodeWithTag(NIXIE_CARD_MENU_TAG).fetchSemanticsNode().boundsInRoot
        val name = compose.onNodeWithTag(NIXIE_CARD_MENU_TITLE_TAG).fetchSemanticsNode()
        val shown = compose.onNodeWithTag(NIXIE_CARD_MENU_EPISODE_TAG).assertTextEquals(code).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        shown.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val drawn = layouts.single()
        assertTrue("the code is cut: ${drawn.size} for '$code'", !drawn.hasVisualOverflow && drawn.lineCount == 1)
        val at = shown.boundsInRoot
        assertTrue("the code at $at is not inside the menu at $menu", at.width > 0f && menu.contains(at.center))
        assertTrue("the code at $at is not under the name at ${name.boundsInRoot}", at.top >= name.boundsInRoot.bottom)
        layouts.clear()
        name.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertTrue("the name takes ${layouts.single().lineCount} lines", layouts.single().lineCount <= 2)
        // The longer heading pushed no button off the screen: the focused one (Cancel) is whole on it.
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val focused = compose.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
        assertTrue("the focused button at $focused, the screen $screen", focused.bottom <= screen.bottom)
    }

    private companion object {
        /** 60 characters, an invented show. */
        const val LONG_SHOW = "The Remarkable Voyage of the Lighthouse Keepers of the North"
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }
}
