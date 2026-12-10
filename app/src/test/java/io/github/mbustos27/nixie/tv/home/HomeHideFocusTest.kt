// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import android.app.Application
import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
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
import io.github.mbustos27.nixie.tv.data.HideFailure
import io.github.mbustos27.nixie.tv.data.HideRow
import io.github.mbustos27.nixie.tv.data.HideServer
import io.github.mbustos27.nixie.tv.data.RemovalServer
import io.github.mbustos27.nixie.tv.data.ResumeSnapshot
import io.github.mbustos27.nixie.tv.data.ShowHides
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.theme.cinematic.CinematicTheme
import io.github.mbustos27.nixie.tv.theme.drivein.DriveInTheme
import io.github.mbustos27.nixie.tv.theme.editorial.EditorialTheme
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.2 (B8) on the real HomeScreen, its view model faked: after the menu's Hide show the focus is on the Undo card in
 * the card's own row, and after Undo on the card that came back. The emulator's Silo pass (2026-12-08) found Up next's
 * hide handing the focus to Continue watching's card instead (the rows' restorer finds the card gone), where OK played it.
 * In every theme (TV 1.2 rows merge): the rows' own focus group and this fix both hold in each.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class HomeHideFocusTest(private val theme: NixieThemeId) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun wear() {
        listOf(DriveInTheme, CinematicTheme, EditorialTheme).forEach(NixieTheme::register)
        NixieTheme.use(theme)
    }

    @After
    fun takeOff() = NixieTheme.use(NixieThemeId.Glacier)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun episode(
        show: String,
        title: String,
        number: Int,
        progress: Float?,
    ) = MediaItem(
        id = UUID.nameUUIDFromBytes("$show/$title".toByteArray()),
        kind = ItemKind.Episode,
        title = title,
        sortName = null,
        year = 2026,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = 45,
        genres = listOf("Drama"),
        overview = "The keeper's logbook turns up on the wrong side of the bay.",
        parentTitle = show,
        seriesId = UUID.nameUUIDFromBytes(show.toByteArray()),
        seasonNumber = 1,
        episodeNumber = number,
        progress = progress,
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

    private val circus = episode("The Iron Circus", "The Lantern", 2, 0.4f)
    private val ashford = episode("Island of Ashford", "The Ferry", 4, 0.6f)
    private val signal = episode("A Signal in Winter", "Arrival", 3, null)
    private val forest = episode("Forest of Port Ellery", "Roots", 5, null)

    // A Signal in Winter is in both rows: its hide takes its Continue watching card out too, its Undo puts it back.
    private val signalStarted = episode("A Signal in Winter", "The Thaw", 2, 0.3f)
    private val continueWatching = listOf(circus, ashford, signalStarted)
    private val upNext = listOf(signal, forest)

    private val state = MutableStateFlow(
        HomeState(
            loading = false,
            content = HomeContent(
                libraries = emptyList(),
                continueWatching = continueWatching,
                upNext = upNext,
                latest = emptyList(),
                favorites = emptyList(),
                latestLibraries = emptyList(),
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

    private val sent = mutableListOf<String>()

    /** Silo slow to answer the hide while set, then answering [hideAnswer]. */
    private var hideGate: CompletableDeferred<Unit>? = null
    private var hideAnswer: HideFailure? = null
    private val hideServer = object : HideServer {
        override suspend fun hide(card: MediaItem, row: HideRow): HideFailure? {
            sent += "hide ${card.title} $row"
            hideGate?.await()
            return hideAnswer
        }

        override suspend fun show(card: MediaItem, row: HideRow) = null.also { sent += "show ${card.title} $row" }
    }

    // The Undo card stays for the whole test: its time never runs out here.
    private val hides = ShowHides(scope, hideServer, { "s1/ana" }, undoMs = 600_000)

    init {
        // HomeViewModel's nixieShown: the rows as the hides leave them (the cards of a hidden show leave, and come back).
        scope.launch {
            hides.changes.collect {
                state.value = state.value.copy(
                    content = state.value.content!!.copy(
                        continueWatching = hides.visible(HideRow.ContinueWatching, continueWatching, 0),
                        upNext = hides.visible(HideRow.UpNext, upNext, 0),
                    ),
                )
            }
        }
    }
    private val ask = MutableStateFlow<MediaItem?>(null)
    private val menuRow = MutableStateFlow(NixieRow.ContinueWatching)

    /** HomeViewModel.NixieHideMenu's confirm as it is, on the rows as they show. */
    private val hideMenu = mockk<HomeViewModel.NixieHideMenu> {
        every { offered(any()) } returns true
        every { confirm() } answers {
            val item = ask.value
            ask.value = null
            if (item != null) {
                val row = if (menuRow.value == NixieRow.UpNext) HideRow.UpNext else HideRow.ContinueWatching
                hides.hide(item, row, continueWatching, upNext)
            }
        }
    }

    private val viewModel = mockk<HomeViewModel>(relaxed = true) {
        every { state } returns this@HomeHideFocusTest.state
        every { events } returns emptyFlow()
        every { pin } returns PinGate(scope, mockk<ParentalControl>(relaxed = true)) { }
        every { nixieRemovals } returns ContinueWatchingRemovals(scope, removalServer, { "s1/ana" })
        every { nixieHides } returns hides
        every { nixieRemoveAsk } returns ask
        every { nixieMenuRow } returns menuRow
        every { nixieHideMenu } returns hideMenu
        every { nixieAskUpNextMenu(any()) } answers {
            menuRow.value = NixieRow.UpNext
            ask.value = firstArg()
        }
        every { nixieAskRemove(any()) } answers {
            if (firstArg<MediaItem?>() != null) menuRow.value = NixieRow.ContinueWatching
            ask.value = firstArg()
        }
    }

    private val updaterConfig = UpdaterConfig(versionName = "0.1.0", feedUrl = "", autoCheckDefault = false)
    private val updates = UpdateViewModel(
        UpdateManager(RuntimeEnvironment.getApplication(), updaterConfig),
        WhatsNew(RuntimeEnvironment.getApplication(), updaterConfig),
    )
    private val restore = RestoreViewModel(mockk<SettingsSync> { every { offer } returns MutableStateFlow(null) })

    /** The hero's slow zoom never stops: the clock moves only when the test says so. */
    private fun settle(ms: Long = 700) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun home() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    HomeScreen(
                        onNavigate = {},
                        takeFocusNav = { false },
                        viewModel = viewModel,
                        updates = updates,
                        restore = restore,
                    )
                }
            }
        }
        settle()
    }

    private fun press(code: Int) {
        listOf(ACTION_DOWN, ACTION_UP).forEach { action ->
            compose.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(0, 0, action, code, 0)))
            settle()
        }
    }

    /** The card's menu as holding OK opens it, then Right to Hide show (Cancel, Details[, Remove], Hide show) and OK. */
    private fun hideFromMenu(open: () -> Unit, rights: Int) {
        open()
        settle()
        compose.onNodeWithText("Cancel").assertIsFocused()
        repeat(rights) { press(KEYCODE_DPAD_RIGHT) }
        compose.onNodeWithText("Hide show").assertIsFocused()
        press(KEYCODE_DPAD_CENTER)
    }

    /** The focused card shows all of [texts] (A Signal in Winter has a card in each row). */
    private fun assertFocusedShows(vararg texts: String) {
        val match = texts.fold(isFocused()) { m, t -> m and hasText(t, substring = true) }
        compose.onNode(match).assertExists()
    }

    /** How many cards (or Undo cards) show the show's name. */
    private fun cardsOf(show: String) = compose.onAllNodesWithText(show).fetchSemanticsNodes().size

    /** The Undo card's own count of the show's name: none in a theme that draws its cards with no caption (Cinematic). */
    private fun undoNames() = if (NixieTheme.slots.stillCard == null) 1 else 0

    @Test
    fun `Up next's Hide show leaves the focus on its Undo card in Up next, and Undo on the card that came back`() {
        home()
        compose.onNodeWithText("The Iron Circus").assertIsFocused()
        press(KEYCODE_DPAD_DOWN)
        assertFocusedShows("A Signal in Winter", "Arrival")
        assertEquals("a card in each row", 2, cardsOf("A Signal in Winter"))

        hideFromMenu({ viewModel.nixieAskUpNextMenu(signal) }, rights = 2)

        assertEquals(listOf("hide Arrival UpNext"), sent)
        // Not Continue watching's card, where OK would play The Iron Circus.
        compose.onNodeWithText("Show hidden", substring = true).assertIsFocused()
        assertEquals("its Continue watching card left", undoNames(), cardsOf("A Signal in Winter"))

        press(KEYCODE_DPAD_CENTER)

        assertEquals(listOf("hide Arrival UpNext", "show Arrival UpNext"), sent)
        assertFocusedShows("A Signal in Winter", "Arrival")
        assertEquals("both cards back", 2, cardsOf("A Signal in Winter"))
        assertEquals(0, compose.onAllNodesWithText("Show hidden", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `Continue watching's Hide show of a card past the first leaves the focus on its Undo card`() {
        home()
        press(KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Island of Ashford").assertIsFocused()

        hideFromMenu({ viewModel.nixieAskRemove(ashford) }, rights = 3)

        assertEquals(listOf("hide The Ferry ContinueWatching"), sent)
        compose.onNodeWithText("Show hidden", substring = true).assertIsFocused()

        press(KEYCODE_DPAD_CENTER)

        compose.onNodeWithText("Island of Ashford").assertIsFocused()
    }

    @Test
    fun `a hide Silo doesn't take puts the cards back, and the card takes the focus its Undo card had`() {
        home()
        press(KEYCODE_DPAD_DOWN)
        val gate = CompletableDeferred<Unit>()
        hideGate = gate
        hideAnswer = HideFailure.Refused

        hideFromMenu({ viewModel.nixieAskUpNextMenu(signal) }, rights = 2)
        compose.onNodeWithText("Show hidden", substring = true).assertIsFocused()
        assertEquals(undoNames(), cardsOf("A Signal in Winter"))

        gate.complete(Unit) // Silo refuses
        settle()

        assertEquals(0, compose.onAllNodesWithText("Show hidden", substring = true).fetchSemanticsNodes().size)
        assertEquals("both cards back", 2, cardsOf("A Signal in Winter"))
        // In Up next, where the Undo card was: not Continue watching's first card.
        assertFocusedShows("A Signal in Winter", "Arrival")
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes(): List<Array<Any>> = NixieThemeId.entries.map { arrayOf<Any>(it) }
    }
}
