// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.settings

import android.app.Application
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.ProfileLock
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.settings.PreferencesFailure
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsSync
import io.github.glacier_jellyfin.androidtv.core.updater.UpdateChannel
import io.github.glacier_jellyfin.androidtv.core.updater.UpdateManager
import io.github.glacier_jellyfin.androidtv.core.updater.UpdateState
import io.github.glacier_jellyfin.androidtv.core.updater.WhatsNew
import io.github.glacier_jellyfin.androidtv.settings.SettingsViewModel
import io.github.mbustos27.nixie.tv.endsWithTest
import io.github.mbustos27.nixie.tv.resetMainAfterWork
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.1.1 (the review's B7): Settings' audio and subtitle language rows said "the server cannot be reached" when the
 * server answered with a refusal (the fake Silo's 404 for its settings). A refusal is told as one; only a server that
 * wasn't reached is called unreachable.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PreferencesRefusedTest {

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        resetMainAfterWork()
        unmockkAll()
    }

    private fun model(failure: PreferencesFailure): SettingsViewModel {
        val settings = mockk<SettingsRepository>(relaxed = true) {
            every { settings } returns MutableStateFlow(ProfileSettings())
        }
        return SettingsViewModel(
            mockk<SessionManager>(relaxed = true) { every { session } returns MutableStateFlow(null) },
            mockk<AccountRepository>(relaxed = true) { every { state } returns emptyFlow() },
            settings,
            mockk<ServerPreferencesRepository>(relaxed = true) {
                every { preferences } returns MutableStateFlow(null)
                coEvery { refresh() } returns null
                every { lastFailure } returns failure
            },
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk<ParentalControl>(relaxed = true) {
                every { lock } returns MutableStateFlow(ProfileLock())
                every { settingsUnlocked } returns MutableStateFlow(false)
            },
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk<SettingsSync>(relaxed = true) { every { copies } returns MutableStateFlow(emptyList()) },
            mockk<UpdateManager>(relaxed = true) {
                every { state } returns MutableStateFlow(UpdateState.Unchecked)
                every { channel } returns MutableStateFlow(UpdateChannel.Stable)
                every { autoCheck } returns MutableStateFlow(true)
                every { showPrompt } returns MutableStateFlow(true)
            },
            mockk<WhatsNew>(relaxed = true) { every { enabled } returns MutableStateFlow(true) },
            mockk(relaxed = true),
        ).endsWithTest()
    }

    @Test
    fun `a refusal is no unreachable server`() {
        val state = model(PreferencesFailure.Refused).state.value
        assertTrue(state.serverFailed)
        assertTrue("told as a refusal", state.serverRefused)
    }

    @Test
    fun `a server that wasn't reached is still called unreachable`() {
        val state = model(PreferencesFailure.Unreachable).state.value
        assertTrue(state.serverFailed)
        assertFalse(state.serverRefused)
    }
}
