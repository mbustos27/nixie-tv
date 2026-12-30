// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import android.app.Application
import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
import android.view.KeyEvent.KEYCODE_MENU
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.requestFocus
import androidx.lifecycle.SavedStateHandle
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.glacier_jellyfin.androidtv.navigation.PlayerRoute
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.data.NixieRowIds
import io.github.mbustos27.nixie.tv.data.NixieSeeAll
import io.github.mbustos27.nixie.tv.data.NixieSeeAllTitles
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.detail.EpisodeTrail
import io.github.mbustos27.nixie.tv.endsWithTest
import io.github.mbustos27.nixie.tv.resetMainAfterWork
import io.github.mbustos27.nixie.tv.silo.SiloError
import io.github.mbustos27.nixie.tv.silo.SiloFailure
import io.github.mbustos27.nixie.tv.theme.cinematic.CinematicTheme
import io.github.mbustos27.nixie.tv.theme.drivein.DriveInTheme
import io.github.mbustos27.nixie.tv.theme.editorial.EditorialTheme
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * TV 1.2 (F5): See all of a Home row. The page names the row and counts its titles ("200+" when cut off), the first
 * one focused; Right on the last card stays there; an empty row and a failed read each say so (the failed one with
 * Retry). Continue watching's and Up next's cards play on OK as on Home, and holding OK opens the card's menu; the
 * watchlist's and a holiday's open the title's page. A title played reads the row again, keeping what shows if that
 * read fails, and a focused title gone from it hands the focus to its neighbour. The page in every theme.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class NixieSeeAllPageTest(private val theme: NixieThemeId) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun wear() {
        listOf(DriveInTheme, CinematicTheme, EditorialTheme).forEach(NixieTheme::register)
        NixieTheme.use(theme)
    }

    private fun item(title: String, kind: ItemKind = ItemKind.Movie) = MediaItem(
        id = UUID.nameUUIDFromBytes(title.toByteArray()),
        kind = kind,
        title = title,
        sortName = null,
        year = 2026,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = 90,
        genres = emptyList(),
        overview = null,
        parentTitle = null,
        seriesId = null,
        seasonNumber = null,
        episodeNumber = null,
        progress = 0.3f,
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

    private val titles = listOf("Salt Flats", "Desert Lights", "The Last Sleigh").map { item(it) }

    private val opened = mutableListOf<MediaItem>()
    private val detailed = mutableListOf<MediaItem>()
    private val gone = mutableListOf<DetailRoute>()
    private var retried = 0
    private var shownState by mutableStateOf(NixieSeeAllState())

    private fun page(
        row: String,
        state: NixieSeeAllState,
        label: String = "",
    ) {
        shownState = state
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    NixieSeeAllPage(
                        row,
                        shownState,
                        onOpen = { opened += it },
                        onDetails = { detailed += it },
                        onRetry = { retried++ },
                        onGo = { gone += it },
                        label = label,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun press(code: Int) {
        listOf(ACTION_DOWN, ACTION_UP).forEach { action ->
            compose.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(0, 0, action, code, 0)))
            compose.waitForIdle()
        }
    }

    private fun text(id: Int) = compose.activity.getString(id)

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /** [text] as the theme shows it: also in capitals (Drive-in's marquee), or on nixie tubes, spoken as the line. */
    private fun shown(text: String): Boolean {
        val matcher = hasText(text, ignoreCase = true) or hasContentDescription(text)
        return compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `the page names its row and counts its titles, with the first one focused`() {
        page(NixieRowIds.WATCHLIST, NixieSeeAllState(titles, loading = false))

        assertTrue(shown(text(R.string.nixie_home_watchlist)))
        val count = compose.activity.resources.getQuantityString(R.plurals.count_titles, 3, 3)
        assertTrue(shown(count))
        assertTrue(exists(NixieSeeAllTags.GRID))
        compose.onNodeWithText("Salt Flats").assertIsFocused()
    }

    @Test
    fun `a For you row's page has Silo's words as its title`() {
        val label = "Because you enjoy Drama"
        page(NixieRowIds.forYou(label), NixieSeeAllState(titles, loading = false), label = label)

        assertTrue(shown("Because you enjoy Drama"))
        compose.onNodeWithText("Salt Flats").assertIsFocused()
    }

    @Test
    fun `a row cut off at See all's most counts its titles with a plus`() {
        page(NixieRowIds.WATCHLIST, NixieSeeAllState(titles, loading = false, cut = true))
        assertTrue(shown(compose.activity.getString(R.string.nixie_see_all_count_cut, 3)))
        val count = compose.activity.resources.getQuantityString(R.plurals.count_titles, 3, 3)
        assertTrue("not the plain count", !shown(count))
    }

    @Test
    fun `holding OK on a Continue watching card opens its menu, whose Details opens the page`() {
        page(NixieRowIds.CONTINUE, NixieSeeAllState(titles, loading = false))
        compose.onNodeWithText("Desert Lights").requestFocus()
        compose.waitForIdle()

        press(KEYCODE_MENU)

        assertTrue(exists(NIXIE_CARD_MENU_TAG))
        assertTrue("no Remove here: its Undo is Home's", !shown(text(R.string.nixie_cw_remove)))
        compose.onNodeWithText(text(R.string.action_cancel)).assertIsFocused()
        compose.onNodeWithText(text(R.string.nixie_card_details)).performClick()
        compose.waitForIdle()
        assertEquals(listOf(titles[1]), detailed)
        assertTrue("OK did not play it", opened.isEmpty())
        assertTrue(!exists(NIXIE_CARD_MENU_TAG))
    }

    @Test
    fun `an episode card's menu has Go to season and Go to show, a film's has neither`() {
        // The episode trail: See all's cards have Home's menu, with the same two ways up.
        val episode = item("The Lamp Room", ItemKind.Episode)
            .copy(seriesId = UUID(4, 0), parentTitle = "Harbor Lights", seasonNumber = 2, episodeNumber = 5)
        page(NixieRowIds.UP_NEXT, NixieSeeAllState(listOf(titles[0], episode), loading = false))

        compose.onNodeWithText("Salt Flats").requestFocus()
        compose.waitForIdle()
        press(KEYCODE_MENU)
        assertTrue(exists(NIXIE_CARD_MENU_TAG))
        assertTrue("a film has no season", !exists(NixieCardMenuTags.GO_SEASON) && !exists(NixieCardMenuTags.GO_SHOW))
        compose.onNodeWithText(text(R.string.action_cancel)).performClick()
        compose.waitForIdle()

        press(KEYCODE_DPAD_RIGHT)
        press(KEYCODE_MENU)
        assertTrue(exists(NixieCardMenuTags.GO_SEASON) && exists(NixieCardMenuTags.GO_SHOW))
        compose.onNodeWithTag(NixieCardMenuTags.GO_SEASON).performClick()
        compose.waitForIdle()

        assertEquals(listOf(EpisodeTrail.of(episode).season!!.route), gone)
        assertTrue("the menu closed", !exists(NIXIE_CARD_MENU_TAG))
        assertTrue("it neither played nor opened the episode's page", opened.isEmpty() && detailed.isEmpty())
    }

    @Test
    fun `Cancel in the menu gives the focus back to its card`() {
        page(NixieRowIds.UP_NEXT, NixieSeeAllState(titles, loading = false))
        compose.onNodeWithText("The Last Sleigh").requestFocus()
        compose.waitForIdle()
        press(KEYCODE_MENU)
        compose.onNodeWithText(text(R.string.action_cancel)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("The Last Sleigh").assertIsFocused()
        assertTrue(detailed.isEmpty() && opened.isEmpty())
    }

    @Test
    fun `a focused title gone when the row is read again hands the focus to its neighbour`() {
        page(NixieRowIds.CONTINUE, NixieSeeAllState(titles, loading = false))
        compose.onNodeWithText("Desert Lights").requestFocus()
        compose.waitForIdle()

        // Played to the end: the row read again has it no more.
        shownState = NixieSeeAllState(titles - titles[1], loading = false)
        compose.waitForIdle()
        compose.onNodeWithText("The Last Sleigh").assertIsFocused()

        // The last one goes too: the one before it takes the focus.
        shownState = NixieSeeAllState(listOf(titles[0]), loading = false)
        compose.waitForIdle()
        compose.onNodeWithText("Salt Flats").assertIsFocused()
    }

    @Test
    fun `a holiday's page is named for the holiday`() {
        page("seasonal-christmas", NixieSeeAllState(titles, loading = false))
        assertTrue(shown(text(R.string.nixie_home_christmas)))
    }

    @Test
    fun `Right on the last card stays there`() {
        page(NixieRowIds.WATCHLIST, NixieSeeAllState(titles, loading = false))
        compose.onNodeWithText("The Last Sleigh").requestFocus()
        compose.waitForIdle()

        listOf(ACTION_DOWN, ACTION_UP).forEach { action ->
            compose.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(0, 0, action, KEYCODE_DPAD_RIGHT, 0)))
            compose.waitForIdle()
        }

        compose.onNodeWithText("The Last Sleigh").assertIsFocused()
    }

    @Test
    fun `OK on a card hands its title to the page`() {
        page(NixieRowIds.CONTINUE, NixieSeeAllState(titles, loading = false))
        compose.onNodeWithText("Desert Lights").performClick()
        compose.waitForIdle()
        assertEquals(listOf(titles[1]), opened)
    }

    @Test
    fun `an empty row says so`() {
        page(NixieRowIds.WATCHLIST, NixieSeeAllState(emptyList(), loading = false))
        assertTrue(exists(NixieSeeAllTags.NONE))
        compose.onNodeWithText(text(R.string.nixie_see_all_none)).fetchSemanticsNode()
        assertTrue(!exists(NixieSeeAllTags.GRID))
    }

    @Test
    fun `a failed read says so and offers Retry, focused`() {
        page(NixieRowIds.WATCHLIST, NixieSeeAllState(emptyList(), loading = false, failed = true))
        assertTrue(exists(NixieSeeAllTags.FAILED))
        compose.onNodeWithText(text(R.string.nixie_see_all_failed)).fetchSemanticsNode()
        val retry = compose.onNodeWithText(text(R.string.action_retry))
        retry.assertIsFocused()
        retry.performClick()
        compose.waitForIdle()
        assertEquals(1, retried)
    }

    @Test
    fun `while the first read runs there is no count and no card`() {
        page(NixieRowIds.WATCHLIST, NixieSeeAllState())
        assertTrue(!exists(NixieSeeAllTags.GRID) && !exists(NixieSeeAllTags.NONE) && !exists(NixieSeeAllTags.FAILED))
        val count = compose.activity.resources.getQuantityString(R.plurals.count_titles, 0, 0)
        assertTrue(!shown(count))
    }

    @Test
    fun `titles that come replace the spinner`() {
        var state by mutableStateOf(NixieSeeAllState())
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme { NixieSeeAllPage(NixieRowIds.UP_NEXT, state, onOpen = {}, onDetails = {}, onRetry = {}) }
            }
        }
        compose.waitForIdle()
        state = NixieSeeAllState(titles, loading = false)
        compose.waitForIdle()
        compose.onNodeWithText("Salt Flats").assertIsFocused()
    }

    // The view model: what OK does on each row's page, and the reads.

    private val main = UnconfinedTestDispatcher()
    private val stopped = MutableSharedFlow<UUID>(extraBufferCapacity = 4)
    private val events = mutableListOf<UiEvent>()
    private var collecting: Job? = null

    @After
    fun tearDown() {
        collecting?.cancel()
        resetMainAfterWork()
        NixieTheme.use(NixieThemeId.Glacier)
    }

    private fun model(row: String, seeAll: NixieSeeAll): NixieSeeAllViewModel {
        Dispatchers.setMain(main)
        val playback = mockk<PlaybackRepository>(relaxed = true)
        every { playback.stopped } returns stopped
        val ageFilter = mockk<AgeFilter>()
        coEvery { ageFilter.isLocked(any(), any()) } returns false
        val parental = mockk<ParentalControl>(relaxed = true)
        val route = SavedStateHandle(mapOf("rowId" to row))
        return NixieSeeAllViewModel(route, seeAll, parental, ageFilter, playback).endsWithTest().also {
            collecting = CoroutineScope(main).launch { it.events.collect { event -> events += event } }
        }
    }

    private fun reading(row: String, vararg answers: () -> List<MediaItem>): NixieSeeAll {
        val seeAll = mockk<NixieSeeAll>()
        var call = 0
        coEvery { seeAll.titles(row, any()) } answers { NixieSeeAllTitles(answers[minOf(call++, answers.lastIndex)]()) }
        return seeAll
    }

    private fun routes() = events.filterIsInstance<UiEvent.Navigate>().map { it.route }

    @Test
    fun `on Continue watching's page OK plays the title, and the menu's Details opens its page`() {
        val model = model(NixieRowIds.CONTINUE, reading(NixieRowIds.CONTINUE, { titles }))
        assertEquals(titles, model.state.value.titles)

        model.open(titles[0])
        model.details(titles[1])
        val up = DetailRoute("show", nixieSeason = 2, nixieEpisodeId = titles[2].id.toString())
        model.go(up) // the episode trail: the menu's Go to season

        assertEquals(listOf(PlayerRoute(titles[0].id.toString()), DetailRoute(titles[1].id.toString()), up), routes())
    }

    @Test
    fun `a row read past See all's most says it was cut off`() {
        val seeAll = mockk<NixieSeeAll>()
        coEvery { seeAll.titles(NixieRowIds.WATCHLIST, any()) } returns NixieSeeAllTitles(titles, cut = true)
        val state = model(NixieRowIds.WATCHLIST, seeAll).state.value
        assertEquals(NixieSeeAllState(titles, loading = false, cut = true), state)
    }

    @Test
    fun `on Up next's page OK plays too`() {
        val model = model(NixieRowIds.UP_NEXT, reading(NixieRowIds.UP_NEXT, { titles }))
        model.open(titles[2])
        assertEquals(listOf(PlayerRoute(titles[2].id.toString())), routes())
    }

    @Test
    fun `on the watchlist's and a holiday's page OK opens the title's page`() {
        model(NixieRowIds.WATCHLIST, reading(NixieRowIds.WATCHLIST, { titles })).open(titles[0])
        val christmas = "seasonal-christmas"
        model(christmas, reading(christmas, { titles })).open(titles[1])
        assertEquals(listOf(DetailRoute(titles[0].id.toString()), DetailRoute(titles[1].id.toString())), routes())
    }

    @Test
    fun `a failed read fails the page, and Retry reads again`() {
        val seeAll = reading(NixieRowIds.WATCHLIST, { error("no answer") }, { titles })
        val model = model(NixieRowIds.WATCHLIST, seeAll)
        assertEquals(NixieSeeAllState(loading = false, failed = true), model.state.value)

        model.load()

        assertEquals(NixieSeeAllState(titles, loading = false), model.state.value)
    }

    @Test
    fun `a title played reads the row again, and keeps what shows if that read fails`() {
        val after = titles.drop(1)
        val seeAll = reading(NixieRowIds.CONTINUE, { titles }, { error("no answer") }, { after })
        val model = model(NixieRowIds.CONTINUE, seeAll)

        stopped.tryEmit(titles[0].id)
        assertEquals("the failed read keeps the titles", NixieSeeAllState(titles, loading = false), model.state.value)
        stopped.tryEmit(titles[0].id)
        assertEquals(NixieSeeAllState(after, loading = false), model.state.value)
        coVerify(exactly = 3) { seeAll.titles(NixieRowIds.CONTINUE, any()) }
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

    @Test
    fun `a failed read is logged by its kind and status, never with the titles its message quotes`() {
        ShadowLog.reset()
        val quoted = IllegalArgumentException("Unexpected JSON token: {\"title\":\"A Quiet Harbor\"}")
        val failed = SiloError(SiloFailure.Malformed, 200, cause = quoted)
        model(NixieRowIds.WATCHLIST, reading(NixieRowIds.WATCHLIST, { throw failed }))

        val said = ShadowLog.getLogs().filter { "See all of a Home row failed" in it.msg.orEmpty() }
        assertEquals(listOf("See all of a Home row failed (Malformed 200)"), said.map { it.msg })
        assertEquals("no exception with it", listOf(null), said.map { it.throwable })
    }
}
