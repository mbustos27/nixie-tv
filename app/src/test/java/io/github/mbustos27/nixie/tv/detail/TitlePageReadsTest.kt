// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import android.app.Application
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.lifecycle.SavedStateHandle
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.MusicRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.Season
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackSelections
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailers
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.detail.DetailScreen
import io.github.glacier_jellyfin.androidtv.detail.DetailViewModel
import io.github.glacier_jellyfin.androidtv.music.MusicController
import io.github.glacier_jellyfin.androidtv.navigation.PlayerRoute
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.mbustos27.nixie.tv.data.WatchedServer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.5.5 (parity with desktop 1.24.1), on Glacier's real page and view model with the server faked. A film stopped
 * part way offers Resume and Play from the start at once, and neither once it is marked, whatever read was under way.
 * What a show's page couldn't read is said there with Try again; with nothing to play it has no Play.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TitlePageReadsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication()
    private val filmId = UUID(8, 1)
    private val showId = UUID(8, 2)
    private val season1 = Season(UUID(8, 3), 1, "Season 1", 2)
    private val season2 = Season(UUID(8, 4), 2, "Season 2", 2)
    private val episodes = (1..2).map { item(UUID(8, 10L + it), ItemKind.Episode, "Chapter $it", number = it) }

    private val stopped = MutableSharedFlow<UUID>(extraBufferCapacity = 8)
    private val playedChanged = MutableSharedFlow<UUID>(extraBufferCapacity = 8)
    private val opened = mutableListOf<Any>()

    /** What the server has now, and what it refuses. */
    private var film = item(filmId, ItemKind.Movie, "Film")
    private var next: MediaItem? = null
    private val away = mutableSetOf<String>()
    private val repository = mockk<DetailRepository>(relaxed = true)

    @After
    fun tearDown() = unmockkAll()

    private fun item(
        id: UUID,
        kind: ItemKind,
        title: String,
        number: Int? = null,
    ) = MediaItem(
        id = id, kind = kind, title = title, sortName = null, year = null,
        communityRating = null, officialRating = null, runtimeMinutes = 100, genres = emptyList(), overview = null,
        parentTitle = null, seriesId = showId.takeIf { kind == ItemKind.Episode }, seasonNumber = number?.let { 1 },
        episodeNumber = number, progress = null, remainingMinutes = null, unwatchedCount = null, isFavorite = false,
        played = false, childCount = null, quality = null, posterUrl = null, thumbUrl = null, backdropUrl = null,
    )

    private fun page(item: MediaItem) = ItemDetails(
        item = item, cast = emptyList(), tracks = null, trailers = Trailers(localCount = 0, youTube = emptyList()),
        seriesId = item.seriesId, seasonId = season1.id.takeIf { item.kind == ItemKind.Episode },
        premiereDate = null, seasonCount = null, episodeCount = null,
    )

    private fun <T> given(what: String, answer: T): T = if (what in away) throw IOException("away") else answer

    private fun show(id: UUID): DetailViewModel {
        coEvery { repository.details(filmId) } answers { given("details", page(film)) }
        coEvery { repository.details(showId) } answers {
            given("details", page(item(showId, ItemKind.Series, "Harbor Lights")))
        }
        episodes.forEach { episode ->
            coEvery { repository.details(episode.id) } answers { given("d$episode", page(episode)) }
        }
        coEvery { repository.similar(any()) } returns emptyList()
        coEvery { repository.seasons(showId) } answers { given("seasons", listOf(season1)) }
        coEvery { repository.episodes(showId, season1.id) } answers { given("episodes", episodes) }
        coEvery { repository.nextEpisode(showId) } answers { given("next", next) }
        coEvery { repository.setPlayed(any(), any()) } coAnswers {
            film = film.copy(played = secondArg(), progress = null, remainingMinutes = null)
            playedChanged.tryEmit(firstArg())
        }
        every { repository.playedChanged } returns playedChanged
        every { repository.favoriteChanged } returns MutableSharedFlow()
        val playback = mockk<PlaybackRepository>(relaxed = true)
        every { playback.stopped } returns stopped
        val trackSelections = mockk<TrackSelections>(relaxed = true)
        coEvery { trackSelections.get(any()) } returns null
        val versions = mockk<VersionChooser>()
        coEvery { versions.choose(any()) } returns null
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.settings } returns MutableStateFlow(ProfileSettings())
        coEvery { settings.current() } returns ProfileSettings()
        val ageFilter = mockk<AgeFilter>()
        coEvery { ageFilter.isLocked(any(), any()) } returns false
        val parental = mockk<ParentalControl>(relaxed = true)
        every { parental.unlockedItems } returns MutableStateFlow(emptySet())
        val music = mockk<MusicRepository>(relaxed = true)
        coEvery { music.themeSong(any()) } returns null
        val model = DetailViewModel(
            SavedStateHandle(mapOf("itemId" to id.toString())),
            repository,
            trackSelections,
            music,
            playback,
            settings,
            mockk<ServerPreferencesRepository>(relaxed = true),
            parental,
            ageFilter,
            mockk<MusicController>(relaxed = true),
            versions,
            mockk<WatchedServer>(relaxed = true),
        )
        compose.mainClock.autoAdvance = false // the page's motion never rests
        compose.setContent { Screen(model) }
        settle(2_000)
        return model
    }

    @Composable
    private fun Screen(model: DetailViewModel) {
        CompositionLocalProvider(LocalInputModeManager provides Dpad) {
            // as navigation does it: the page is composed anew on the way back, with its saved state
            val saved = rememberSaveableStateHolder()
            if (onTop) {
                val top = remember { FocusRequester() }
                Box(Modifier.fillMaxSize().focusRequester(top).focusable())
                LaunchedEffect(Unit) { top.requestFocus() }
            } else {
                saved.SaveableStateProvider("page") {
                    GlacierTheme {
                        DetailScreen(onNavigate = { opened += it.route }, onBack = {}, viewModel = model)
                    }
                }
            }
        }
    }

    /** Another page (the player, a show's page) is over this one. */
    private var onTop by mutableStateOf(false)

    /** OK on what has the focus, which opens another page ([between]: a key before it covers this one); then Back. */
    private fun openAndComeBack(between: Int? = null, whileOpen: () -> Unit = {}) {
        val before = opened.size
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("a page opened", before + 1, opened.size)
        between?.let(::press)
        onTop = true
        settle()
        whileOpen()
        onTop = false
        settle()
    }

    private fun stopPartWay() {
        film = film.copy(progress = 0.4f, remainingMinutes = 60)
        stopped.tryEmit(filmId)
        settle()
    }

    private fun settle(ms: Long = 600) = repeat((ms / 100).toInt()) {
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()
        Thread.sleep(5)
    }

    private fun press(code: Int) {
        compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        settle()
    }

    private fun has(words: String) = compose.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()

    private fun has(id: Int) = has(app.getString(id))

    private fun focused(): String = compose.onAllNodes(isFocused()).fetchSemanticsNodes().joinToString { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
    }

    private val resume = app.getString(R.string.detail_resume_left, 60)
    private val again = app.getString(R.string.action_retry)
    private val play = app.getString(R.string.hero_play)

    @Test
    fun `stopped part way, the page offers Resume and Play from the start, and neither once marked watched`() {
        val model = show(filmId)
        assertFalse(has(R.string.nixie_play_from_start))
        stopPartWay()
        assertTrue(has(resume))
        assertTrue(has(R.string.nixie_play_from_start))
        model.togglePlayed()
        settle()
        assertFalse(has(resume))
        assertFalse(has(R.string.nixie_play_from_start))
        // once when it opened, once after the stop: the page's own mark is not read again
        coVerify(exactly = 2) { repository.details(filmId) }
    }

    @Test
    fun `a read from before the mark never brings Resume back`() {
        val model = show(filmId)
        val old = CompletableDeferred<ItemDetails>()
        var reads = 0
        coEvery { repository.details(filmId) } coAnswers { if (++reads == 1) old.await() else page(film) }
        stopPartWay()
        val before = page(film)
        model.togglePlayed()
        old.complete(before)
        settle()
        assertFalse(has(resume))
        assertTrue(model.state.value.item!!.played)
        assertEquals("the stop is still followed, after the mark", 2, reads)
    }

    @Test
    fun `a stop that comes in during a mark is read once the mark is answered`() {
        val model = show(filmId)
        val answer = CompletableDeferred<Unit>()
        coEvery { repository.setPlayed(filmId, true) } coAnswers {
            answer.await()
            film = film.copy(played = true, progress = null, remainingMinutes = null)
        }
        model.togglePlayed()
        settle(200)
        stopPartWay()
        assertFalse(has(resume))
        answer.complete(Unit)
        settle()
        assertFalse(has(resume))
        assertTrue(model.state.value.item!!.played)
    }

    @Test
    fun `marked on another page of the same film, Resume goes here too`() {
        show(filmId)
        stopPartWay()
        assertTrue(has(resume))
        film = film.copy(played = true, progress = null, remainingMinutes = null)
        playedChanged.tryEmit(filmId)
        settle()
        assertFalse(has(resume))
    }

    /** Episode 1's page; the server has it as [first] says, and episode 2 as next once it is watched. */
    private fun showFirstEpisode(first: () -> MediaItem): DetailViewModel {
        val model = show(episodes[0].id)
        coEvery { repository.details(episodes[0].id) } answers { page(first()) }
        coEvery { repository.nextEpisode(showId) } answers { episodes[if (first().played) 1 else 0] }
        return model
    }

    @Test
    fun `an episode marked watched right after its stop stays the page's episode`() {
        var first = episodes[0]
        val model = showFirstEpisode { first }
        val old = CompletableDeferred<ItemDetails>()
        var reads = 0
        coEvery { repository.details(episodes[0].id) } coAnswers { if (++reads == 1) old.await() else page(first) }
        coEvery { repository.setPlayed(episodes[0].id, true) } coAnswers {
            first = first.copy(played = true)
            playedChanged.tryEmit(episodes[0].id)
        }
        stopped.tryEmit(episodes[0].id)
        settle()
        model.togglePlayed()
        settle()
        assertTrue("the stop is read again", reads >= 2)
        assertEquals(episodes[0].id, model.state.value.item?.id)
        assertTrue(model.state.value.item!!.played)
    }

    @Test
    fun `an episode marked on another page stays this page's, and only a stop at its end moves on`() {
        var first = episodes[0]
        val model = showFirstEpisode { first }
        first = first.copy(played = true)
        playedChanged.tryEmit(episodes[0].id)
        settle()
        assertEquals(episodes[0].id, model.state.value.item?.id)
        assertTrue(model.state.value.item!!.played)
        stopped.tryEmit(episodes[0].id)
        settle()
        assertEquals("watched to the end", episodes[1].id, model.state.value.item?.id)
    }

    @Test
    fun `back from the player an episode's page is on Play, and on Resume once the stop is read`() {
        var first = episodes[0]
        showFirstEpisode { first }
        assertTrue(focused(), focused().contains("E1"))
        val play = focused()
        openAndComeBack()
        assertEquals("back at once", play, focused())
        openAndComeBack(between = KeyEvent.KEYCODE_BACK)
        assertEquals("Back before the player was there, and again", play, focused())
        openAndComeBack()
        first = first.copy(progress = 0.4f, remainingMinutes = 60)
        stopped.tryEmit(first.id)
        settle()
        assertTrue(has(R.string.nixie_play_from_start))
        assertTrue("on '${focused()}'", focused() != play && focused().contains("E1"))
    }

    @Test
    fun `back from the player a film's page is on Play, and on Resume once the stop is read`() {
        show(filmId)
        assertEquals(play, focused())
        openAndComeBack()
        assertEquals("back at once", play, focused())
        openAndComeBack()
        stopPartWay()
        assertEquals(resume, focused())
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Play from the start
        openAndComeBack()
        assertEquals(resume, focused())
    }

    @Test
    fun `a person who moved after Back is not pulled to the next episode's Play`() {
        var first = episodes[0]
        val model = showFirstEpisode { first }
        openAndComeBack()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        val mark = focused()
        first = first.copy(played = true)
        stopped.tryEmit(first.id)
        settle()
        assertEquals(episodes[1].id, model.state.value.item?.id)
        assertEquals("not pulled back", mark, focused())
    }

    @Test
    fun `played to the end the next episode's Play has the focus`() {
        var first = episodes[0]
        val model = showFirstEpisode { first }
        openAndComeBack {
            first = first.copy(played = true)
            stopped.tryEmit(first.id)
            settle()
        }
        assertEquals(episodes[1].id, model.state.value.item?.id)
        assertTrue("on '${focused()}'", focused().contains("E2"))
    }

    @Test
    fun `back from the show or season, the link or button that opened it has the focus`() {
        show(episodes[0].id)
        press(KeyEvent.KEYCODE_DPAD_UP)
        val season = focused()
        openAndComeBack()
        assertEquals(season, focused())
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        val link = focused()
        openAndComeBack()
        assertEquals(link, focused())
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        repeat(3) { press(KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals(app.getString(R.string.nixie_go_to_show), focused())
        openAndComeBack()
        assertEquals(app.getString(R.string.nixie_go_to_show), focused())
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("Up from the buttons is still the trail", season, focused())
    }

    @Test
    fun `a season picked twice whose episodes are refused never lists the other season's`() {
        next = episodes[0]
        val model = show(showId)
        assertEquals(episodes, model.state.value.episodes)
        val answer = CompletableDeferred<Unit>()
        coEvery { repository.episodes(showId, season2.id) } coAnswers {
            answer.await()
            throw IOException("away")
        }
        model.selectSeason(season2)
        settle(200)
        model.selectSeason(season2) // before the first one is answered
        settle(200)
        answer.complete(Unit)
        settle()
        assertEquals(season2.id, model.state.value.season?.id)
        assertTrue(model.state.value.episodes.isEmpty())
        assertTrue(has(R.string.nixie_episodes_unread))
    }

    @Test
    fun `a refused season list says so, with no Play when nothing can play, and Try again shows the seasons`() {
        away += listOf("seasons", "next")
        show(showId)
        assertTrue(has(R.string.nixie_seasons_unread))
        assertFalse(has(play))
        assertEquals(again, focused())

        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("still refused", has(R.string.nixie_seasons_unread))
        assertEquals(again, focused())

        away.clear()
        next = episodes[0]
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        settle()
        assertFalse(has(R.string.nixie_seasons_unread))
        assertTrue(has(season1.name))
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("the focus is on Play", listOf<Any>(PlayerRoute(episodes[0].id.toString(), false)), opened)
    }

    @Test
    fun `with the next episode known, Play keeps the focus and works though the seasons were refused`() {
        away += "seasons"
        next = episodes[1]
        show(showId)
        assertTrue(has(R.string.nixie_seasons_unread))
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf<Any>(PlayerRoute(episodes[1].id.toString(), false)), opened)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(again, focused())
    }

    @Test
    fun `a season whose episodes were refused says so, and a later failure keeps those listed`() {
        away += "episodes"
        next = episodes[0]
        val model = show(showId)
        assertTrue(has(R.string.nixie_episodes_unread))
        away.clear()
        model.nixieReadAgain()
        settle()
        assertFalse(has(R.string.nixie_episodes_unread))
        assertEquals(episodes, model.state.value.episodes)
        away += "episodes"
        model.selectSeason(season1)
        settle()
        assertEquals(episodes, model.state.value.episodes)
        assertFalse(has(R.string.nixie_episodes_unread))
    }

    @Test
    fun `a page that couldn't be loaded has Try again and no Play`() {
        away += "details"
        show(filmId)
        assertTrue(has(R.string.detail_error))
        assertFalse(has(play))
        assertEquals(again, focused())
        away.clear()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        settle()
        assertTrue(has(play))
        assertFalse(has(R.string.detail_error))
    }

    @Test
    fun `another episode that couldn't be loaded doesn't leave the last one's Play`() {
        val model = show(episodes[0].id)
        away += "d${episodes[1]}"
        model.showEpisode(episodes[1])
        settle()
        assertTrue(has(R.string.detail_error))
        assertEquals(again, focused())
        val answer = CompletableDeferred<Unit>()
        coEvery { repository.details(episodes[1].id) } coAnswers {
            answer.await()
            page(episodes[1])
        }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertFalse("not the last one's page while it is read", has(play))
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("nothing plays", emptyList<Any>(), opened)
        answer.complete(Unit)
        settle(1_200)
        assertEquals(episodes[1].id, model.state.value.item?.id)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf<Any>(PlayerRoute(episodes[1].id.toString(), false)), opened)
    }

    private object Dpad : InputModeManager {
        override val inputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode) = true
    }
}
