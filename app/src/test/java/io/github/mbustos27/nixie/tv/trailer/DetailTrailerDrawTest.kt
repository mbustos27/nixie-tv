// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.trailer

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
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
import io.github.glacier_jellyfin.androidtv.player.VersionChooser
import io.github.glacier_jellyfin.androidtv.trailer.makeYouTubePlayerAhead
import io.github.mbustos27.nixie.tv.data.WatchedServer
import io.github.mbustos27.nixie.tv.data.trailers.TmdbTitle
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * tv103 review: the privacy rule on the real page. A film the server lists no trailer for, with a TMDB id, opens on the
 * real DetailScreen and DetailViewModel (its own warm-up path included): Trailer shows, and drawing the page, waiting on
 * it and moving over its buttons asks TMDB nothing and makes no YouTube player ahead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class DetailTrailerDrawTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication()
    private val movieId = UUID.nameUUIDFromBytes("tmdb-only".toByteArray())
    private val saved = TmdbTrailers.lookup
    private var asked = 0
    private var warmed = 0

    @After
    fun tearDown() {
        TmdbTrailers.lookup = saved
        TrailerWarmup.make = ::makeYouTubePlayerAhead
        TrailerHandOver.clear()
    }

    private val details = ItemDetails(
        item = MediaItem(
            id = movieId, kind = ItemKind.Movie, title = "A Field Guide to Rivers", sortName = null, year = 1986,
            communityRating = null, officialRating = null, runtimeMinutes = 90, runtimeMs = 5_400_000,
            genres = emptyList(), overview = "A quiet life turns into a race against time.", parentTitle = null,
            seriesId = null, seasonNumber = null, episodeNumber = null, progress = null, remainingMinutes = null,
            unwatchedCount = null, isFavorite = false, played = false, childCount = null, quality = null,
            posterUrl = null, thumbUrl = null, backdropUrl = null,
        ),
        cast = emptyList(),
        tracks = null,
        trailers = Trailers(localCount = 0, youTube = emptyList(), nixieTmdb = TmdbTitle(TmdbTitle.Kind.Movie, 603)),
        seriesId = null,
        seasonId = null,
        premiereDate = null,
        seasonCount = null,
        episodeCount = null,
    )

    private fun model(): DetailViewModel {
        val repository = mockk<DetailRepository>(relaxed = true)
        coEvery { repository.details(movieId) } returns details
        coEvery { repository.similar(movieId) } returns emptyList()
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
        return DetailViewModel(
            SavedStateHandle(mapOf("itemId" to movieId.toString())),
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
    }

    @Test
    fun `drawing a TMDB-only title's page asks TMDB nothing and loads no YouTube player`() {
        TmdbTrailers.lookup = TmdbTrailerLookup(
            TOKEN,
            fetch = { _, _ ->
                asked++
                TmdbAnswer.Unknown
            },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
        TrailerWarmup.make = { context, listener ->
            warmed++
            makeYouTubePlayerAhead(context, listener)
        }
        val model = model()
        // The page's motion never rests: the clock moves by hand, as in TrailerStartTest.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme { DetailScreen(onNavigate = {}, onBack = {}, viewModel = model) }
            }
        }
        settle(1_000)
        val trailer = app.getString(R.string.detail_trailer)
        assertTrue("the page shows Trailer", compose.onAllNodesWithText(trailer).fetchSemanticsNodes().isNotEmpty())

        // A while on the page, then over its buttons (Trailer taking the focus warms only the server's YouTube trailers).
        settle(5_000)
        repeat(4) {
            compose.activity.dispatchKeyEvent(key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
            settle(300)
        }

        assertEquals("TMDB asked while the page was drawn", 0, asked)
        assertEquals("a YouTube player made ahead for a title with no YouTube trailer", 0, warmed)
        assertFalse(TrailerWarmup.ready)
    }

    @Test
    fun `without a token the same page shows no Trailer`() {
        TmdbTrailers.lookup = TmdbTrailerLookup("", fetch = { _, _ -> error("no token, no request") })
        val model = model()
        // The page's motion never rests: the clock moves by hand, as in TrailerStartTest.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme { DetailScreen(onNavigate = {}, onBack = {}, viewModel = model) }
            }
        }
        settle(1_000)
        val trailer = app.getString(R.string.detail_trailer)
        assertTrue(compose.onAllNodesWithText(trailer).fetchSemanticsNodes().isEmpty())
    }

    private fun settle(ms: Long) {
        repeat((ms / 100).toInt().coerceAtLeast(1)) {
            compose.mainClock.advanceTimeBy(100)
            compose.waitForIdle()
        }
    }

    private fun key(code: Int) = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }

    private companion object {
        /** Shaped like a TMDB API Read Access Token; not a real one. */
        const val TOKEN = "eyJhbGciOiJIUzI1NiJ9.eyJ0ZXN0Ijp0cnVlfQ.c2lnbmF0dXJlLW5vdC1yZWFs"
    }
}
