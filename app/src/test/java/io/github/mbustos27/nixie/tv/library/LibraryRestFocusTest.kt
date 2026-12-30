// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.library.LibraryScreen
import io.github.mbustos27.nixie.tv.silo.SiloError
import io.github.mbustos27.nixie.tv.silo.SiloFailure
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import org.junit.After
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

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }

    private companion object {
        const val COLUMNS = 7
        const val ROWS = 10
        const val LAST = 69
        const val LAST_ROW = 63
    }
}
