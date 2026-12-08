// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.search

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.requestFocus
import androidx.lifecycle.SavedStateHandle
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.ProfileLock
import io.github.glacier_jellyfin.androidtv.core.data.Session
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.SearchRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.SeerrRepository
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.search.SearchScreen
import io.github.glacier_jellyfin.androidtv.search.SearchViewModel
import io.github.mbustos27.nixie.tv.data.search.NixieSearch
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.2 (F6, "Nixie browsing with fewer clicks": a title cost 15 to 35 presses on the keypad): the search page opens
 * with the focus on the system keyboard's key, so OK brings up the TV's own keyboard (with its voice key, where it has
 * one), and Back from the results comes back to that key. Glacier opened on the keypad's A.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SearchKeyboardKeyTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `the search page opens with the focus on the system keyboard's key`() {
        show()

        compose.onNodeWithContentDescription(KEYBOARD).assertIsFocused()
        compose.onNodeWithText("A").assertIsNotFocused()
    }

    @Test
    fun `Back from the results goes to the system keyboard's key`() {
        show()
        compose.onNodeWithText(TITLES.first()).requestFocus()
        compose.waitForIdle()
        compose.onNodeWithText(TITLES.first()).assertIsFocused()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        compose.onNodeWithContentDescription(KEYBOARD).assertIsFocused()
    }

    private fun show() {
        val viewModel = search()
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme { SearchScreen(onNavigate = {}, viewModel = viewModel) }
            }
        }
        compose.waitForIdle()
    }

    /** The search page showing [TITLES] as its suggestions (nothing typed yet), from faked repositories. */
    private fun search(): SearchViewModel {
        val repository = mockk<SearchRepository>()
        coEvery { repository.suggestions() } returns TITLES.map(::item)
        coEvery { repository.byIds(any()) } returns emptyList()
        val seerr = mockk<SeerrRepository>()
        coEvery { seerr.search(any()) } returns emptyList()
        val parental = mockk<ParentalControl>()
        every { parental.lock } returns MutableStateFlow(ProfileLock())
        val sessions = mockk<SessionManager>()
        every { sessions.session } returns MutableStateFlow<Session?>(null)
        val nixieSearch = mockk<NixieSearch>(relaxed = true)
        return SearchViewModel(SavedStateHandle(), repository, seerr, parental, sessions, nixieSearch)
    }

    private fun item(title: String) = MediaItem(
        id = UUID.nameUUIDFromBytes(title.toByteArray()),
        kind = ItemKind.Movie,
        title = title,
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = null,
        runtimeMs = null,
        genres = emptyList(),
        overview = null,
        parentTitle = null,
        seriesId = null,
        seasonNumber = null,
        episodeNumber = null,
        progress = null,
        remainingMinutes = null,
        unwatchedCount = null,
        isFavorite = false,
        played = false,
        childCount = null,
        quality = null,
        posterUrl = null,
        thumbUrl = null,
        backdropUrl = null,
    )

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }

    private companion object {
        const val KEYBOARD = "System keyboard"
        val TITLES = listOf("Suggested film", "Another film")
    }
}
