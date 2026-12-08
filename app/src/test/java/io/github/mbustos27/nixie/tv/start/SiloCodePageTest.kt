// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.start

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.setup.SiloSignInScreen
import io.github.glacier_jellyfin.androidtv.setup.SiloSignInViewModel
import io.github.glacier_jellyfin.androidtv.setup.SiloStage
import io.github.glacier_jellyfin.androidtv.setup.SiloUiState
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.1.1 (QOL pass 2): the device-approval page says plainly where to go, then what to enter there, then that the TV
 * signs in by itself; the page's address and the code are the two big lines, in that order. No "Jellyfin" on it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SiloCodePageTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the code page says where to go, what to enter there, and that the TV signs in by itself`() {
        val viewModel = mockk<SiloSignInViewModel>(relaxed = true) {
            every { state } returns MutableStateFlow(
                SiloUiState(
                    stage = SiloStage.Code,
                    userCode = "ABCD-1234",
                    verificationUri = "http://silo.invalid/activate",
                ),
            )
            every { events } returns emptyFlow()
        }
        compose.setContent { GlacierTheme { SiloSignInScreen(onNavigate = {}, viewModel = viewModel) } }
        compose.waitForIdle()
        val lines = listOf(
            "On a phone or computer, go to:",
            "http://silo.invalid/activate",
            "Sign in there and enter this code:",
            "ABCD-1234",
            "This TV signs in by itself once the code is entered.",
        )
        val tops = lines.map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertTrue("the lines in reading order: $tops", tops.zipWithNext().all { (a, b) -> a < b })
        assertTrue(
            "no Jellyfin on the Silo path",
            compose.onAllNodesWithTextContaining("Jellyfin").fetchSemanticsNodes().isEmpty(),
        )
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextContaining(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text, substring = true))
}
