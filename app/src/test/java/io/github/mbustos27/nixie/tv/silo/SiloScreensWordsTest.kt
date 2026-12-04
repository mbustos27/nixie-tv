// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.parental.PinGate
import io.github.glacier_jellyfin.androidtv.profiles.ProfilesScreen
import io.github.glacier_jellyfin.androidtv.profiles.ProfilesState
import io.github.glacier_jellyfin.androidtv.profiles.ProfilesViewModel
import io.github.glacier_jellyfin.androidtv.settings.RemoveProfileDialog
import io.github.glacier_jellyfin.androidtv.settings.ServerSummary
import io.github.glacier_jellyfin.androidtv.settings.SettingsCategory
import io.github.glacier_jellyfin.androidtv.settings.SettingsScreen
import io.github.glacier_jellyfin.androidtv.settings.SettingsUiState
import io.github.glacier_jellyfin.androidtv.settings.SettingsViewModel
import io.github.mbustos27.nixie.tv.diagnostics.NixieReportProblem
import io.github.mbustos27.nixie.tv.diagnostics.NixieReportScreen
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.1 (F, the review's Minor 6): the screens that show the server's kind say Silo on a Silo profile and Jellyfin
 * on a Jellyfin one: "Who's watching"'s server line, Settings › System's server and About, Settings › Account's remove line
 * and its confirm sheet. The real screens, on stubbed view models: a hook taken out fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SiloScreensWordsTest {
    @get:Rule
    val compose = createComposeRule()

    private val silo =
        StoredServer("s", "Home Silo", "http://silo.invalid", "0a631fb9", 1, siloUrl = "http://silo.invalid")
    private val jellyfin = StoredServer("j", "Home", "http://jf.invalid", "12.4.0", 1)

    private fun profiles(server: StoredServer) {
        val vm = mockk<ProfilesViewModel>(relaxed = true) {
            every { state } returns MutableStateFlow(ProfilesState(server = server, loading = false))
            every { events } returns emptyFlow()
        }
        compose.setContent { GlacierTheme { ProfilesScreen(onNavigate = {}, viewModel = vm) } }
    }

    private fun settings(
        category: SettingsCategory,
        onSilo: Boolean,
        server: String,
    ) {
        val gate = mockk<PinGate>(relaxed = true) { every { prompt } returns MutableStateFlow(null) }
        val vm = mockk<SettingsViewModel>(relaxed = true) {
            every { state } returns MutableStateFlow(
                SettingsUiState(
                    category = category,
                    userName = "Anna",
                    serverSummary = ServerSummary("Home", "http://server.invalid", server),
                ),
            )
            every { events } returns emptyFlow()
            every { pin } returns gate
            every { libraries } returns MutableStateFlow(emptyList())
            every { latestLibraries } returns MutableStateFlow(emptyList())
            every { nixieOnSilo } returns onSilo
            every { nixieNoLogUpload } returns onSilo
        }
        compose.setContent { GlacierTheme { SettingsScreen(onNavigate = {}, viewModel = vm) } }
    }

    private fun shown(text: String, substring: Boolean = true) {
        // a row further down a lazy list is composed once the list scrolls to it
        val lists = compose.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().size
        for (i in 0 until lists) {
            runCatching { compose.onAllNodes(hasScrollToNodeAction())[i].performScrollToNode(hasText(text, substring)) }
        }
        compose.onNodeWithText(text, substring = substring, useUnmergedTree = true).assertExists()
    }

    private fun nowhere(text: String) =
        compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).assertCountEquals(0)

    @Test
    fun `Who's watching names a Silo server's build and a Jellyfin server's version`() {
        profiles(silo)
        shown("http://silo.invalid · Silo 0a631fb9 · Nixie")
        nowhere("Jellyfin")
    }

    @Test
    fun `Who's watching on a Jellyfin server is as it was`() {
        profiles(jellyfin)
        shown("http://jf.invalid · Jellyfin 12.4.0 · Nixie")
    }

    @Test
    fun `Settings System and About name no Jellyfin on a Silo profile but the Glacier credit's link`() {
        settings(SettingsCategory.System, onSilo = true, server = "0a631fb9")
        shown("A media server client for Android TV")
        shown("github.com/Glacier-Jellyfin/glacier-androidtv")
        shown("Silo", substring = false) // the server's kind
        nowhere("Jellyfin client")
        nowhere("Jellyfin server")
    }

    @Test
    fun `Settings System and About on a Jellyfin profile keep Jellyfin's words`() {
        settings(SettingsCategory.System, onSilo = false, server = "12.4.0")
        shown("Jellyfin client for Android TV")
        shown("Jellyfin", substring = false) // the server's kind
    }

    @Test
    fun `Settings Account's remove line and its confirm sheet name the Silo account on a Silo profile`() {
        settings(SettingsCategory.Account, onSilo = true, server = "0a631fb9")
        shown("The Silo account stays")
        nowhere("The Jellyfin account stays")
    }

    @Test
    fun `Report a problem says Silo server and Silo's build on a Silo profile, and the form gets no build`() {
        val report = NixieReportProblem.report("1.1.0", "0a631fb9", onSilo = true)
        compose.setContent { GlacierTheme { NixieReportScreen(report, onClose = {}) } }
        shown("Silo server")
        shown("0a631fb9")
        nowhere("Jellyfin")
        assertFalse("only version numbers go into the public form", report.url.contains("0a631fb9"))
        assertTrue(NixieReportProblem.report("1.1.0", "12.4.0").url.contains("jellyfin=12.4.0"))
    }

    @Test
    fun `the remove confirm sheet names the account of the profile's kind`() {
        var onSilo by mutableStateOf(true)
        compose.setContent {
            GlacierTheme {
                RemoveProfileDialog("Anna", hasCopy = false, onRemove = {}, onDismiss = {}, nixieOnSilo = onSilo)
            }
        }
        shown("of Anna are deleted on this device. The Silo account stays.")
        nowhere("Jellyfin")
        compose.runOnIdle { onSilo = false }
        shown("The Jellyfin account stays.")
    }
}
