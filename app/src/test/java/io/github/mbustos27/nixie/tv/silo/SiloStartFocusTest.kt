// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import android.app.Application
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.glacier_jellyfin.androidtv.core.data.Profile
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.profiles.ProfileCard
import io.github.glacier_jellyfin.androidtv.profiles.ProfilesScreen
import io.github.glacier_jellyfin.androidtv.profiles.ProfilesState
import io.github.glacier_jellyfin.androidtv.profiles.ProfilesViewModel
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.1 (F, the owner's "TV only": a PIN profile asks its PIN after every restart). The start stops at "Who's
 * watching" with the last-used PIN profile focused, so OK asks its PIN. On Silo the start focuses it among the profiles
 * kept on this TV, then Silo's list arrives and the tiles move: the focus stays with the profile, not the place.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SiloStartFocusTest {
    @get:Rule
    val compose = createComposeRule()

    private val silo =
        StoredServer("s", "Home Silo", "http://silo.invalid", "0a631fb9", 1, siloUrl = "http://silo.invalid")

    private fun card(
        id: String,
        name: String,
        pin: Boolean = false,
    ) = ProfileCard(Profile(id, name, null, isSignedIn = true, pinLocked = pin, nixieSiloPin = pin), null)

    @Test
    fun `the last-used PIN profile keeps the focus when Silo's list moves the tiles`() {
        val locked = card("u-locked", "locked", pin = true)
        val state = MutableStateFlow(
            ProfilesState(server = silo, profiles = listOf(locked), loading = false, focusUserId = "u-locked"),
        )
        val vm = mockk<ProfilesViewModel>(relaxed = true) {
            every { this@mockk.state } returns state
            every { events } returns emptyFlow()
        }
        compose.setContent { GlacierTheme { ProfilesScreen(onNavigate = {}, viewModel = vm) } }
        compose.waitForIdle()
        // the focus target is the avatar, which shows the profile's initial ("L" for locked)
        compose.onNodeWithText("L").assertIsFocused()

        // Silo's list: the account's profiles in Silo's order, the PIN profile last
        compose.runOnIdle {
            val listed = listOf(card("u-second", "second"), card("u-main", "qa-admin"), locked)
            state.value = state.value.copy(profiles = listed)
        }
        compose.waitForIdle()
        compose.onNodeWithText("L").assertIsFocused()
        compose.onNodeWithText("S").assertIsNotFocused()
    }
}
