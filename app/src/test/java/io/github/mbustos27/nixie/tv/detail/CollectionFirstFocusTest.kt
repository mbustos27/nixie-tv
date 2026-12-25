// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.MusicRepository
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
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.mbustos27.nixie.tv.data.WatchedServer
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.4.2, the first-focus rule on a collection's page (Glacier's DetailScreen and DetailViewModel, the server
 * faked): no page opens on a control that changes something. A collection with nothing to play opened on Favorite,
 * and so did any collection while its titles were still loading. Now the first title's card takes the first focus
 * once the titles are in, Play takes it when there is something to play, and nothing has it before. On the emulator
 * the same is held by FirstFocusGate; this is the case the gate's library has no collection for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class CollectionFirstFocusTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication()
    private val collectionId = UUID(7, 0)

    @After
    fun tearDown() = unmockkAll()

    private fun item(
        id: UUID,
        kind: ItemKind,
        title: String,
    ) = MediaItem(
        id = id, kind = kind, title = title, sortName = null, year = null,
        communityRating = null, officialRating = null, runtimeMinutes = 90, genres = emptyList(), overview = null,
        parentTitle = null, seasonNumber = null, episodeNumber = null,
        progress = null, remainingMinutes = null, unwatchedCount = null, isFavorite = false, played = false,
        childCount = null, quality = null, posterUrl = null, thumbUrl = null, backdropUrl = null,
    )

    /** The collection's page; its titles come when [titles] does. */
    private fun show(titles: CompletableDeferred<List<MediaItem>>) {
        val repository = mockk<DetailRepository>(relaxed = true)
        coEvery { repository.details(collectionId) } returns ItemDetails(
            item = item(collectionId, ItemKind.Collection, "The Harbor Collection"),
            cast = emptyList(), tracks = null, trailers = Trailers(localCount = 0, youTube = emptyList()),
            seriesId = null, seasonId = null, premiereDate = null, seasonCount = null, episodeCount = null,
        )
        coEvery { repository.collectionItems(collectionId) } coAnswers { titles.await() }
        coEvery { repository.similar(any()) } returns emptyList()
        every { repository.playedChanged } returns MutableSharedFlow()
        every { repository.favoriteChanged } returns MutableSharedFlow()
        val playback = mockk<PlaybackRepository>(relaxed = true)
        every { playback.stopped } returns MutableSharedFlow()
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
        val route = DetailRoute(collectionId.toString())
        val model = DetailViewModel(
            SavedStateHandle(
                mapOf(
                    "itemId" to route.itemId,
                    "themeArea" to route.themeArea,
                    "seasonId" to route.seasonId,
                    "nixieSeason" to route.nixieSeason,
                    "nixieEpisodeId" to route.nixieEpisodeId,
                ),
            ),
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
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme { DetailScreen(onNavigate = {}, onBack = {}, viewModel = model) }
            }
        }
        settle()
    }

    private fun settle() {
        repeat(20) {
            compose.mainClock.advanceTimeBy(100)
            compose.waitForIdle()
            Thread.sleep(5) // what comes back from Dispatchers.IO
        }
    }

    /** What has the focus: a button's spoken name, or a card's words. None: an empty list. */
    private fun focused(): List<String> = compose.onAllNodes(isFocused()).fetchSemanticsNodes().map { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
    }

    private val favorite get() = app.getString(R.string.action_favorite)

    @Test
    fun `a collection with nothing to play opens on its first title's card, and on nothing before the titles come`() {
        val titles = CompletableDeferred<List<MediaItem>>()
        show(titles)
        assertEquals("while the titles load nothing has the focus (it was Favorite)", emptyList<String>(), focused())

        // Two people: nothing to play, and no music.
        titles.complete(
            listOf(item(UUID(7, 1), ItemKind.Person, "Ada Finch"), item(UUID(7, 2), ItemKind.Person, "Milo Brandt")),
        )
        settle()
        val has = focused()
        assertTrue("the focus is on $has, not on the first title's card", has.size == 1 && "Ada Finch" in has.single())
        assertTrue("the page opened on Favorite", has.none { it == favorite })
    }

    @Test
    fun `a collection with a film to play opens on Play`() {
        val titles = CompletableDeferred<List<MediaItem>>()
        show(titles)
        titles.complete(listOf(item(UUID(7, 3), ItemKind.Movie, "Salt Flats")))
        settle()
        val has = focused()
        assertTrue("the focus is on $has, not on Play", has.size == 1 && "Salt Flats" in has.single())
        assertEquals(app.getString(R.string.collection_play, "Salt Flats"), has.single())
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }
}
