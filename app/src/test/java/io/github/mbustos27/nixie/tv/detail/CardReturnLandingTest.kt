// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import java.time.Duration
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The episode trail's landing (rememberCardReturn's landOn): a show's page opened from an episode's season puts its
 * first focus on that episode's card, once. The card comes with the season's episodes, [loadMs] after the page is
 * drawn, under its Play and Trailer. What must not happen: a card that comes after the user moved takes the focus; a
 * card that never comes holds the wait open; Back to the page from the player lands a second time.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class CardReturnLandingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController

    /** How long the page's cards take to come, each time it is composed. */
    private var loadMs = LATE_MS

    @Test
    fun `the page lands on its card when the card comes, later than a return would wait`() {
        loadMs = RETURN_MS + LATE_MS
        show()
        compose.onNodeWithText(PLAY).assertIsFocused() // the page's own first focus, while the episodes load

        idle(RETURN_MS + 2 * LATE_MS)

        compose.onNodeWithText(CARD_B).assertIsFocused()
    }

    @Test
    fun `a key pressed while the landing waits drops it, and the card that comes later leaves the focus alone`() {
        show()
        compose.onNodeWithText(PLAY).assertIsFocused()
        press(Key.DirectionDown)
        compose.onNodeWithText(TRAILER).assertIsFocused()

        idle(2 * LATE_MS)

        compose.onNodeWithText(CARD_B).assertExists()
        compose.onNodeWithText(CARD_B).assertIsNotFocused()
        compose.onNodeWithText(TRAILER).assertIsFocused()
    }

    @Test
    fun `a card that has not come after six seconds is given up, and the focus stays on Play`() {
        loadMs = LAND_MS + LATE_MS
        show()

        idle(LAND_MS + 2 * LATE_MS)

        compose.onNodeWithText(CARD_B).assertExists()
        compose.onNodeWithText(CARD_B).assertIsNotFocused()
        compose.onNodeWithText(PLAY).assertIsFocused()
    }

    @Test
    fun `Back to the page from the player does not land a second time`() {
        show()
        idle(2 * LATE_MS)
        compose.onNodeWithText(CARD_B).assertIsFocused() // landed, once
        // Play, as the page's button starts it: the page is left with no card's OK, so Back has no card to return to.
        compose.runOnIdle { nav.navigate(NEXT) }
        idle(TRANSITION_MS)

        back()
        idle(2 * LATE_MS)

        compose.onNodeWithText(CARD_B).assertExists()
        compose.onNodeWithText(CARD_B).assertIsNotFocused()
        compose.onNodeWithText(PLAY).assertIsFocused()
    }

    @Test
    fun `Back to the page from a card opened after the landing returns to that card, not to the landing's`() {
        show()
        idle(2 * LATE_MS)
        compose.onNodeWithText(CARD_A).requestFocus()
        press(Key.DirectionCenter)
        assertEquals("OK on $CARD_A opened the next page", NEXT, nav.currentDestination?.route)
        idle(TRANSITION_MS)

        back()
        idle(2 * LATE_MS)

        compose.onNodeWithText(CARD_A).assertIsFocused()
    }

    @Composable
    private fun LandingPage() {
        val memory = rememberCardReturn(landOn = CARD_B)
        var ready by remember { mutableStateOf(false) }
        val play = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { play.requestFocus() } // the page's own first focus
            delay(loadMs)
            ready = true
        }
        Column(Modifier.cardReturnPage(memory)) {
            Text(PLAY, Modifier.focusRequester(play).focusable())
            Text(TRAILER, Modifier.focusable())
            if (ready) {
                Row {
                    for (card in listOf(CARD_A, CARD_B)) {
                        Text(card, Modifier.cardReturn(memory, card).clickable { nav.navigate(NEXT) })
                    }
                }
            }
        }
    }

    private fun show() {
        // The clock goes only as the test says: the page's late cards and the return's wait are timed against it.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            nav = rememberNavController()
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    NavHost(nav, startDestination = PAGE) {
                        composable(PAGE) { LandingPage() }
                        composable(NEXT) { Text("Next page", Modifier.focusable()) }
                    }
                }
            }
        }
        settle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    /** The remote's Back, through the activity as the system sends it. */
    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun settle() = idle(SETTLE_MS)

    /** [ms] go by: the composition's clock (its effects' delays) and the main looper's. */
    private fun idle(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        compose.waitForIdle()
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }

    private companion object {
        const val PAGE = "page"
        const val NEXT = "next"
        const val PLAY = "Play"
        const val TRAILER = "Trailer"
        const val CARD_A = "Card A"
        const val CARD_B = "Card B"
        const val SETTLE_MS = 200L

        /** How long the season's episodes take to come: within the time a landing waits. */
        const val LATE_MS = 1_500L

        /** Longer than the pages' cross-fade. */
        const val TRANSITION_MS = 1_000L
    }
}
