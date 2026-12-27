// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import android.app.Application
import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import io.github.glacier_jellyfin.androidtv.core.data.media.FolderContent
import io.github.glacier_jellyfin.androidtv.core.data.media.FolderMedia
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaFolder
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaPhoto
import io.github.glacier_jellyfin.androidtv.core.data.settings.FolderSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.FolderView
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.library.FolderScreen
import io.github.glacier_jellyfin.androidtv.library.FolderState
import io.github.glacier_jellyfin.androidtv.library.FolderViewModel
import io.github.glacier_jellyfin.androidtv.library.InlineVideoState
import io.github.glacier_jellyfin.androidtv.navigation.LocalLibraryKinds
import io.github.glacier_jellyfin.androidtv.navigation.NavTarget
import io.mockk.every
import io.mockk.mockk
import java.time.LocalDateTime
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.1.1, the review (Major): Back did nothing in the folder gallery. Home videos › Gallery › the top folder › Down
 * to the row of pictures: the bar slides away (not composed), and Back's request for it answered false where the code
 * waited for a throw, so the fallback to the toolbar never ran. The real FolderScreen, its view model faked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class FolderGalleryBackTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun photo(name: String, day: Int) = FolderMedia.Photo(
        MediaPhoto(UUID.nameUUIDFromBytes(name.toByteArray()), name, thumbUrl = "", fullUrl = ""),
        LocalDateTime.of(2026, 7, day, 12, 0),
    )

    private val state = MutableStateFlow(
        FolderState(
            loading = false,
            content = FolderContent(
                id = null,
                folders = listOf(MediaFolder(UUID.nameUUIDFromBytes("summer".toByteArray()), "Summer")),
                media = listOf(photo("Beach", 1), photo("Pier", 2), photo("Dunes", 3)),
            ),
            userName = "Ana",
        ),
    )

    private val viewModel = mockk<FolderViewModel>(relaxed = true) {
        every { state } returns this@FolderGalleryBackTest.state
        every { folderSettings } returns MutableStateFlow(FolderSettings(view = FolderView.Gallery))
        every { events } returns emptyFlow()
        every { previewVideo } returns MutableStateFlow(InlineVideoState())
        every { inNavBar } returns true
        every { restoredFocus } returns null
        every { title } returns "Home videos"
    }

    private fun settle(ms: Long = 1_000) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun down() {
        listOf(ACTION_DOWN, ACTION_UP).forEach { action ->
            compose.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(0, 0, action, KEYCODE_DPAD_DOWN, 0)))
            settle(200)
        }
        settle()
    }

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    /** The gallery, over a page whose Back is [under]. */
    private fun gallery(under: () -> Unit = {}) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            BackHandler { under() }
            CompositionLocalProvider(
                LocalInputModeManager provides DpadMode,
                LocalLibraryKinds provides listOf(LibraryKind.HomeVideos),
            ) {
                GlacierTheme { FolderScreen(onNavigate = {}, viewModel = viewModel) }
            }
        }
        settle()
    }

    /** The bar's entries are shown only while it is composed: hidden by the gallery's stage, they are gone. */
    private fun barShown() = compose.onAllNodes(hasText("Home")).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `Back from the gallery's row, with the bar hidden, goes up to the toolbar and brings the bar back`() {
        gallery()
        compose.onNodeWithText("Summer").requestFocus()
        settle()
        assertTrue("the bar shows over the folders", barShown())
        down()
        assertFalse("Down into the row brings the picture to the front, the bar away", barShown())
        assertTrue(
            "a picture of the row has the focus",
            compose.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty(),
        )
        back()
        // The bar was not there to take the focus: the toolbar's active control (the view's button) did.
        compose.onNodeWithText("Gallery").assertIsFocused()
        assertTrue("the bar comes back with the folders", barShown())
        // And Back from the toolbar goes up to the bar (backHome off), as from the grid.
        back()
        assertEquals(1, compose.onAllNodes(isFocused()).fetchSemanticsNodes().size)
        assertFalse(
            "the focus left the toolbar",
            runCatching { compose.onNodeWithText("Gallery").assertIsFocused() }.isSuccess,
        )
    }

    @Test
    fun `TV 1_5_0 - Back while the folder loads goes to the bar and stays there, and Back again goes home`() {
        var left = 0
        every { viewModel.onNav(NavTarget.Home) } answers { left++ }
        val loaded = state.value
        state.value = loaded.copy(loading = true, content = null)
        gallery(under = { left++ })
        back()
        assertEquals("Back while it loads left the page", 0, left)
        val entry = focusedWords()
        assertTrue("the focus is on '$entry', not the page's entry", entry.contains("Photos & videos", true))
        state.value = loaded
        settle()
        assertEquals("the folder took the focus from the bar", entry, focusedWords())
        back()
        assertEquals(1, left)
    }

    private fun focusedWords() = compose.onAllNodes(isFocused()).fetchSemanticsNodes().joinToString {
        it.config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty()
    }

    @Test
    fun `the first of the requesters that takes the focus gets it, an absent one answers no`() {
        var barComposed by mutableStateOf(false)
        lateinit var bar: FocusRequester
        lateinit var toolbar: FocusRequester
        compose.setContent {
            bar = remember { FocusRequester() }
            toolbar = remember { FocusRequester() }
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                Column {
                    if (barComposed) Box(Modifier.size(24.dp).testTag("bar").focusRequester(bar).focusable())
                    Box(Modifier.size(24.dp).testTag("toolbar").focusRequester(toolbar).focusable())
                    Box(Modifier.size(24.dp).testTag("row").focusable())
                }
            }
        }
        compose.onNodeWithTag("row").requestFocus()
        var took = false
        compose.runOnIdle { took = nixieFocusFirst(bar, toolbar) }
        assertTrue("the bar is not there, the toolbar takes the focus", took)
        compose.onNodeWithTag("toolbar").assertIsFocused()
        barComposed = true
        compose.runOnIdle { took = nixieFocusFirst(bar, toolbar) }
        assertTrue(took)
        compose.onNodeWithTag("bar").assertIsFocused()
        compose.runOnIdle { took = nixieFocusFirst(FocusRequester()) }
        assertFalse("a requester on nothing answers no", took)
        compose.onNodeWithTag("bar").assertIsFocused()
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }
}
