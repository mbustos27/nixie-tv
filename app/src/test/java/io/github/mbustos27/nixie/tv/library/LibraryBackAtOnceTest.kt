// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import android.app.Application
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryPage
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.library.BrowseMemory
import io.github.glacier_jellyfin.androidtv.library.LibraryScreen
import io.github.glacier_jellyfin.androidtv.library.LibraryViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.5.1: Back right after a library opens, on the real LibraryScreen, frame by frame. The focus is on the page as a
 * whole while the titles load, then for a frame or two on the bar, before the first title takes it; Back in that time
 * went to Home (the basics gate, about one run in three from a new sign-in).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class LibraryBackAtOnceTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val titles = CompletableDeferred<Unit>()

    /** How often the library was left: Back past it, or a page asked for (the bar's Home). */
    private var left = 0

    @After
    fun tearDown() = unmockkAll()

    private fun title(n: Int) = MediaItem(
        id = UUID.nameUUIDFromBytes("film-$n".toByteArray()),
        kind = ItemKind.Movie,
        title = "Film %05d".format(n),
        sortName = null,
        year = 2000,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = null,
        genres = emptyList(),
        overview = null,
        parentTitle = null,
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

    private fun model(route: Map<String, Any?>): LibraryViewModel {
        val repository = mockk<LibraryRepository>(relaxed = true) {
            coEvery { firstPage(any(), any()) } coAnswers {
                titles.await()
                LibraryPage((0 until TOTAL).map(::title), TOTAL, serverOrder = true)
            }
            coEvery { availableLetters(any(), any()) } returns setOf('F')
            coEvery { knownLetters(any()) } returns setOf('F')
            every { progress } returns MutableStateFlow(null)
        }
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.settings } returns MutableStateFlow(ProfileSettings())
        coEvery { settings.current() } returns ProfileSettings()
        val sessions = mockk<SessionManager>(relaxed = true)
        every { sessions.session } returns MutableStateFlow(null)
        val details = mockk<DetailRepository>(relaxed = true)
        every { details.playedChanged } returns MutableSharedFlow()
        val playback = mockk<PlaybackRepository>(relaxed = true)
        every { playback.stopped } returns MutableSharedFlow()
        val home = mockk<HomeRepository>(relaxed = true)
        every { home.kinds } returns MutableStateFlow(listOf(LibraryKind.Movies))
        return LibraryViewModel(
            SavedStateHandle(route),
            repository,
            sessions,
            settings,
            mockk(relaxed = true),
            mockk(relaxed = true),
            details,
            playback,
            home,
            mockk(relaxed = true),
            BrowseMemory(flowOf(null), Dispatchers.Unconfined),
        )
    }

    private fun open(route: Map<String, Any?> = mapOf("kind" to LibraryKind.Movies.name)) {
        val model = model(route)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            // Home, under the library on the back stack
            BackHandler { left++ }
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme { LibraryScreen(onNavigate = { left++ }, viewModel = model) }
            }
        }
        frames(OPEN_FRAMES)
    }

    private fun frames(n: Int) = repeat(n) { compose.mainClock.advanceTimeByFrame() }

    private fun press(code: Int, times: Int = 1) {
        compose.runOnUiThread {
            repeat(times) {
                compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            }
        }
        frames(OPEN_FRAMES)
    }

    /** The focused element's words and place, "nothing" with no focus; the page as a whole has no words of its own. */
    private fun focus(): String {
        val nodes = compose.onAllNodes(isFocused(), useUnmergedTree = false).fetchSemanticsNodes()
        return nodes.joinToString("+") { n ->
            val b = n.boundsInRoot
            "[" + n.config.getOrNull(SemanticsProperties.Text)?.joinToString("|").orEmpty() + " " +
                n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("|").orEmpty() +
                " ${b.top.toInt()}..${b.bottom.toInt()}]"
        }.ifEmpty { "nothing" }
    }

    /** Back [after] so many frames of the titles (null: while they load) goes to the bar, and Back again goes home. */
    private fun backGoesToTheBar(after: Int?) {
        open()
        if (after != null) {
            titles.complete(Unit)
            frames(after)
        }
        val before = focus()
        press(KeyEvent.KEYCODE_BACK)
        assertEquals("Back with the focus on $before left the library", 0, left)
        assertTrue("Back with the focus on $before put it on ${focus()}", focus().startsWith("[Movie"))
        // the titles that come now leave the focus on the bar
        titles.complete(Unit)
        frames(OPEN_FRAMES)
        assertTrue("the titles took the focus from the bar: ${focus()}", focus().startsWith("[Movie"))
        press(KeyEvent.KEYCODE_BACK)
        assertEquals("Back on the bar did not go home", 1, left)
    }

    @Test
    fun `Back while the titles load goes to the bar, then home`() = backGoesToTheBar(null)

    @Test
    fun `Back as the titles come in goes to the bar, then home`() = backGoesToTheBar(0)

    @Test
    fun `Back a frame after the titles goes to the bar, then home`() = backGoesToTheBar(1)

    @Test
    fun `Back two frames after the titles goes to the bar, then home`() = backGoesToTheBar(2)

    @Test
    fun `Back once a title has the focus goes to the bar, then home`() = backGoesToTheBar(20)

    @Test
    fun `Back twice before the page is drawn again, the focus on the bar already, goes home`() {
        open()
        titles.complete(Unit)
        frames(1)
        assertTrue("the bar has the focus for a frame: ${focus()}", focus().startsWith("[Movie"))
        press(KeyEvent.KEYCODE_BACK, times = 2)
        assertEquals(1, left)
    }

    @Test
    fun `along the bar while the titles load, its entries take the focus, and Down waits`() {
        open()
        press(KeyEvent.KEYCODE_BACK)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue("Down reached ${focus()} behind the loader", focus().startsWith("[Movie"))
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        val next = focus()
        assertTrue("Right on the bar left the focus on $next", !next.startsWith("[Movie") && next != "nothing")
    }

    @Test
    fun `a genre opened from a page goes straight back to it while its titles load`() {
        open(mapOf("kind" to LibraryKind.Movies.name, "genreId" to UUID(0, 1).toString(), "title" to "Drama"))
        press(KeyEvent.KEYCODE_BACK)
        assertEquals(1, left)
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }

    private companion object {
        const val TOTAL = 60
        const val OPEN_FRAMES = 10
    }
}
