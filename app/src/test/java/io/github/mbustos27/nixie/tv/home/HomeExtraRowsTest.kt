// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import android.app.Application
import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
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
import androidx.lifecycle.Lifecycle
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
import io.github.mbustos27.nixie.tv.data.HomeParts
import io.github.mbustos27.nixie.tv.data.HomeStart
import io.github.mbustos27.nixie.tv.data.HomeViews
import io.github.mbustos27.nixie.tv.data.NixieExtrasAnswer
import io.github.mbustos27.nixie.tv.data.NixieForYouRow
import io.github.mbustos27.nixie.tv.data.NixieHoliday
import io.github.mbustos27.nixie.tv.data.NixieHomeExtras
import io.github.mbustos27.nixie.tv.data.NixieHomeSettings
import io.github.mbustos27.nixie.tv.data.NixieRowIds
import io.github.mbustos27.nixie.tv.data.NixieSeasonalRow
import io.github.mbustos27.nixie.tv.data.NixieWatchlistRow
import io.github.mbustos27.nixie.tv.data.RemovalServer
import io.github.mbustos27.nixie.tv.data.ResumeSnapshot
import io.github.mbustos27.nixie.tv.data.ShowHides
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.theme.cinematic.CinematicTheme
import io.github.mbustos27.nixie.tv.theme.drivein.DriveInTheme
import io.github.mbustos27.nixie.tv.theme.editorial.EditorialTheme
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import java.time.LocalDateTime
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.model.api.BaseItemDto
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
 * a watchlist or holiday card opens the title's page; the watchlist alone keeps Home from being empty. A title, a
 * See all card or a whole row gone on a reload hands the focus on, never to the top bar; Back brings every row back
 * to its first card. A Jellyfin profile's Home has none of it. In every theme: a theme's cards and titles set the rows'
 * heights, so the place is checked in each.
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
        every { nixieHides } returns ShowHides(scope, mockk(relaxed = true), { "s1/ana" }) // TV 1.2 (B8)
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

    /** Home read again (back from the player, a live update): the watchlist's and holiday rows are now [extras]. */
    private fun reload(extras: NixieHomeExtras) {
        state.value = state.value.copy(content = state.value.content?.copy(nixieExtras = extras))
        settle()
    }

    /** A card's place across the page, in px, as laid out (the first node with its title, in any case). */
    private fun left(text: String): Float? =
        compose.onAllNodesWithText(text, ignoreCase = true).fetchSemanticsNodes().firstOrNull()?.positionInRoot?.x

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
        // Home as HomeStart makes it of a Jellyfin profile whose parts would answer a watchlist and a holiday row, and
        // See all on both rows, if they were asked (its rows as saved, the server out of reach just now).
        var asked = 0
        val parts = object : HomeParts {
            override suspend fun views() = HomeViews(listOf(movies))

            override suspend fun resume(): List<BaseItemDto> = error("out of reach")

            override suspend fun nextUp(): List<BaseItemDto> = error("out of reach")

            override suspend fun items(dtos: List<BaseItemDto>) = emptyList<MediaItem>()

            override suspend fun nixieExtras(now: LocalDateTime): NixieExtrasAnswer {
                asked++
                val holiday = NixieSeasonalRow(NixieHoliday.Christmas, listOf(sleigh, desert, saltFlats), more = true)
                return NixieExtrasAnswer(
                    NixieWatchlistRow(listOf(saltFlats, desert), more = true),
                    listOf(holiday),
                )
            }

            override suspend fun nixieForYou(now: LocalDateTime): List<NixieForYouRow> {
                asked++
                return listOf(forYou("Drama", 3))
            }
        }
        val saved = HomeContent(
            libraries = listOf(movies),
            continueWatching = listOf(harbour, circus),
            upNext = listOf(signal),
            latest = emptyList(),
        )
        val made = runBlocking {
            HomeStart.rows(parts, saved, NixieHomeSettings(), LocalDateTime.of(2026, 12, 8, 20, 0)).toList().last()
        }
        assertEquals("nothing past Up next is asked", 0, asked)
        home(made.content.continueWatching, made.content.upNext, made.content.nixieExtras)

        assertTrue(!exists(NixieExtrasTags.WATCHLIST))
        assertTrue((0 until NixieRowIds.FOR_YOU_MOST).none { exists(NixieExtrasTags.forYou(it)) })
        assertTrue(!exists(NixieExtrasTags.seasonal(NixieHoliday.Christmas)))
        assertTrue(compose.onAllNodesWithText(text(R.string.nixie_home_see_all)).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("A Signal in Winter").requestFocus()
        settle()
        press(KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("A Signal in Winter").assertIsFocused()
    }

    /** One of Silo's For you rows: [genre]'s first [count] films. */
    private fun forYou(
        genre: String,
        count: Int,
        more: Boolean = false,
    ) = NixieForYouRow(genre, "Because you enjoy $genre", (1..count).map { item("$genre $it") }, more)

    @Test
    fun `one For you row sits between the watchlist and the holiday row, with no gap for the others`() {
        home(listOf(harbour), listOf(signal), extras.copy(forYou = listOf(forYou("Drama", 3))))
        val steps = listOf(
            text(R.string.nixie_home_watchlist),
            "Because you enjoy Drama",
            text(R.string.nixie_home_christmas),
        )
            .map { span(it).start }.zipWithNext { a, b -> b - a }
        assertEquals("each row is one row below the last", steps[0], steps[1], 1f)

        compose.onNodeWithText("Salt Flats").requestFocus()
        settle()
        listOf("Drama 1", "The Last Sleigh").forEach {
            press(KEYCODE_DPAD_DOWN)
            compose.onNodeWithText(it).assertIsFocused()
        }
        press(KEYCODE_DPAD_UP)
        compose.onNodeWithText("Drama 1").assertIsFocused()
    }

    @Test
    fun `For you rows that come late keep the focused holiday card in the rows' place`() {
        home(listOf(harbour), listOf(signal))
        compose.onNodeWithText("The Last Sleigh").requestFocus()
        settle()
        assertTrue(inPlace("The Last Sleigh"))

        reload(extras.copy(forYou = listOf("Drama", "Crime", "War").map { forYou(it, 8) }))
        compose.onNodeWithText("The Last Sleigh").assertIsFocused()
        assertTrue("its card and title still show", inPlace("The Last Sleigh"))
        assertTrue(inPlace(text(R.string.nixie_home_christmas)))
    }

    @Test
    fun `For you rows that come late never draw the focused card out of its place, not for one frame`() {
        home(listOf(harbour), listOf(signal))
        compose.onNodeWithText("The Last Sleigh").requestFocus()
        settle()
        val at = span("The Last Sleigh").start

        val late = extras.copy(forYou = listOf("Drama", "Crime", "War").map { forYou(it, 8) })
        state.value = state.value.copy(content = state.value.content?.copy(nixieExtras = late))
        repeat(FRAMES) { frame ->
            compose.mainClock.advanceTimeByFrame()
            assertEquals("frame $frame", at, span("The Last Sleigh").start, 1f)
        }
        assertTrue("the rows are in", exists(NixieExtrasTags.forYou(2)))
    }

    @Test
    fun `the focus stays on its card when a For you row above goes or the rows change places`() {
        val (drama, crime, war) = listOf("Drama", "Crime", "War").map { forYou(it, 4) }
        home(listOf(harbour), listOf(signal), extras.copy(forYou = listOf(drama, crime, war)))
        compose.onNodeWithText("Crime 3").requestFocus()
        settle()

        reload(extras.copy(forYou = listOf(crime, war)))
        compose.onNodeWithText("Crime 3").assertIsFocused()
        assertTrue(inPlace("Crime 3"))

        reload(extras.copy(forYou = listOf(war, crime)))
        compose.onNodeWithText("Crime 3").assertIsFocused()
        assertTrue(inPlace("Crime 3"))

        // Its own row goes: the row after it takes the focus, not the holiday's.
        reload(extras.copy(forYou = listOf(drama, crime, war)))
        reload(extras.copy(forYou = listOf(drama, war)))
        compose.onNodeWithText("War 1").assertIsFocused()
    }

    @Test
    fun `a For you card that keeps the focus comes back in view when the cards before it change`() {
        val row = forYou("Drama", 12)
        home(listOf(harbour), listOf(signal), extras.copy(forYou = listOf(row)))
        compose.onNodeWithText("Drama 1").requestFocus()
        settle()
        repeat(5) { press(KEYCODE_DPAD_RIGHT) }
        compose.onNodeWithText("Drama 6").assertIsFocused()

        // The first cards on screen went to the row's end, and the focused one is the row's first now.
        val moved = row.copy(items = row.items.drop(5) + row.items.take(5))
        reload(extras.copy(forYou = listOf(moved)))

        compose.onNodeWithText("Drama 6").assertIsFocused()
        val node = compose.onNodeWithText("Drama 6").fetchSemanticsNode()
        val width = compose.activity.resources.displayMetrics.widthPixels
        assertTrue("wholly on screen", node.positionInRoot.x >= 0 && node.positionInRoot.x + node.size.width <= width)
    }

    @Test
    fun `For you rows gone on a reload hand the focus on`() {
        val three = listOf("Drama", "Crime", "War").map { forYou(it, 3) }
        home(listOf(harbour), listOf(signal), extras.copy(forYou = three))
        compose.onNodeWithText("War 2").requestFocus()
        settle()

        reload(extras.copy(forYou = three.take(1)))
        compose.onNodeWithText("The Last Sleigh").assertIsFocused()
        assertTrue(inPlace("The Last Sleigh"))
    }

    @Test
    fun `See all of a For you row opens the page with Silo's key and words`() {
        val rows = listOf(forYou("Drama", 3), forYou("Crime", 3, more = true))
        val more = setOf(NixieRowIds.forYou("Because you enjoy Crime"))
        home(listOf(harbour), listOf(signal), extras.copy(forYou = rows, more = more))
        compose.onNodeWithText("Crime 3").requestFocus()
        settle()
        press(KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText(text(R.string.nixie_home_see_all)).assertIsFocused()
        press(KEYCODE_DPAD_CENTER)

        assertEquals(
            listOf(NixieSeeAllRoute(NixieRowIds.forYou("Because you enjoy Crime"), "Crime", "Because you enjoy Crime")),
            navigated.map { it.route },
        )
    }

    @Test
    fun `a title or a whole row gone on a reload hands the focus on, never to the top bar`() {
        home(listOf(harbour, circus), listOf(signal))
        compose.onNodeWithText("Desert Lights").requestFocus()
        settle()

        // Watched to the end: the watchlist read again has it no more; its neighbour takes the focus.
        reload(extras.copy(watchlist = listOf(saltFlats)))
        compose.onNodeWithText("Salt Flats").assertIsFocused()

        // The last one goes too, and the row with it: the holiday row that comes up into its place takes the focus.
        reload(extras.copy(watchlist = emptyList()))
        compose.onNodeWithText("The Last Sleigh").assertIsFocused()
        assertTrue(inPlace("The Last Sleigh"))

        // The holiday's window closes: back up to Up next.
        reload(NixieHomeExtras())
        compose.onNodeWithText("A Signal in Winter").assertIsFocused()
    }

    @Test
    fun `See all's card gone on a reload hands the focus to the row's last card`() {
        home(listOf(harbour, circus), listOf(signal), extras.copy(more = setOf(NixieRowIds.WATCHLIST)))
        compose.onNodeWithText(text(R.string.nixie_home_see_all)).requestFocus()
        settle()

        reload(extras)

        compose.onNodeWithText("Desert Lights").assertIsFocused()
    }

    @Test
    fun `Back from far along the watchlist brings its row back to its first card`() {
        val long = (1..8).map { item("Film $it") }
        home(listOf(harbour), listOf(signal), extras.copy(watchlist = long))
        // Where the first card sits unfocused (a focused card is drawn larger).
        val start = left("Film 1")!!
        compose.onNodeWithText("Film 1", ignoreCase = true).requestFocus()
        settle()
        repeat(6) { press(KEYCODE_DPAD_RIGHT) }
        compose.onNodeWithText("Film 7", ignoreCase = true).assertIsFocused()
        assertTrue("the row went along", (left("Film 1") ?: Float.NEGATIVE_INFINITY) < start)

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()

        compose.onNodeWithText(text(R.string.nav_home)).assertIsFocused()
        assertEquals("the watchlist starts at its first card again", start, left("Film 1"))
    }

    private fun standby() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        settle()
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        settle()
    }

    @Test
    fun `TV 1_5_1 - a wake asks for a new ranking, and says when a row past Up next has the focus`() {
        val inRow = slot<() -> Boolean>()
        every { viewModel.nixieAwake(capture(inRow)) } just runs
        home(listOf(harbour), listOf(signal), extras.copy(forYou = listOf(forYou("Drama", 3))))
        verify(exactly = 0) { viewModel.nixieAwake(any()) }

        standby()
        verify(exactly = 1) { viewModel.nixieAwake(any()) }
        verify(exactly = 1) { viewModel.nixieLeft() }
        compose.onNodeWithText("A Quiet Harbor").assertIsFocused()
        assertTrue("Continue watching doesn't move", !inRow.captured())
        listOf("Salt Flats", "Drama 1", "The Last Sleigh").forEach {
            compose.onNodeWithText(it).requestFocus()
            settle()
            assertTrue("$it's row would move", inRow.captured())
        }
        compose.onNodeWithText("A Signal in Winter").requestFocus()
        settle()
        assertTrue("Up next doesn't move", !inRow.captured())
    }

    @Test
    fun `TV 1_5_1 - ranked again, For you starts at its new first card and the focus stays`() {
        val long = forYou("Drama", 10)
        home(listOf(harbour), listOf(signal), NixieHomeExtras(forYou = listOf(long)))
        val start = left("Drama 1")!!
        val again = NixieHomeExtras(forYou = listOf(long.copy(items = long.items.reversed())))
        state.value = state.value.let {
            it.copy(content = it.content?.copy(nixieExtras = again), nixieRankedAgain = it.nixieRankedAgain + 1)
        }
        settle()
        compose.onNodeWithText("A Quiet Harbor").assertIsFocused()
        assertEquals(start, left("Drama 10")!!, 1f)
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

        /** Frames looked at after a change. */
        const val FRAMES = 6

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes(): List<Array<Any>> = NixieThemeId.entries.map { arrayOf<Any>(it) }
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }
}
