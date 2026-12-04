// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTextInput
import io.github.glacier_jellyfin.androidtv.core.data.Profile
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.1 (F, found on the emulator against the QA Silo): OK on a Silo PIN profile's PIN field said "Typing …" but the
 * system keyboard never came up and nothing could be typed: the keyboard's own field was beside the sheet, which keeps
 * focus inside itself. It is inside the sheet now: it takes focus, and what is typed is the PIN.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SiloPinSheetTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `typing the PIN focuses the keyboard's field inside the sheet and fills the PIN`() {
        val profile = Profile("u", "locked", null, isSignedIn = false, pinLocked = true)
        var ask by mutableStateOf(SiloPinAsk(profile))
        compose.setContent {
            GlacierTheme {
                SiloPinSheet(
                    ask,
                    onType = { ask = ask.copy(typing = it) },
                    onText = { ask = ask.copy(pin = it) },
                    onContinue = {},
                    onDismiss = {},
                )
            }
        }
        compose.runOnIdle { ask = ask.copy(typing = true) } // OK on the PIN field
        compose.waitForIdle()
        val field = compose.onNode(hasSetTextAction())
        field.assertIsFocused()
        field.performTextInput("2468")
        compose.runOnIdle { assertEquals("2468", ask.pin) }
    }
}
