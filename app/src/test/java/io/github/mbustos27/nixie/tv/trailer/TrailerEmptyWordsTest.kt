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
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.SeerrRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailers
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.music.MusicController
import io.github.glacier_jellyfin.androidtv.trailer.TrailerScreen
import io.github.glacier_jellyfin.androidtv.trailer.TrailerViewModel
import io.github.mbustos27.nixie.tv.data.trailers.TmdbTitle
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * tv103 review: what the trailer screen says when nothing plays, on the real TrailerScreen: TMDB had none, TMDB didn't
 * answer, TMDB refused Nixie's key, or nothing was asked; and the server's own trailer that couldn't be loaded is never
 * called "no trailer". Only a passing failure says to try again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TrailerEmptyWordsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication()
    private val movieId = UUID.nameUUIDFromBytes("movie".toByteArray())
    private val saved = TmdbTrailers.lookup

    @After
    fun tearDown() {
        TmdbTrailers.lookup = saved
        TrailerHandOver.clear()
    }

    private fun lookupAnswering(answer: TmdbAnswer?) {
        TmdbTrailers.lookup = TmdbTrailerLookup(
            if (answer == null) "" else TOKEN,
            fetch = { _, _ -> answer ?: error("TMDB asked without a token") },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
    }

    /** Opens the trailer screen for a film the server lists [localCount] trailer files for (that fail to load). */
    private fun open(localCount: Int = 0): List<String> {
        val repository = mockk<DetailRepository>()
        coEvery { repository.details(movieId) } returns details(localCount)
        coEvery { repository.localTrailers(movieId) } throws IOException("the server dropped the connection")
        val settings = mockk<SettingsRepository>()
        every { settings.settings } returns MutableStateFlow(ProfileSettings())
        val model = TrailerViewModel(
            SavedStateHandle(mapOf("itemId" to movieId.toString())),
            app,
            repository,
            mockk<PlaybackRepository>(),
            settings,
            mockk<MusicController>(relaxed = true),
            mockk<SeerrRepository>(),
        )
        // The loader and the page's motion never rest: the clock moves by hand, as in TrailerStartTest.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme { TrailerScreen(onNavigate = {}, onBack = {}, viewModel = model) }
            }
        }
        repeat(5) {
            compose.mainClock.advanceTimeBy(200)
            compose.waitForIdle()
        }
        return ALL_WORDS.filter { compose.onAllNodesWithText(app.getString(it)).fetchSemanticsNodes().isNotEmpty() }
            .map(app::getString)
    }

    private fun details(localCount: Int) = ItemDetails(
        item = MediaItem(
            id = movieId, kind = ItemKind.Movie, title = "The Matrix", sortName = null, year = 1999,
            communityRating = null, officialRating = null, runtimeMinutes = 136, runtimeMs = 8_160_000,
            genres = emptyList(), overview = null, parentTitle = null, seriesId = null, seasonNumber = null,
            episodeNumber = null, progress = null, remainingMinutes = null, unwatchedCount = null,
            isFavorite = false, played = false, childCount = null, quality = null, posterUrl = null,
            thumbUrl = null, backdropUrl = null,
        ),
        cast = emptyList(),
        tracks = null,
        trailers = Trailers(localCount, youTube = emptyList(), nixieTmdb = TmdbTitle(TmdbTitle.Kind.Movie, 603)),
        seriesId = null,
        seasonId = null,
        premiereDate = null,
        seasonCount = null,
        episodeCount = null,
    )

    private fun words(vararg ids: Int) = ids.map(app::getString)

    @Test
    fun `TMDB has none`() {
        lookupAnswering(TmdbAnswer.Body("""{"results": []}"""))
        assertEquals(words(R.string.nixie_trailer_none_found, R.string.nixie_trailer_none_found_body), open())
    }

    @Test
    fun `TMDB didn't answer, which may pass`() {
        lookupAnswering(TmdbAnswer.Error(503))
        assertEquals(words(R.string.nixie_trailer_tmdb_failed, R.string.nixie_trailer_tmdb_failed_body), open())
    }

    @Test
    fun `TMDB refused Nixie's key, and nobody is told to try again`() {
        lookupAnswering(TmdbAnswer.Refused)
        val shown = open()
        assertEquals(
            words(R.string.nixie_trailer_tmdb_unavailable, R.string.nixie_trailer_tmdb_unavailable_body),
            shown,
        )
        assertTrue(shown.none { "try again" in it.lowercase() })
    }

    @Test
    fun `nothing asked, nothing listed`() {
        lookupAnswering(null)
        assertEquals(words(R.string.trailer_none, R.string.trailer_none_body), open())
    }

    @Test
    fun `the server's trailer couldn't be loaded, never called no trailer`() {
        lookupAnswering(null)
        assertEquals(words(R.string.nixie_trailer_server_failed, R.string.nixie_trailer_server_failed_body), open(1))
    }

    @Test
    fun `the server's trailer couldn't be loaded and TMDB has none`() {
        lookupAnswering(TmdbAnswer.Unknown)
        assertEquals(words(R.string.nixie_trailer_none_found, R.string.nixie_trailer_server_failed_none_body), open(1))
    }

    @Test
    fun `every case's words`() {
        fun of(failed: Boolean, tmdb: TmdbLookup?) = TrailerWords.empty(failed, tmdb).let { it.heading to it.line }
        assertEquals(R.string.trailer_none to R.string.trailer_none_body, of(false, null))
        assertEquals(R.string.nixie_trailer_server_failed to R.string.nixie_trailer_server_failed_body, of(true, null))
        assertEquals(
            R.string.nixie_trailer_none_found to R.string.nixie_trailer_none_found_body,
            of(false, TmdbLookup.None),
        )
        assertEquals(
            R.string.nixie_trailer_tmdb_failed to R.string.nixie_trailer_server_failed_tmdb_failed_body,
            of(true, TmdbLookup.Failed),
        )
        assertEquals(
            R.string.nixie_trailer_tmdb_unavailable to R.string.nixie_trailer_server_failed_unavailable_body,
            of(true, TmdbLookup.Unavailable),
        )
        // A refused key never says to try again, in any language.
        listOf(R.string.nixie_trailer_tmdb_unavailable_body, R.string.nixie_trailer_server_failed_unavailable_body)
            .forEach { assertTrue(app.getString(it), "again" !in app.getString(it)) }
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }

    private companion object {
        /** Shaped like a TMDB API Read Access Token; not a real one. */
        const val TOKEN = "eyJhbGciOiJIUzI1NiJ9.eyJ0ZXN0Ijp0cnVlfQ.c2lnbmF0dXJlLW5vdC1yZWFs"

        /** Every heading and line the empty screen may show, in the order a heading comes before its line. */
        val ALL_WORDS = listOf(
            R.string.trailer_none,
            R.string.nixie_trailer_none_found,
            R.string.nixie_trailer_tmdb_failed,
            R.string.nixie_trailer_tmdb_unavailable,
            R.string.nixie_trailer_server_failed,
            R.string.trailer_none_body,
            R.string.nixie_trailer_none_found_body,
            R.string.nixie_trailer_tmdb_failed_body,
            R.string.nixie_trailer_tmdb_unavailable_body,
            R.string.nixie_trailer_server_failed_body,
            R.string.nixie_trailer_server_failed_none_body,
            R.string.nixie_trailer_server_failed_tmdb_failed_body,
            R.string.nixie_trailer_server_failed_unavailable_body,
        )
    }
}
