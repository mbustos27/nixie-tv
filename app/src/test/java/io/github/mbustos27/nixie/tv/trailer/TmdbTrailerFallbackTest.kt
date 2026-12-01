// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.trailer

import android.app.Application
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.SeerrRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.Track
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackChoices
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailers
import io.github.glacier_jellyfin.androidtv.core.data.media.YouTubeTrailer
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.music.MusicController
import io.github.glacier_jellyfin.androidtv.trailer.TrailerViewModel
import io.github.mbustos27.nixie.tv.data.trailers.TmdbTitle
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * tv103 (the owner: "did tv lose trailers?"): when the server lists no trailer, Trailer asks TMDB, on the press only.
 * The real TrailerViewModel with a fake TMDB behind the app's lookup: the server's trailers stay first, a film or show
 * with a TMDB id shows Trailer, "No trailer found" is honest, and a build without a token behaves as before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TmdbTrailerFallbackTest {

    private val app = RuntimeEnvironment.getApplication()
    private val movieId = UUID.nameUUIDFromBytes("movie".toByteArray())
    private val matrix = TmdbTitle(TmdbTitle.Kind.Movie, 603)
    private var asked = 0
    private var answer: String? = """{"results": [{"iso_639_1": "en", "name": "Official Trailer", "key": "trailer0001",
        "site": "YouTube", "type": "Trailer", "official": true, "published_at": "2024-09-17T16:00:00.000Z"}]}"""
    private val saved = TmdbTrailers.lookup

    @Before
    fun setUp() {
        TrailerHandOver.clear()
        useToken(TOKEN)
    }

    @After
    fun tearDown() {
        TmdbTrailers.lookup = saved
        TrailerHandOver.clear()
    }

    /** A refusal of Nixie's key instead of an answer. */
    private var refuse = false

    private fun useToken(token: String) {
        TmdbTrailers.lookup = TmdbTrailerLookup(
            token,
            fetch = { _, _ ->
                asked++
                if (refuse) TmdbAnswer.Refused else answer?.let(TmdbAnswer::Body) ?: TmdbAnswer.Unknown
            },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
    }

    private fun details(trailers: Trailers) = ItemDetails(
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
        trailers = trailers,
        seriesId = null,
        seasonId = null,
        premiereDate = null,
        seasonCount = null,
        episodeCount = null,
    )

    private fun open(
        trailers: Trailers,
        repository: DetailRepository = mockk<DetailRepository>().also {
            coEvery { it.details(movieId) } returns details(trailers)
        },
        profile: ProfileSettings = ProfileSettings(),
    ): TrailerViewModel {
        val settings = mockk<SettingsRepository>()
        every { settings.settings } returns MutableStateFlow(profile)
        val model = TrailerViewModel(
            SavedStateHandle(mapOf("itemId" to movieId.toString())),
            app,
            repository,
            mockk<PlaybackRepository>(),
            settings,
            mockk<MusicController>(relaxed = true),
            mockk<SeerrRepository>(),
        )
        shadowOf(Looper.getMainLooper()).idle()
        return model
    }

    @Test
    fun `with no trailer on the server TMDB's trailer plays, credited to TMDB`() {
        val state = open(Trailers(localCount = 0, youTube = emptyList(), nixieTmdb = matrix)).state.value
        assertEquals(1, asked)
        assertEquals(listOf(YouTubeTrailer("trailer0001", "Official Trailer")), state.trailers)
        assertTrue(state.nixieTmdb is TmdbLookup.Found)
        assertFalse(state.empty)
    }

    @Test
    fun `the server's trailers stay first and TMDB is not asked`() {
        val server = YouTubeTrailer("server00001", "From the server")
        val state = open(Trailers(localCount = 0, youTube = listOf(server), nixieTmdb = matrix)).state.value
        assertEquals(0, asked)
        assertEquals(listOf(server), state.trailers)
        assertEquals(null, state.nixieTmdb)
    }

    @Test
    fun `when TMDB has none the screen says no trailer found`() {
        answer = """{"results": [{"iso_639_1": "en", "key": "clip0000001", "site": "YouTube", "type": "Clip"}]}"""
        val state = open(Trailers(localCount = 0, youTube = emptyList(), nixieTmdb = matrix)).state.value
        assertTrue(state.empty)
        assertEquals(TmdbLookup.None, state.nixieTmdb)
    }

    @Test
    fun `without a token the button and the screen are as before`() {
        useToken("")
        val trailers = Trailers(localCount = 0, youTube = emptyList(), nixieTmdb = matrix)
        assertFalse(TmdbTrailers.offers(details(trailers)))
        val state = open(trailers).state.value
        assertEquals(0, asked)
        assertTrue(state.empty)
        assertEquals(null, state.nixieTmdb)
    }

    @Test
    fun `Trailer shows for a film or show with a TMDB id, and drawing the page asks nobody`() {
        val tmdbOnly = details(Trailers(localCount = 0, youTube = emptyList(), nixieTmdb = matrix))
        assertTrue(TmdbTrailers.offers(tmdbOnly))
        assertFalse(TmdbTrailers.offers(details(Trailers(localCount = 0, youTube = emptyList()))))
        // The page makes no YouTube player ahead for it (that is for the server's own YouTube trailers) and asks TMDB
        // nothing: the lookup belongs to the press.
        assertFalse(makesTrailerAhead(tmdbOnly))
        assertEquals(0, asked)
    }

    @Test
    fun `a refused key hides the TMDB-only Trailer button for the run, the server's own stays`() {
        refuse = true
        val trailers = Trailers(localCount = 0, youTube = emptyList(), nixieTmdb = matrix)
        assertTrue(TmdbTrailers.offers(details(trailers)))
        val state = open(trailers).state.value
        assertEquals(TmdbLookup.Unavailable, state.nixieTmdb)
        assertFalse(TmdbTrailers.offers(details(trailers)))
        val server = Trailers(localCount = 0, youTube = listOf(YouTubeTrailer("server00001", null)), nixieTmdb = matrix)
        assertTrue(TmdbTrailers.offers(details(server)))
    }

    @Test
    fun `switched off in Settings, TMDB is neither offered nor asked`() {
        val trailers = Trailers(localCount = 0, youTube = emptyList(), nixieTmdb = matrix)
        assertFalse(TmdbTrailers.offers(details(trailers), switchedOn = false))
        val off = ProfileSettings().let { it.copy(nixiePlay = it.nixiePlay.copy(tmdbTrailers = false)) }
        val state = open(trailers, profile = off).state.value
        assertEquals(0, asked)
        assertTrue(state.empty)
        assertEquals(null, state.nixieTmdb)
        assertTrue("on by default (the owner: \"Keep it on\")", ProfileSettings().nixiePlay.tmdbTrailers)
    }

    @Test
    fun `the title's own audio language is asked for too`() {
        var url = ""
        TmdbTrailers.lookup = TmdbTrailerLookup(
            TOKEN,
            fetch = { address, _ ->
                url = address
                TmdbAnswer.Unknown
            },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
        val anime = details(Trailers(localCount = 0, youTube = emptyList(), nixieTmdb = matrix)).copy(
            tracks = TrackChoices(
                audio = listOf(Track(1, "jpn", "aac", 2), Track(2, "eng", "aac", 2)),
                subtitles = emptyList(),
                defaultAudio = 1,
                defaultSubtitle = null,
            ),
        )
        val repository = mockk<DetailRepository>()
        coEvery { repository.details(movieId) } returns anime
        open(anime.trailers, repository)
        assertTrue(url, url.endsWith("include_video_language=en,ja,null"))
    }

    private companion object {
        /** Shaped like a TMDB API Read Access Token; not a real one. */
        const val TOKEN = "eyJhbGciOiJIUzI1NiJ9.eyJ0ZXN0Ijp0cnVlfQ.c2lnbmF0dXJlLW5vdC1yZWFs"
    }
}
