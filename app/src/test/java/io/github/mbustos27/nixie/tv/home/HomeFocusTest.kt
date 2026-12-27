// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import android.app.Application
import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.requestFocus
import androidx.lifecycle.Lifecycle
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeContent
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsSync
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.core.updater.UpdateManager
import io.github.glacier_jellyfin.androidtv.core.updater.UpdaterConfig
import io.github.glacier_jellyfin.androidtv.core.updater.WhatsNew
import io.github.glacier_jellyfin.androidtv.home.HomeScreen
import io.github.glacier_jellyfin.androidtv.home.HomeState
import io.github.glacier_jellyfin.androidtv.home.HomeViewModel
import io.github.glacier_jellyfin.androidtv.parental.PinGate
import io.github.glacier_jellyfin.androidtv.settings.RestoreViewModel
import io.github.glacier_jellyfin.androidtv.update.UpdateViewModel
import io.github.mbustos27.nixie.tv.data.ContinueWatchingRemovals
import io.github.mbustos27.nixie.tv.data.PendingRemoval
import io.github.mbustos27.nixie.tv.data.RemovalServer
import io.github.mbustos27.nixie.tv.data.ResumeSnapshot
import io.github.mbustos27.nixie.tv.data.ShowHides
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Nixie: the focus on Home's own rows, on the real HomeScreen with its view models faked: Undo, Back to Home and
 * live updates leave the focus on the card, or its neighbour, never on the top bar or nowhere.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class HomeFocusTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun item(
        title: String,
        kind: ItemKind = ItemKind.Movie,
        show: String? = null,
        episode: Int? = null,
    ) = MediaItem(
        id = UUID.nameUUIDFromBytes("$show/$title".toByteArray()),
        kind = kind,
        title = title,
        sortName = null,
        year = 2026,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = 90,
        runtimeMs = 5_400_000,
        genres = emptyList(),
        overview = null,
        parentTitle = show,
        seriesId = show?.let { UUID.nameUUIDFromBytes(it.toByteArray()) },
        seasonNumber = episode?.let { 1 },
        episodeNumber = episode,
        progress = 0.4f.takeIf { episode == null },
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

    private val harbour = item("A Quiet Harbor")
    private val circus = item("The Lantern", ItemKind.Episode, show = "The Iron Circus", episode = 2)
    private val salt = item("Salt Flats")
    private val signal = item("Arrival", ItemKind.Episode, show = "A Signal in Winter", episode = 3)
    private val forest = item("Roots", ItemKind.Episode, show = "Forest of Port Ellery", episode = 5)
    private val paper = item("Tide", ItemKind.Episode, show = "Paper Moons", episode = 2)

    private val state = MutableStateFlow(
        HomeState(
            loading = false,
            content = HomeContent(
                libraries = emptyList(),
                continueWatching = listOf(harbour, circus, salt),
                upNext = listOf(signal, forest, paper),
                latest = emptyList(),
            ),
            userName = "Ana",
            nixieContinueWatchingIn = true,
            nixieUpNextIn = true,
        ),
    )

    private val removalServer = object : RemovalServer {
        override suspend fun snapshot(itemId: UUID) = ResumeSnapshot(1_000, false, 1, null)

        override suspend fun setPosition(itemId: UUID, positionTicks: Long) = Unit
    }
    private val removals = ContinueWatchingRemovals(scope, removalServer, { "s1/ana" })

    private val viewModel = mockk<HomeViewModel>(relaxed = true) {
        every { state } returns this@HomeFocusTest.state
        every { events } returns emptyFlow()
        every { pin } returns PinGate(scope, mockk<ParentalControl>(relaxed = true)) { }
        every { nixieRemovals } returns removals
        // TV 1.2 (B8): Home follows its hides too (nothing hidden here)
        every { nixieHides } returns ShowHides(scope, mockk(relaxed = true), { "s1/ana" })
        every { nixieRemoveAsk } returns MutableStateFlow(null)
    }

    private val updaterConfig = UpdaterConfig(versionName = "0.1.0", feedUrl = "", autoCheckDefault = false)
    private val updates = UpdateViewModel(
        UpdateManager(RuntimeEnvironment.getApplication(), updaterConfig),
        WhatsNew(RuntimeEnvironment.getApplication(), updaterConfig),
    )
    private val restore = RestoreViewModel(mockk<SettingsSync> { every { offer } returns MutableStateFlow(null) })

    /** The hero's slow zoom never stops: the clock moves only when the test says so. */
    private fun settle(ms: Long = 500) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private var onPage by mutableStateOf(false)

    /** Home as a page of the app: Back from another page composes it anew from its saved state. */
    private val pages = StateRestorationTester(compose)

    private fun home() {
        compose.mainClock.autoAdvance = false
        pages.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    Box {
                        HomeScreen(onNavigate = {}, viewModel = viewModel, updates = updates, restore = restore)
                        // Another page over Home, as the app's navigation shows one while Home stays composed.
                        if (onPage) Box(Modifier.fillMaxSize().testTag("page").focusable())
                    }
                }
            }
        }
        settle()
    }

    /** TV 1.1.1: off to the player (Home not composed, its saved state kept as the navigation keeps it), then Back. */
    private var inPlayer by mutableStateOf(false)

    private fun playerHome() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val pages = rememberSaveableStateHolder()
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    if (!inPlayer) {
                        pages.SaveableStateProvider("home") {
                            HomeScreen(onNavigate = {}, viewModel = viewModel, updates = updates, restore = restore)
                        }
                    } else {
                        Box(Modifier.fillMaxSize().testTag("player").focusable())
                    }
                }
            }
        }
        settle()
    }

    /** Off to a title's page and Back: Home is composed anew from its saved state. */
    private fun pageAndBack() {
        pages.emulateSavedInstanceStateRestore()
        settle()
    }

    private fun focus(text: String) {
        compose.onNodeWithText(text).requestFocus()
        settle()
    }

    private fun ok() {
        listOf(ACTION_DOWN, ACTION_UP).forEach { action ->
            compose.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(0, 0, action, KEYCODE_DPAD_CENTER, 0)))
            settle()
        }
    }

    private fun bounds(text: String): Rect = compose.onNodeWithText(text).getBoundsInRoot().let {
        Rect(it.left.value, it.top.value, it.right.value, it.bottom.value)
    }

    private fun focusedCount() = compose.onAllNodes(isFocused()).fetchSemanticsNodes().size

    @Test
    fun `Undo on a removed card puts the focus back on the card, with no scroll`() {
        home()
        focus("The Iron Circus")
        removals.remove(circus, index = 1)
        settle()
        focus("Select to undo")
        val before = bounds("Select to undo")
        ok()
        settle(2_000)
        compose.onNodeWithText("The Iron Circus").assertIsFocused()
        assertEquals(1, focusedCount())
        // The page did not scroll: the card is where its Undo card was (to the top, it would be ~370 px lower).
        assertEquals(before.center.y, bounds("The Iron Circus").center.y, ROW_SLACK)
    }

    /** Removes the row's first card and presses OK on its Undo card, whose swap back is drawn [late] (one frame). */
    private fun undoFirst(late: Boolean) {
        val pending = MutableStateFlow(mapOf(harbour.id to PendingRemoval(harbour, 0, "s1/ana")))
        every { viewModel.nixieRemovals } returns mockk<ContinueWatchingRemovals>(relaxed = true) {
            every { this@mockk.pending } returns pending
            every { undo(any()) } answers { if (!late) pending.value = emptyMap() }
        }
        home()
        focus("Select to undo")
        listOf(ACTION_DOWN, ACTION_UP).forEach { action ->
            compose.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(0, 0, action, KEYCODE_DPAD_CENTER, 0)))
        }
        compose.mainClock.advanceTimeByFrame()
        pending.value = emptyMap()
        compose.mainClock.advanceTimeByFrame()
    }

    @Test
    fun `TV 1_5_0 - Undo gives the card that came back the focus when it is drawn a frame after the press`() {
        undoFirst(late = true)
        settle()
        compose.onNodeWithText("A Quiet Harbor").assertIsFocused()
        assertEquals(1, focusedCount())
    }

    @Test
    fun `TV 1_5_0 - Undo keeps the focus on the card that came back when the next card is handed it`() {
        undoFirst(late = false)
        // The gate, 2026-12-19: the next card had it, the row scrolled to it, and the title was off the screen.
        compose.onNodeWithText("The Iron Circus").requestFocus()
        settle()
        compose.onNodeWithText("A Quiet Harbor").assertIsFocused()
        assertEquals(1, focusedCount())
    }

    @Test
    fun `Back to Home lands on the Up next card left`() {
        home()
        focus("Forest of Port Ellery")
        pageAndBack()
        compose.onNodeWithText("Forest of Port Ellery").assertIsFocused()
    }

    @Test
    fun `Back to Home lands on the Continue Watching episode left`() {
        home()
        focus("The Iron Circus")
        pageAndBack()
        compose.onNodeWithText("The Iron Circus").assertIsFocused()
    }

    @Test
    fun `Back to Home lands on the neighbour when the card left is gone`() {
        home()
        focus("Forest of Port Ellery")
        // Watched on its page: the show leaves Up next meanwhile.
        upNext(signal, paper)
        pageAndBack()
        compose.onNodeWithText("Paper Moons").assertIsFocused()
    }

    @Test
    fun `TV 1_1_1 - back from the player with the card left gone meanwhile, the focus stays in its row`() {
        playerHome()
        focus("Forest of Port Ellery")
        // The clock moves by hand: a change is drawn on the second step (the first only sends it).
        inPlayer = true
        repeat(2) { settle() }
        // Played from Up next (F1): while the player was up, the show moved on and Home was not composed.
        state.value = state.value.copy(content = state.value.content!!.copy(upNext = listOf(signal, paper)))
        repeat(2) { settle() }
        inPlayer = false
        repeat(2) { settle() }
        val upNextCard = listOf("A Signal in Winter", "Paper Moons").count {
            runCatching { compose.onNodeWithText(it).assertIsFocused() }.isSuccess
        }
        assertEquals("the focus is on an Up next card, not Continue watching's first", 1, upNextCard)
    }

    @Test
    fun `TV 1_1_1 - back from the player with the whole row changed meanwhile, the focus stays in that row`() {
        state.value = state.value.copy(content = state.value.content!!.copy(upNext = listOf(forest)))
        playerHome()
        focus("Forest of Port Ellery")
        inPlayer = true
        repeat(2) { settle() }
        // Played on from Up next: its one show finished, another show came in its place.
        state.value = state.value.copy(content = state.value.content!!.copy(upNext = listOf(paper)))
        repeat(2) { settle() }
        inPlayer = false
        repeat(2) { settle() }
        compose.onNodeWithText("Paper Moons").assertIsFocused()
    }

    @Test
    fun `TV 1_1_1 - a focused card its row's change left half off the screen is brought back in`() {
        // Emulator, 1.1.1: Up next's first show moved on while the player was up; the next card kept the focus, and
        // the row kept its scroll by the card that went, leaving the focused one two thirds off the screen.
        val more = (1..4).map { item("Part $it", ItemKind.Episode, show = "Show $it", episode = 1) }
        state.value = state.value.copy(
            content = state.value.content!!.copy(upNext = listOf(signal, forest, paper) + more),
        )
        home()
        focus("Forest of Port Ellery")
        // Bounds are clipped to the screen: a card cut off by the edge is narrower than a whole one.
        val whole = bounds("Forest of Port Ellery").width
        assertTrue("the row scrolled to its pivot first", bounds("A Signal in Winter").width < whole - 1f)
        upNext(forest, paper, *more.toTypedArray())
        repeat(2) { settle() }
        compose.onNodeWithText("Forest of Port Ellery").assertIsFocused()
        val card = bounds("Forest of Port Ellery")
        assertEquals("the focused card is wholly on the screen, at $card", whole, card.width, 1f)
    }

    @Test
    fun `a live update that takes the focused Up next card hands the focus to its neighbour`() {
        home()
        focus("A Signal in Winter")
        // The show was finished on another device.
        upNext(forest, paper)
        compose.onNodeWithText("Forest of Port Ellery").assertIsFocused()
        assertEquals(1, focusedCount())
    }

    private fun upNext(vararg items: MediaItem) {
        state.value = state.value.copy(content = state.value.content!!.copy(upNext = items.toList()))
        settle()
    }

    @Test
    fun `a quick Back that left Home composed gives the focus back to the card`() {
        home()
        focus("A Quiet Harbor")
        // OK opens the page, Back 0.4 s later: Home was never left, but its focus went with the page.
        onPage = true
        settle()
        compose.onNodeWithTag("page").requestFocus()
        settle()
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        onPage = false
        settle()
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        settle()
        compose.onNodeWithText("A Quiet Harbor").assertIsFocused()
    }

    private companion object {
        /** The cards' captions differ in height; a scroll to the top moves a row hundreds of pixels. */
        const val ROW_SLACK = 16f
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }
}
