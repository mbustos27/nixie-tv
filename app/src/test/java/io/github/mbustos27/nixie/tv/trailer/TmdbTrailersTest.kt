// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.trailer

import android.app.Application
import io.github.glacier_jellyfin.androidtv.core.data.media.YouTubeTrailer
import io.github.mbustos27.nixie.tv.data.trailers.TmdbTitle
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** tv103: which of TMDB's videos Nixie plays, and how the lookup asks, keeps and fails (Robolectric for the log). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TmdbTrailersTest {

    private fun video(
        key: String,
        type: String = "Trailer",
        language: String? = "en",
        official: Boolean = true,
        published: String = "2024-01-01T00:00:00.000Z",
        site: String = "YouTube",
    ) = TmdbVideo(language, key, "Video $key", site, type, official, published)

    private fun keys(found: List<YouTubeTrailer>) = found.map { it.videoId }

    @Test
    fun `YouTube trailers only, newest first, at most three`() {
        val videos = listOf(
            video("clip0000001", type = "Clip"),
            video("featurette1", type = "Featurette"),
            video("trailer0001", published = "2019-06-28T00:00:00.000Z"),
            video("trailer0002", published = "2024-09-17T00:00:00.000Z"),
            video("trailer0003", published = "2021-05-26T00:00:00.000Z"),
            video("trailer0004", published = "2016-01-01T00:00:00.000Z"),
            video("vimeo123", site = "Vimeo"),
            video("teaser00001", type = "Teaser", published = "2026-01-01T00:00:00.000Z"),
        )
        assertEquals(listOf("trailer0002", "trailer0003", "trailer0001"), keys(TmdbTrailerPick.pick(videos, "en")))
    }

    @Test
    fun `a teaser only when there is no trailer`() {
        val videos = listOf(video("teaser00001", type = "Teaser"), video("clip0000001", type = "Clip"))
        assertEquals(listOf("teaser00001"), keys(TmdbTrailerPick.pick(videos, "en")))
        assertTrue(TmdbTrailerPick.pick(listOf(video("clip0000001", type = "Clip")), "en").isEmpty())
    }

    @Test
    fun `the app's language first, then English, then the title's own or none, official first within each`() {
        val videos = listOf(
            video("enofficial1", language = "en", official = true, published = "2026-01-01T00:00:00.000Z"),
            video("esfanmade01", language = "es", official = false),
            video("esofficial1", language = "es", official = true, published = "2020-01-01T00:00:00.000Z"),
            video("enfanmade01", language = "en", official = false, published = "2026-02-01T00:00:00.000Z"),
            video("jaofficial1", language = "ja", official = true, published = "2026-03-01T00:00:00.000Z"),
            video("nolanguage1", language = null, official = true, published = "2026-04-01T00:00:00.000Z"),
        )
        assertEquals(listOf("esofficial1", "esfanmade01", "enofficial1"), keys(TmdbTrailerPick.pick(videos, "es")))
        assertEquals(listOf("enofficial1", "enfanmade01", "nolanguage1"), keys(TmdbTrailerPick.pick(videos, "en")))
        // An anime with only Japanese trailers on TMDB: found.
        val japanese = videos.filter { it.language == "ja" }
        assertEquals(listOf("jaofficial1"), keys(TmdbTrailerPick.pick(japanese, "en")))
    }

    @Test
    fun `a key that is no YouTube id never reaches the player page, and each video comes once`() {
        val videos = listOf(video("not a key\"'<>"), video("trailer0001"), video("trailer0001"))
        assertEquals(listOf("trailer0001"), keys(TmdbTrailerPick.pick(videos, "en")))
    }

    @Test
    fun `TMDB's answer is read with what Nixie does not use ignored`() {
        val text = """
            {"id": 603, "results": [
              {"iso_639_1": "en", "iso_3166_1": "US", "name": "Official Trailer", "key": "trailer0001",
               "site": "YouTube", "size": 1080, "type": "Trailer", "official": true,
               "published_at": "2024-09-17T16:00:00.000Z", "id": "66e9"}
            ]}
        """.trimIndent()
        val found = TmdbTrailerPick.pick(TmdbTrailerPick.parse(text), "en")
        assertEquals(listOf(YouTubeTrailer("trailer0001", "Official Trailer")), found)
    }

    @Test
    fun `the languages TMDB is asked in`() {
        assertEquals("he", TmdbTrailerPick.language("iw"))
        assertEquals("id", TmdbTrailerPick.language("in"))
        assertEquals("de", TmdbTrailerPick.language("DE"))
        assertEquals("en", TmdbTrailerPick.language(""))
        assertEquals("en", TmdbTrailerPick.language("fil"))
        // A track's ISO 639-2 language, bibliographic or terminology, as ISO 639-1; unknown ones dropped.
        assertEquals("ja", TmdbTrailerPick.iso1("jpn"))
        assertEquals("de", TmdbTrailerPick.iso1("ger"))
        assertEquals("de", TmdbTrailerPick.iso1("deu"))
        assertEquals("fr", TmdbTrailerPick.iso1("fre"))
        assertEquals("ko", TmdbTrailerPick.iso1("ko"))
        assertEquals(null, TmdbTrailerPick.iso1("und"))
        assertEquals(null, TmdbTrailerPick.iso1(null))
    }

    @Test
    fun `the address asks the app's language, English, the title's own languages and none, and nothing else`() {
        assertEquals(
            "https://api.themoviedb.org/3/movie/603/videos?language=es&include_video_language=es,en,null",
            TmdbTrailerPick.url(TmdbTitle(TmdbTitle.Kind.Movie, 603), "es"),
        )
        assertEquals(
            "https://api.themoviedb.org/3/tv/120089/videos?language=en&include_video_language=en,ja,null",
            TmdbTrailerPick.url(TmdbTitle(TmdbTitle.Kind.Tv, 120089), "en", listOf("ja")),
        )
    }

    // ---- The lookup ----

    private val matrix = TmdbTitle(TmdbTitle.Kind.Movie, 603)
    private var now = 0L
    private val asked = mutableListOf<String>()
    private var answer: suspend () -> TmdbAnswer = { TmdbAnswer.Body("""{"results": [$TRAILER_JSON]}""") }

    private fun lookup(token: String = TOKEN) = TmdbTrailerLookup(
        token,
        fetch = { url, sent ->
            assertEquals("the token goes as the bearer, never in the address", TOKEN, sent)
            assertFalse(TOKEN in url)
            asked += url
            answer()
        },
        clock = { now },
        scope = CoroutineScope(Dispatchers.Unconfined),
    )

    @Test
    fun `without a token TMDB is never asked`() = runBlocking {
        listOf("", "  ", "an-api-key-not-a-token-0123456789").forEach { token ->
            val lookup = lookup(token)
            assertFalse(lookup.enabled)
            assertFalse(lookup.available)
            assertEquals(TmdbLookup.None, lookup.find(matrix, "en"))
        }
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `an answer is kept per title and languages for a day`() = runBlocking {
        val lookup = lookup()
        val first = lookup.find(matrix, "en")
        assertEquals(TmdbLookup.Found(listOf(YouTubeTrailer("trailer0001", "Official Trailer"))), first)
        now += TmdbTrailerLookup.KEEP_MS - 1
        assertEquals(first, lookup.find(matrix, "en"))
        assertEquals("asked once", 1, asked.size)

        lookup.find(matrix, "de")
        lookup.find(TmdbTitle(TmdbTitle.Kind.Tv, 603), "en")
        lookup.find(matrix, "en", listOf("jpn"))
        assertEquals("another language or a show with the same number is its own question", 4, asked.size)
        assertTrue(asked.last().endsWith("include_video_language=en,ja,null"))

        now += 1
        lookup.find(matrix, "en")
        assertEquals("asked again after a day", 5, asked.size)
    }

    @Test
    fun `none and a title TMDB doesn't know are kept too, so the next press answers at once`() = runBlocking {
        val lookup = lookup()
        answer = { TmdbAnswer.Body("""{"results": []}""") }
        assertEquals(TmdbLookup.None, lookup.find(matrix, "en"))
        answer = { TmdbAnswer.Unknown }
        assertEquals(TmdbLookup.None, lookup.find(TmdbTitle(TmdbTitle.Kind.Movie, 1), "en"))
        lookup.find(matrix, "en")
        lookup.find(TmdbTitle(TmdbTitle.Kind.Movie, 1), "en")
        assertEquals(2, asked.size)
    }

    @Test
    fun `no answer is not kept, so the next press asks again`() = runBlocking {
        val lookup = lookup()
        ShadowLog.clear()
        answer = { throw IOException("TMDB unreachable at https://api.themoviedb.org/3/movie/603/videos") }
        assertEquals(TmdbLookup.Failed, lookup.find(matrix, "en"))
        val logged = ShadowLog.getLogsForTag("Trailer").map { it.msg }
        assertEquals(listOf("Looking up a trailer on TMDB failed: IOException"), logged)
        answer = { TmdbAnswer.Body("not json") }
        assertEquals(TmdbLookup.Failed, lookup.find(matrix, "en"))
        answer = { TmdbAnswer.Error(502) }
        assertEquals(TmdbLookup.Failed, lookup.find(matrix, "en"))
        answer = { TmdbAnswer.Body("""{"results": [$TRAILER_JSON]}""") }
        assertTrue(lookup.find(matrix, "en") is TmdbLookup.Found)
        assertEquals(4, asked.size)
    }

    @Test
    fun `a refused key turns the lookup off for the run, and the TMDB-only button with it`() = runBlocking {
        val lookup = lookup()
        assertTrue(lookup.available)
        answer = { TmdbAnswer.Refused }
        assertEquals(TmdbLookup.Unavailable, lookup.find(matrix, "en"))
        assertFalse(lookup.available)
        assertTrue("still a build with a token", lookup.enabled)
        // Another title, another press: TMDB isn't asked again with a key it refused.
        assertEquals(TmdbLookup.Unavailable, lookup.find(TmdbTitle(TmdbTitle.Kind.Tv, 6357), "en"))
        assertEquals(1, asked.size)
    }

    @Test
    fun `a busy TMDB is left alone for its Retry-After`() = runBlocking {
        val lookup = lookup()
        answer = { TmdbAnswer.Busy(retryAfterMs = 30_000) }
        assertEquals(TmdbLookup.Failed, lookup.find(matrix, "en"))
        now += 29_999
        assertEquals(TmdbLookup.Failed, lookup.find(TmdbTitle(TmdbTitle.Kind.Tv, 6357), "en"))
        assertEquals("nothing asked while TMDB said to wait", 1, asked.size)
        now += 1
        answer = { TmdbAnswer.Body("""{"results": [$TRAILER_JSON]}""") }
        assertTrue(lookup.find(matrix, "en") is TmdbLookup.Found)
        assertEquals(2, asked.size)
        assertEquals(60_000L, TmdbHttp.retryAfterMs(null))
        assertEquals(5_000L, TmdbHttp.retryAfterMs("5"))
        assertEquals(60_000L, TmdbHttp.retryAfterMs("Wed, 21 Oct 2026 07:28:00 GMT"))
    }

    @Test
    fun `presses for the same title while TMDB answers share one request`() = runBlocking {
        val gate = CompletableDeferred<TmdbAnswer>()
        answer = { gate.await() }
        val lookup = lookup()
        val first = async(Dispatchers.Unconfined) { lookup.find(matrix, "en") }
        val second = async(Dispatchers.Unconfined) { lookup.find(matrix, "en") }
        gate.complete(TmdbAnswer.Body("""{"results": [$TRAILER_JSON]}"""))
        assertTrue(first.await() is TmdbLookup.Found)
        assertTrue(second.await() is TmdbLookup.Found)
        assertEquals(1, asked.size)
    }

    @Test
    fun `Back while TMDB answers cancels the request, and nothing is kept or failed`() = runBlocking {
        var requestCancelled = false
        answer = {
            try {
                awaitCancellation()
            } catch (e: CancellationException) {
                requestCancelled = true
                throw e
            }
        }
        val lookup = lookup()
        val press = async(Dispatchers.Unconfined) { lookup.find(matrix, "en") }
        press.cancel()
        yield()
        assertTrue("the press ended in a cancellation, not an answer", press.isCancelled)
        assertTrue("the request itself was cancelled", requestCancelled)

        // The next press asks again: nothing was kept from the cancelled one.
        answer = { TmdbAnswer.Body("""{"results": [$TRAILER_JSON]}""") }
        assertTrue(lookup.find(matrix, "en") is TmdbLookup.Found)
        assertEquals(2, asked.size)
    }

    private companion object {
        /** Shaped like a TMDB API Read Access Token; not a real one. */
        const val TOKEN = "eyJhbGciOiJIUzI1NiJ9.eyJ0ZXN0Ijp0cnVlfQ.c2lnbmF0dXJlLW5vdC1yZWFs"

        const val TRAILER_JSON = """{"iso_639_1": "en", "name": "Official Trailer", "key": "trailer0001",
            "site": "YouTube", "type": "Trailer", "official": true, "published_at": "2024-09-17T16:00:00.000Z"}"""
    }
}
