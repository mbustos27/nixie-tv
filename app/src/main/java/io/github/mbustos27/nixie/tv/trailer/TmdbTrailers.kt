// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.trailer

import android.content.Context
import android.content.res.Resources
import android.os.SystemClock
import io.github.glacier_jellyfin.androidtv.BuildConfig
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.YouTubeTrailer
import io.github.glacier_jellyfin.androidtv.core.data.media.isYouTubeId
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.glacier_jellyfin.androidtv.settings.UiLocale
import io.github.mbustos27.nixie.tv.data.trailers.TmdbTitle
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Nixie (tv103): Nixie's own trailer lookup. A server lists trailers only from its own metadata (Silo from its own
 * catalog), so many titles come with none. When the server lists none (or its trailer file can't be loaded), the
 * Trailer button asks TMDB for the title's videos by its TMDB id, and plays the best YouTube trailer TMDB knows.
 *
 * Privacy (decided with the owner): TMDB is asked only when Trailer is pressed, never when a page is drawn, so TMDB
 * learns nothing about what is browsed (as TV-S9 keeps YouTube from learning anything before the press). What goes to
 * TMDB: the title's TMDB id, whether it is a film or a show, the languages asked for (the app's, English, and the
 * title's own audio languages), Nixie's token, and the TV's address. The answer is kept in memory for a day, per title
 * and languages. Only the release build carries a token (app/build.gradle.kts); without one nothing is ever asked, and
 * the Trailer button behaves as before. A token TMDB refuses turns the lookup off until Nixie starts again.
 */
object TmdbTrailers {
    /** The app's lookup, with the token the build took. Replaced by tests. */
    @Volatile
    var lookup: TmdbTrailerLookup = TmdbTrailerLookup(BuildConfig.NIXIE_TMDB_TOKEN)

    /**
     * Whether a title's page shows Trailer: a trailer the server lists, or a film or show TMDB may know, while the
     * lookup is available (a build with a token TMDB hasn't refused) and [switchedOn] (Settings › Playback, the
     * profile's `NixiePlaySettings.tmdbTrailers`, on by default).
     */
    fun offers(details: ItemDetails, switchedOn: Boolean = true): Boolean =
        details.trailers.any || (switchedOn && lookup.available && details.trailers.nixieTmdb != null)

    /** The language TMDB is asked in: the app's own (Settings › Account), else the device's; ISO 639-1. */
    fun language(context: Context): String {
        val locale = UiLocale.current(context)?.let(Locale::forLanguageTag)
            ?: Resources.getSystem().configuration.locales[0]
        return TmdbTrailerPick.language(locale.language)
    }

    /**
     * The title's own languages, for its trailers in them: its file's audio languages, first one first (Jellyfin keeps
     * no original language; a file's first audio track is usually the original). ISO 639-1; empty for a show.
     */
    fun ownLanguages(details: ItemDetails): List<String> = details.tracks?.audio.orEmpty()
        .mapNotNull { TmdbTrailerPick.iso1(it.language) }
        .distinct()
        .take(TmdbTrailerPick.OWN_LANGUAGES)
}

/** What TMDB said about a title's trailers. */
sealed interface TmdbLookup {
    /** YouTube trailers, best first. */
    data class Found(val trailers: List<YouTubeTrailer>) : TmdbLookup

    /** TMDB has no trailer or teaser on YouTube for the title, or doesn't know it. */
    data object None : TmdbLookup

    /**
     * TMDB couldn't be asked or didn't answer (no network, a timeout, TMDB busy): nothing is kept, the next press asks
     * again (after TMDB's Retry-After when it was busy).
     */
    data object Failed : TmdbLookup

    /** TMDB refused Nixie's key: lookups are off until Nixie starts again. */
    data object Unavailable : TmdbLookup
}

/** One of TMDB's videos for a title (`/movie/{id}/videos`, `/tv/{id}/videos`). */
@Serializable
internal data class TmdbVideo(
    @SerialName("iso_639_1") val language: String? = null,
    val key: String? = null,
    val name: String? = null,
    val site: String? = null,
    val type: String? = null,
    val official: Boolean = false,
    @SerialName("published_at") val publishedAt: String? = null,
)

@Serializable
private data class TmdbVideos(val results: List<TmdbVideo> = emptyList())

/** Which of TMDB's videos Nixie plays. Pure, for the tests. */
internal object TmdbTrailerPick {
    /** At most this many trailers from one lookup. */
    const val MOST = 3

    /** At most this many of the title's own languages are asked for. */
    const val OWN_LANGUAGES = 2

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): List<TmdbVideo> = json.decodeFromString<TmdbVideos>(text).results

    /**
     * YouTube only; a Trailer, or else a Teaser (never clips, featurettes or the like); in the app's [language] first,
     * then English, then the title's own languages or none; official ones first; then the newest. Each video once, at
     * most [MOST].
     */
    fun pick(videos: List<TmdbVideo>, language: String): List<YouTubeTrailer> {
        val youTube = videos.filter {
            it.site.equals("YouTube", ignoreCase = true) && it.key?.let(::isYouTubeId) == true
        }
        val trailers = youTube.filter { it.type.equals("Trailer", ignoreCase = true) }
        val chosen = trailers.ifEmpty { youTube.filter { it.type.equals("Teaser", ignoreCase = true) } }
        val lang = language.lowercase(Locale.ROOT)
        val order = compareBy<TmdbVideo>(
            {
                when (it.language?.lowercase(Locale.ROOT)) {
                    lang -> 0
                    "en" -> 1
                    else -> 2
                }
            },
            { if (it.official) 0 else 1 },
        ).thenByDescending { it.publishedAt.orEmpty() }
        return chosen.sortedWith(order)
            .distinctBy { it.key }
            .take(MOST)
            .map { YouTubeTrailer(checkNotNull(it.key), it.name?.trim()?.takeIf(String::isNotEmpty)) }
    }

    /** ISO 639-1 as TMDB writes it: Java's old codes made current, anything odd read as English. */
    fun language(code: String?): String {
        val lower = code.orEmpty().lowercase(Locale.ROOT)
        val current = when (lower) {
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            else -> lower
        }
        return current.takeIf { it.length == 2 && it.all(Char::isLetter) } ?: "en"
    }

    /** The bibliographic ISO 639-2 codes servers often use, where they differ from the terminology ones Java knows. */
    private val BIBLIOGRAPHIC = mapOf(
        "alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my", "chi" to "zh", "cze" to "cs", "dut" to "nl",
        "fre" to "fr", "geo" to "ka", "ger" to "de", "gre" to "el", "ice" to "is", "mac" to "mk", "mao" to "mi",
        "may" to "ms", "per" to "fa", "rum" to "ro", "slo" to "sk", "tib" to "bo", "wel" to "cy",
    )

    private val TERMINOLOGY: Map<String, String> by lazy {
        Locale.getISOLanguages().mapNotNull { two ->
            runCatching { Locale.forLanguageTag(two).isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() }?.to(two)
        }.toMap()
    }

    /** A track's language (ISO 639-2, or 639-1) as ISO 639-1; null when unknown ("und", "mul", "zxx", odd). */
    fun iso1(code: String?): String? {
        val lower = code?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty) ?: return null
        val two = when (lower.length) {
            2 -> lower
            3 -> BIBLIOGRAPHIC[lower] ?: TERMINOLOGY[lower]
            else -> null
        }
        return two?.takeIf { it.length == 2 && it.all(Char::isLetter) }?.let(::language)
    }

    /** The languages a lookup asks for, in order: the app's, English, the title's own; then "null" (no language). */
    fun languages(language: String, own: List<String>): List<String> =
        (listOf(language, "en") + own).distinct() + "null"

    /** The address of a title's videos in [language], English, the title's [own] languages and none. */
    fun url(
        title: TmdbTitle,
        language: String,
        own: List<String> = emptyList(),
    ): String = "$API/${title.kind.path}/${title.id}/videos?language=$language" +
        "&include_video_language=${languages(language, own).joinToString(",")}"

    const val API = "https://api.themoviedb.org/3"
}

