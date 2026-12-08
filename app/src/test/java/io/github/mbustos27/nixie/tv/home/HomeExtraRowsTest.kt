// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import android.app.Application
import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_UP
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.requestFocus
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeContent
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.Library
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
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
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.glacier_jellyfin.androidtv.update.UpdateViewModel
import io.github.mbustos27.nixie.tv.data.ContinueWatchingRemovals
import io.github.mbustos27.nixie.tv.data.NixieHoliday
import io.github.mbustos27.nixie.tv.data.NixieHomeExtras
import io.github.mbustos27.nixie.tv.data.NixieRowIds
import io.github.mbustos27.nixie.tv.data.NixieSeasonalRow
import io.github.mbustos27.nixie.tv.data.RemovalServer
import io.github.mbustos27.nixie.tv.data.ResumeSnapshot
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.theme.cinematic.CinematicTheme
import io.github.mbustos27.nixie.tv.theme.drivein.DriveInTheme
import io.github.mbustos27.nixie.tv.theme.editorial.EditorialTheme
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.2 (rows, B6 B7 F5): the real HomeScreen with a Silo profile's extras. The watchlist and the holiday rows come
 * after Up next; Home keeps its look (the rows' place is as tall as Continue watching and Up next), and a row below
 * comes up into it as the focus goes down to it. A row that holds more ends with See all, which opens its page; OK on
 * a watchlist or holiday card opens the title's page; the watchlist alone keeps Home from being empty. In every theme:
 * a theme's cards and titles set the rows' heights, so the place is checked in each.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class HomeExtraRowsTest(private val theme: NixieThemeId) {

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
        genres = listOf("Drama"),
        overview = "A ferry crossing in the off season, told $title's way.",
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
    private val signal = item("Arrival", ItemKind.Episode, show = "A Signal in Winter", episode = 3)
    private val saltFlats = item("Salt Flats")
    private val desert = item("Desert Lights")
    private val sleigh = item("The Last Sleigh")
    private val movies = Library(UUID.nameUUIDFromBytes("m".toByteArray()), "Movies", LibraryKind.Movies, 25_000, null)

    private val extras = NixieHomeExtras(
        watchlist = listOf(saltFlats, desert),
        seasonal = listOf(NixieSeasonalRow(NixieHoliday.Christmas, listOf(sleigh))),
    )

    private val state = MutableStateFlow(HomeState(loading = true, userName = "Ana"))
    private val navigated = mutableListOf<UiEvent.Navigate>()

    private val removalServer = object : RemovalServer {
        override suspend fun snapshot(itemId: UUID) = ResumeSnapshot(1_000, false, 1, null)

        override suspend fun setPosition(itemId: UUID, positionTicks: Long) = Unit
    }

    private val viewModel = mockk<HomeViewModel>(relaxed = true) {
        every { state } returns this@HomeExtraRowsTest.state
        every { events } returns emptyFlow()
        every { pin } returns PinGate(scope, mockk<ParentalControl>(relaxed = true)) { }
        every { nixieRemovals } returns ContinueWatchingRemovals(scope, removalServer, { "s1/ana" })
        every { nixieRemoveAsk } returns MutableStateFlow(null)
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

    private fun home(
        continueWatching: List<MediaItem>,
        upNext: List<MediaItem>,
        extras: NixieHomeExtras = this.extras,
    ) {
        state.value = HomeState(
            loading = false,
            content = HomeContent(
                libraries = listOf(movies),
                continueWatching = continueWatching,
                upNext = upNext,
                latest = emptyList(),
                favorites = emptyList(),
                latestLibraries = emptyList(),
                nixieExtras = extras,
            ),
            userName = "Ana",
            nixieContinueWatchingIn = true,
            nixieUpNextIn = true,
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    HomeScreen(
                        onNavigate = { navigated += it },
                        viewModel = viewModel,
                        updates = updates,
                        restore = restore,
                    )
                }
            }
        }
        settle()
    }

    private fun text(id: Int) = compose.activity.getString(id)

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /**
     * Where a text's node is laid out, top and bottom in px (also when the rows' place clips it); in any case, as a theme
     * may set a row's title in capitals (Drive-in).
     */
    private fun span(text: String): ClosedFloatingPointRange<Float> {
        val node = compose.onAllNodesWithText(text, ignoreCase = true).fetchSemanticsNodes().first()
        return node.positionInRoot.y..(node.positionInRoot.y + node.size.height)
    }

    /** The rows' place on the page, in px. */
    private fun rowsPlace(): ClosedFloatingPointRange<Float> {
        val node = compose.onNodeWithTag(NixieHomeTags.ROWS).fetchSemanticsNode()
        return node.positionInRoot.y..(node.positionInRoot.y + node.size.height)
    }

    private fun inPlace(text: String): Boolean {
        val place = rowsPlace()
        val it = span(text)
        return it.start >= place.start && it.endInclusive <= place.endInclusive
    }

    @Test
    fun `the watchlist and the holiday rows come after Up next, and Home keeps its look`() {
        home(listOf(harbour, circus), listOf(signal))

        val watchlist = text(R.string.nixie_home_watchlist)
        val christmas = text(R.string.nixie_home_christmas)
        val tops = listOf(
            text(R.string.home_continue_watching),
            text(R.string.nixie_home_up_next),
            watchlist,
            christmas,
        ).map { span(it).start }
        assertEquals("Continue watching, Up next, the watchlist, Christmas", tops.sorted(), tops)
        assertTrue(exists(NixieExtrasTags.WATCHLIST) && exists(NixieExtrasTags.seasonal(NixieHoliday.Christmas)))
        // The rows' place is Continue watching and Up next, on one 1080p screen; the rows below wait under it.
        assertTrue("Up next is in the rows' place", inPlace("A Signal in Winter"))
        assertTrue("the watchlist waits below", span(watchlist).start >= rowsPlace().endInclusive)
        assertTrue("the rows end on screen (${rowsPlace().endInclusive})", rowsPlace().endInclusive <= SCREEN)
        compose.onNodeWithText("A Quiet Harbor").assertIsFocused()
    }

    @Test
    fun `Down from Up next goes to the watchlist, and its row comes up into the rows' place`() {
        home(listOf(harbour, circus), listOf(signal))
        compose.onNodeWithText("A Signal in Winter").requestFocus()
        settle()

        press(KEYCODE_DPAD_DOWN)

        compose.onNodeWithText("Salt Flats").assertIsFocused()
        val watchlist = text(R.string.nixie_home_watchlist)
        assertTrue("the watchlist's title and cards are in the rows' place", inPlace(watchlist))
        assertTrue(inPlace("Salt Flats"))
        assertTrue("on screen", span("Salt Flats").endInclusive <= SCREEN)
        // The hero follows the focused card there too.
        compose.onNodeWithTag(NixieHomeTags.HERO).assert(hasContentDescription("Salt Flats", substring = true))

        press(KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("The Last Sleigh").assertIsFocused()
        assertTrue(inPlace(text(R.string.nixie_home_christmas)) && inPlace("The Last Sleigh"))

        // Up again, a row at a time, back to Continue watching at the top.
        listOf("Salt Flats", "A Signal in Winter", "A Quiet Harbor").forEach { card ->
            press(KEYCODE_DPAD_UP)
            compose.onNodeWithText(card).assertIsFocused()
            assertTrue("$card is in the rows' place", inPlace(card))
        }
        assertTrue(inPlace(text(R.string.home_continue_watching)))
    }

    @Test
    fun `Back from a holiday row goes to the top bar, and the rows go back to the top`() {
        home(listOf(harbour, circus), listOf(signal))
        compose.onNodeWithText("The Last Sleigh").requestFocus()
        settle()
        assertTrue(inPlace("The Last Sleigh"))
        assertTrue("Continue watching moved up out of the place", !inPlace(text(R.string.home_continue_watching)))

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()

        compose.onNodeWithText(text(R.string.nav_home)).assertIsFocused()
        assertTrue(inPlace(text(R.string.home_continue_watching)) && inPlace("A Signal in Winter"))
    }

    @Test
    fun `a row that holds more ends with See all, which opens the row's page`() {
        home(listOf(harbour, circus), listOf(signal), extras.copy(more = setOf(NixieRowIds.CONTINUE)))
        val seeAll = text(R.string.nixie_home_see_all)
        val cards = compose.onAllNodesWithText(seeAll).fetchSemanticsNodes()
        assertEquals("only Continue watching holds more", 1, cards.size)
        // At the end of Continue watching: after its last card, on its line.
        val circusCard = compose.onAllNodesWithText("The Iron Circus").fetchSemanticsNodes().first()
        val card = compose.onAllNodesWithText(seeAll).fetchSemanticsNodes().first()
        assertTrue(card.positionInRoot.x > circusCard.positionInRoot.x)
        assertTrue(span(seeAll).start < span(text(R.string.nixie_home_up_next)).start)

        compose.onNodeWithText(seeAll).performClick()
        settle()

        assertEquals(listOf(NixieSeeAllRoute(NixieRowIds.CONTINUE)), navigated.map { it.route })
    }

    @Test
    fun `See all on the watchlist and a holiday row opens that row's page`() {
        val more = setOf(NixieRowIds.WATCHLIST, NixieRowIds.seasonal(NixieHoliday.Christmas))
        home(listOf(harbour), listOf(signal), extras.copy(more = more))
        val seeAll = compose.onAllNodesWithText(text(R.string.nixie_home_see_all))
        assertEquals(2, seeAll.fetchSemanticsNodes().size)

        // With the remote: the row comes up as its See all takes the focus, and OK opens the page.
        seeAll[0].requestFocus()
        settle()
        press(KEYCODE_DPAD_CENTER)
        seeAll[1].requestFocus()
        settle()
        assertTrue(inPlace(text(R.string.nixie_home_christmas)))
        press(KEYCODE_DPAD_CENTER)

        assertEquals(
            listOf(NixieSeeAllRoute(NixieRowIds.WATCHLIST), NixieSeeAllRoute("seasonal-christmas")),
            navigated.map { it.route },
        )
    }

    @Test
    fun `OK on a watchlist or holiday card opens the title's page`() {
        home(listOf(harbour), listOf(signal))

        listOf("Desert Lights", "The Last Sleigh").forEach {
            compose.onNodeWithText(it).requestFocus()
            settle()
            press(KEYCODE_DPAD_CENTER)
        }

        verify(exactly = 1) { viewModel.openDetails(desert) }
        verify(exactly = 1) { viewModel.openDetails(sleigh) }
        verify(exactly = 0) { viewModel.openContinueWatching(any()) }
    }

    @Test
    fun `with Continue watching and Up next empty, the watchlist keeps Home from being empty`() {
        home(emptyList(), emptyList())

        assertTrue("no empty page", !exists(NixieHomeTags.ALL_EMPTY))
        assertTrue("Continue watching says it is empty", exists(NixieHomeTags.CONTINUE_EMPTY))
        assertTrue("Up next says it is empty", exists(NixieHomeTags.UP_NEXT_EMPTY))
        compose.onNodeWithText("Salt Flats").assertIsFocused()
        compose.onNodeWithTag(NixieHomeTags.HERO).assert(hasContentDescription("Salt Flats", substring = true))
    }

    @Test
    fun `a Jellyfin profile's Home has nothing past Up next`() {
        home(listOf(harbour, circus), listOf(signal), NixieHomeExtras())

        assertTrue(!exists(NixieExtrasTags.WATCHLIST))
        assertTrue(compose.onAllNodesWithText(text(R.string.nixie_home_see_all)).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("A Signal in Winter").requestFocus()
        settle()
        press(KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("A Signal in Winter").assertIsFocused()
    }

    private fun press(code: Int) {
        listOf(ACTION_DOWN, ACTION_UP).forEach { action ->
            compose.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(0, 0, action, code, 0)))
            settle()
        }
    }

    companion object {
        /** The screen's height in px (1080p). */
        private const val SCREEN = 1080f

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes(): List<Array<Any>> = NixieThemeId.entries.map { arrayOf<Any>(it) }
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }
}
