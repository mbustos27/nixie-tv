// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import android.app.Application
import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_DPAD_LEFT
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.player.InfoPanelFrame
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.1.1 (QOL pass 2): the player's info panel opens on the tab last looked at, kept on this device. Its frame (also
 * music's and Live TV's) opens on [initialTab] and tells each tab switched to.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class InfoTabTest {

    @get:Rule
    val compose = createComposeRule()

    private val tabs = listOf("Episode", "Technical", "Server")
    private val switched = mutableListOf<Int>()

    private fun frame(initialTab: Int) {
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    InfoPanelFrame(tabs, onDismiss = {}, initialTab = initialTab, onTab = { switched += it }) { tab ->
                        Text("Tab body ${tabs[tab]}")
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun key(code: Int) {
        listOf(ACTION_DOWN, ACTION_UP).forEach { action ->
            compose.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(0, 0, action, code, 0)))
        }
        compose.waitForIdle()
    }

    @Test
    fun `the frame opens on the tab asked for, and tells each switch`() {
        frame(initialTab = 2)
        compose.onNodeWithText("Tab body Server").assertExists()
        key(KEYCODE_DPAD_LEFT)
        compose.onNodeWithText("Tab body Technical").assertExists()
        key(KEYCODE_DPAD_RIGHT)
        assertEquals(listOf(1, 2), switched)
    }

    @Test
    fun `a kept tab past the panel's last opens on its last`() {
        frame(initialTab = 7)
        compose.onNodeWithText("Tab body Server").assertExists()
    }

    @Test
    fun `the last tab is kept on this device`() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals("the first tab until one was switched to", 0, NixieInfoTab.read(app))
        NixieInfoTab.write(app, 2)
        assertEquals(2, NixieInfoTab.read(app))
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }
}