/** What one request to TMDB got back. */
sealed interface TmdbAnswer {
    data class Body(val text: String) : TmdbAnswer

    /** 404: TMDB doesn't know the title. */
    data object Unknown : TmdbAnswer

    /** 401 or 403: TMDB refused Nixie's key. */
    data object Refused : TmdbAnswer

    /** 429: TMDB is busy; ask again after [retryAfterMs] (TMDB's Retry-After, or a minute without one). */
    data class Busy(val retryAfterMs: Long) : TmdbAnswer

    /** Any other answer. */
    data class Error(val code: Int) : TmdbAnswer
}

/**
 * Asks TMDB, with Nixie's [token], and keeps each answer for [KEEP_MS]. [fetch] makes one request; it throws when TMDB
 * can't be reached. Presses for the same title and languages share one request ([scope] runs it); a press left
 * (Back) stops waiting, and the request is cancelled once nobody waits for it, with nothing kept. Times are the
 * device's uptime.
 */
class TmdbTrailerLookup(
    token: String,
    private val fetch: suspend (url: String, token: String) -> TmdbAnswer = { url, sent -> tmdbGet(url, sent) },
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val token = token.trim()

    /** Off without a token shaped like a TMDB API Read Access Token (a JWT). */
    val enabled: Boolean = TOKEN_SHAPE.matches(this.token)

    /**
     * TMDB refused the token (401, 403) during this run. Snapshot state, so a page that shows a TMDB-only Trailer
     * button drops it as soon as TMDB refuses.
     */
    private val refusedState = androidx.compose.runtime.mutableStateOf(false)
    var refused: Boolean
        get() = refusedState.value
        private set(value) {
            refusedState.value = value
        }

    /** Whether a lookup may be offered: a token, and TMDB hasn't refused it. */
    val available: Boolean get() = enabled && !refused

    /** Until when (uptime) TMDB asked to wait (429 with Retry-After). */
    @Volatile
    private var busyUntil = Long.MIN_VALUE

    private class Kept(val at: Long, val answer: TmdbLookup)

    private val kept = object : LinkedHashMap<String, Kept>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept>?) = size > MAX_KEPT
    }

    private class Shared(val request: Deferred<TmdbLookup>) {
        var waiting = 0
    }

    /** Requests under way, by title and languages. Guarded by [kept]. */
    private val underWay = HashMap<String, Shared>()

    /**
     * [title]'s trailers on TMDB in [language] (ISO 639-1), English and the title's [own] languages. Never throws but
     * for the caller's own cancellation.
     */
    suspend fun find(
        title: TmdbTitle,
        language: String,
        own: List<String> = emptyList(),
    ): TmdbLookup {
        if (!enabled) return TmdbLookup.None
        if (refused) return TmdbLookup.Unavailable
        val lang = TmdbTrailerPick.language(language)
        val others = own.mapNotNull(TmdbTrailerPick::iso1).filter { it != lang && it != "en" }.distinct()
        val key = "${title.kind.path}/${title.id}/$lang/${others.joinToString(",")}"
        val shared = synchronized(kept) {
            kept[key]?.takeIf { clock() - it.at in 0 until KEEP_MS }?.let { return it.answer }
            if (clock() < busyUntil) return TmdbLookup.Failed
            val current = underWay[key]?.takeIf { it.request.isActive }
                ?: Shared(scope.async { ask(key, TmdbTrailerPick.url(title, lang, others), lang) })
                    .also { underWay[key] = it }
            current.waiting++
            current
        }
        try {
            return shared.request.await()
        } finally {
            synchronized(kept) {
                shared.waiting--
                // The last one waiting left before the answer (Back): the request stops, and nothing is kept.
                if (shared.waiting == 0 && shared.request.isActive) shared.request.cancel()
                if (!shared.request.isActive || shared.waiting == 0) underWay.remove(key, shared)
            }
        }
    }

    /** One request and what it means; kept only when TMDB answered about the title (found or none). */
    private suspend fun ask(
        key: String,
        url: String,
        language: String,
    ): TmdbLookup {
        val result = when (val answer = fetchOrNull(url)) {
            null -> TmdbLookup.Failed

            is TmdbAnswer.Body -> read(answer.text, language)

            TmdbAnswer.Unknown -> TmdbLookup.None

            TmdbAnswer.Refused -> {
                refused = true
                Log.w(TAG, "TMDB refused Nixie's key: trailer lookups are off until Nixie starts again")
                TmdbLookup.Unavailable
            }

            is TmdbAnswer.Busy -> {
                busyUntil = clock() + answer.retryAfterMs.coerceIn(0, MAX_WAIT_MS)
                Log.w(TAG, "TMDB is busy: no trailer lookup for ${answer.retryAfterMs / MS_PER_S} s")
                TmdbLookup.Failed
            }

            is TmdbAnswer.Error -> {
                Log.w(TAG, "TMDB answered ${answer.code}")
                TmdbLookup.Failed
            }
        }
        if (result is TmdbLookup.Found || result == TmdbLookup.None) {
            synchronized(kept) { kept[key] = Kept(clock(), result) }
        }
        return result
    }

    @Suppress("TooGenericExceptionCaught") // Any failure of the request: "no answer", and Nixie goes on.
    private suspend fun fetchOrNull(url: String): TmdbAnswer? = try {
        fetch(url, token)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Never the title's id or the address: they say what was looked at (tv-1.0-privacy).
        Log.w(TAG, "Looking up a trailer on TMDB failed: ${e.javaClass.simpleName}")
        null
    }

    @Suppress("TooGenericExceptionCaught") // An answer that can't be read is no answer.
    private fun read(text: String, language: String): TmdbLookup = try {
        TmdbTrailerPick.pick(TmdbTrailerPick.parse(text), language)
            .let { if (it.isEmpty()) TmdbLookup.None else TmdbLookup.Found(it) }
    } catch (e: Exception) {
        Log.w(TAG, "TMDB's answer could not be read: ${e.javaClass.simpleName}")
        TmdbLookup.Failed
    }

    companion object {
        private const val TAG = "Trailer"

        /** An answer is kept this long (the device's uptime). */
        const val KEEP_MS = 24 * 60 * 60 * 1000L

        /** Titles kept at most; the least recently asked goes first. */
        const val MAX_KEPT = 200

        /** The longest wait a 429's Retry-After may impose. */
        const val MAX_WAIT_MS = 15 * 60 * 1000L

        private const val MS_PER_S = 1000

        private val TOKEN_SHAPE = Regex("""^eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$""")
    }
}

