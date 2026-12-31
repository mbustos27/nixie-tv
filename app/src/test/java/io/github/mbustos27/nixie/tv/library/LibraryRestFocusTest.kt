// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import android.app.Application
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.library.LibraryScreen
import io.github.mbustos27.nixie.tv.silo.SiloError
import io.github.mbustos27.nixie.tv.silo.SiloFailure
import io.mockk.unmockkAll
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** TV 1.5.4: the real LibraryScreen when the rest of a list doesn't load: why, Load the rest, and the focus after it. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class LibraryRestFocusTest {

    @get:Rule
    val compose = createComposeRule()
    private val bed = LibraryPauseBed()

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `while an empty list waits out a pause the remote reaches the filters, and a new list can be asked for`() {
        bed.failures += SiloError(SiloFailure.Busy, 429, retryAfterMs = 90_000)
        val model = bed.model(Dispatchers.Unconfined)
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme { LibraryScreen(onNavigate = {}, viewModel = model) }
            }
        }
        // the spinner never comes to rest: the clock is moved by hand
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(FRAMES_MS)
        assertTrue(model.state.value.items.isEmpty() && model.state.value.nixieWaitUntil != null)
        repeat(MOST_KEYS) {
            if (compose.onAllNodes(isFocused() and hasText(UNWATCHED)).fetchSemanticsNodes().isEmpty()) {
                compose.onRoot().performKeyInput { pressKey(if (it == 0) Key.DirectionDown else Key.DirectionRight) }
                compose.mainClock.advanceTimeBy(FRAMES_MS)
            }
        }
        compose.onNode(isFocused() and hasText(UNWATCHED)).assertExists()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(FRAMES_MS)
        assertTrue(model.state.value.query.unwatchedOnly)
        assertEquals("the new list, without the old one's wait", 70, model.state.value.items.size)
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun `Load the rest leaves the focus on the last title, and Down goes on to the new ones`() {
        val model = bed.model(Dispatchers.Unconfined)
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme { LibraryScreen(onNavigate = {}, viewModel = model) }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(LibraryPauseBed.name(0)).assertIsFocused()
        bed.failures += SiloError(SiloFailure.Unreachable)
        repeat(ROWS - 1) { press(Key.DirectionDown) }
        compose.onNodeWithText(LibraryPauseBed.name(LAST_ROW)).assertIsFocused()
        compose.onNodeWithText("The rest didn't load.\nThe server couldn't be reached.").assertExists()
        press(Key.DirectionDown)
        compose.onNodeWithText("Load the rest").assertIsFocused()

        press(Key.DirectionCenter)
        compose.onNodeWithText("Load the rest").assertDoesNotExist()
        compose.onNodeWithText(LibraryPauseBed.name(LAST)).assertIsFocused()
        press(Key.DirectionDown)
        compose.onNodeWithText(LibraryPauseBed.name(LAST + COLUMNS)).assertIsFocused()
    }

    @Test
    fun `a jump among the titles takes the focus along, and a title that goes leaves it on the one in its place`() {
        val model = bed.model(Dispatchers.Unconfined)
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme { LibraryScreen(onNavigate = {}, viewModel = model) }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(LibraryPauseBed.name(0)).assertIsFocused()
        // by the index: its titles come first, then where it lands
        model.jumpToLetter('F', COLUMNS)
        compose.waitForIdle()
        compose.onNodeWithText(LibraryPauseBed.name(JUMPED)).assertIsFocused()

        // read again in place, without the focused title
        bed.gone += JUMPED
        bed.played.tryEmit(UUID.randomUUID())
        compose.waitForIdle()
        compose.onNodeWithText(LibraryPauseBed.name(JUMPED)).assertDoesNotExist()
        compose.onNodeWithText(LibraryPauseBed.name(JUMPED + 1)).assertIsFocused()
    }

    @Test
    fun `the next page keeps the focus while the library fades out`() {
        val model = bed.model(Dispatchers.Unconfined)
        val entry = Entry()
        val next = FocusRequester()
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode, LocalLifecycleOwner provides entry) {
                GlacierTheme {
                    LibraryScreen(onNavigate = {}, viewModel = model)
                    Box(Modifier.size(10.dp).testTag(NEXT_PAGE).focusRequester(next).focusable())
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(LibraryPauseBed.name(0)).assertIsFocused()
        // as the navigation does it: the page left is no longer resumed, and still on screen
        compose.runOnIdle {
            entry.lifecycle.currentState = Lifecycle.State.STARTED
            next.requestFocus()
        }
        compose.mainClock.advanceTimeBy(FRAMES_MS)
        compose.waitForIdle()
        compose.onNodeWithTag(NEXT_PAGE).assertIsFocused()
    }

    @Test
    fun `a title's focus is lost when nothing on the page took it, not on its way to the rail or the bar`() {
        val focus = NixieTitleFocus()
        focus.on(5)
        focus.left(gone = false)
        focus.page(has = false)
        assertEquals(5, focus.lost)
        focus.page(has = true)
        assertNull("the rail took it", focus.lost)

        // gone with its list: the bar taking it is Android's doing, not the person's
        focus.on(3)
        focus.left(gone = true)
        focus.page(has = false)
        focus.page(has = true)
        assertEquals(3, focus.lost)
        assertTrue(focus.wanted)

        focus.settled()
        assertNull(focus.lost)
        assertFalse(focus.wanted)
    }

    /** A page's place in the navigation. */
    private class Entry : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }

    private companion object {
        const val UNWATCHED = "Unwatched"
        const val NEXT_PAGE = "next page"

        /** Where the bed's jump lands. */
        const val JUMPED = 140
        const val FRAMES_MS = 500L
        const val MOST_KEYS = 6
        const val COLUMNS = 7
        const val ROWS = 10
        const val LAST = 69
        const val LAST_ROW = 63
    }
}