/** The client TMDB is asked with: no cache, no cookies, and one timeout for the whole call, its DNS look-up included. */
internal object TmdbHttp {
    const val CALL_TIMEOUT_S = 10L
    const val BUSY_DEFAULT_MS = 60_000L

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .callTimeout(CALL_TIMEOUT_S, TimeUnit.SECONDS)
            .build()
    }

    /** TMDB's Retry-After in seconds (the form TMDB sends), else a minute. */
    fun retryAfterMs(header: String?): Long =
        header?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.let { it * 1000 } ?: BUSY_DEFAULT_MS
}

/**
 * One GET to TMDB's API, the token as a bearer header (never in the address). Cancelling the caller cancels the call.
 * Throws an IOException when TMDB can't be reached or the call takes longer than [TmdbHttp.CALL_TIMEOUT_S].
 */
internal suspend fun tmdbGet(
    url: String,
    token: String,
    client: OkHttpClient = TmdbHttp.client,
): TmdbAnswer {
    val request = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $token")
        .header("Accept", "application/json")
        .header("User-Agent", "Nixie for TV")
        .build()
    val call = client.newCall(request)
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val answer = try {
                        response.use(::answerOf)
                    } catch (e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                        return
                    }
                    if (continuation.isActive) continuation.resume(answer)
                }
            },
        )
    }
}

private fun answerOf(response: Response): TmdbAnswer = when (response.code) {
    HTTP_OK -> TmdbAnswer.Body(response.body?.string().orEmpty())
    HTTP_NOT_FOUND -> TmdbAnswer.Unknown
    HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> TmdbAnswer.Refused
    HTTP_TOO_MANY -> TmdbAnswer.Busy(TmdbHttp.retryAfterMs(response.header("Retry-After")))
    else -> TmdbAnswer.Error(response.code)
}

private const val HTTP_OK = 200
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404
private const val HTTP_TOO_MANY = 429
