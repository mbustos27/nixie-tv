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
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Nixie (tv103): Nixie's own trailer lookup. A server lists trailers only from its own metadata (Silo from its own
 * catalog), so many titles come with none. When the server lists none, the Trailer button asks TMDB for the title's
 * videos by its TMDB id, and plays the best YouTube trailer TMDB knows.
 *
 * Privacy (decided with the owner): TMDB is asked only when Trailer is pressed, never when a page is drawn, so TMDB
 * learns nothing about what is browsed (as TV-S9 keeps YouTube from learning anything before the press). What goes to
 * TMDB: the title's TMDB id, whether it is a film or a show, the app's language, Nixie's token, and the TV's address.
 * The answer is kept in memory for a day, per title and language. Builds without a token (NIXIE_TMDB_TOKEN at build
 * time) never ask, and the Trailer button behaves as before.
 */
object TmdbTrailers {
    /** The app's lookup, with the token the build took. Replaced by tests. */
    @Volatile
    var lookup: TmdbTrailerLookup = TmdbTrailerLookup(BuildConfig.NIXIE_TMDB_TOKEN)

    /** Whether a title's page shows Trailer: a trailer the server lists, or a film or show TMDB may know. */
    fun offers(details: ItemDetails): Boolean =
        details.trailers.any || (lookup.enabled && details.trailers.nixieTmdb != null)

    /** The language TMDB is asked in: the app's own (Settings › Account), else the device's; ISO 639-1. */
    fun language(context: Context): String {
        val locale = UiLocale.current(context)?.let(Locale::forLanguageTag)
            ?: Resources.getSystem().configuration.locales[0]
        return TmdbTrailerPick.language(locale.language)
    }
}

/** What TMDB said about a title's trailers. */
sealed interface TmdbLookup {
    /** YouTube trailers, best first. */
    data class Found(val trailers: List<YouTubeTrailer>) : TmdbLookup

    /** TMDB has no trailer or teaser on YouTube for the title, or doesn't know it. */
    data object None : TmdbLookup

    /** TMDB couldn't be asked or didn't answer (no network, a refusal, a timeout): nothing is kept, the next press asks again. */
    data object Failed : TmdbLookup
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

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): List<TmdbVideo> = json.decodeFromString<TmdbVideos>(text).results

    /**
     * YouTube only; a Trailer, or else a Teaser (never clips, featurettes or the like); in the app's [language] first,
     * then English; official ones first; then the newest. Each video once, at most [MOST].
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

    /** The address of a title's videos in [language] and English. */
    fun url(title: TmdbTitle, language: String): String {
        val languages = if (language == "en") "en" else "$language,en"
        return "$API/${title.kind.path}/${title.id}/videos?language=$language&include_video_language=$languages"
    }

    const val API = "https://api.themoviedb.org/3"
}

/**
 * Asks TMDB, with Nixie's [token], and keeps each answer for [KEEP_MS]. [fetch] reads an address: the body, or null
 * when TMDB doesn't know the title (404); it throws when TMDB can't be asked. Times are the device's uptime.
 */
class TmdbTrailerLookup(
    token: String,
    private val fetch: suspend (url: String, token: String) -> String? = ::tmdbGet,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val token = token.trim()

    /** Off without a token shaped like a TMDB API Read Access Token (a JWT). */
    val enabled: Boolean = TOKEN_SHAPE.matches(this.token)

    private class Kept(val at: Long, val answer: TmdbLookup)

    private val kept = object : LinkedHashMap<String, Kept>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept>?) = size > MAX_KEPT
    }

    /** [title]'s trailers on TMDB in [language] (ISO 639-1) and English. Never throws but for a cancellation. */
    @Suppress("TooGenericExceptionCaught") // Any failure of the request or its answer: "no answer", and Nixie goes on.
    suspend fun find(title: TmdbTitle, language: String): TmdbLookup {
        if (!enabled) return TmdbLookup.None
        val lang = TmdbTrailerPick.language(language)
        val key = "${title.kind.path}/${title.id}/$lang"
        synchronized(kept) {
            kept[key]?.takeIf { clock() - it.at in 0 until KEEP_MS }?.let { return it.answer }
        }
        val answer = try {
            val body = fetch(TmdbTrailerPick.url(title, lang), token)
            val found = body?.let { TmdbTrailerPick.pick(TmdbTrailerPick.parse(it), lang) }.orEmpty()
            if (found.isEmpty()) TmdbLookup.None else TmdbLookup.Found(found)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never the title's id or the address: they say what was looked at (tv-1.0-privacy).
            Log.w(TAG, "Looking up a trailer on TMDB failed: ${e.javaClass.simpleName}")
            return TmdbLookup.Failed
        }
        synchronized(kept) { kept[key] = Kept(clock(), answer) }
        return answer
    }

    companion object {
        private const val TAG = "Trailer"

        /** An answer is kept this long (the device's uptime). */
        const val KEEP_MS = 24 * 60 * 60 * 1000L

        /** Titles kept at most; the least recently asked goes first. */
        const val MAX_KEPT = 200

        private val TOKEN_SHAPE = Regex("""^eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$""")
    }
}

private const val TIMEOUT_MS = 8_000

/** One GET to TMDB's API with the token as a bearer header: the body, null on 404, an IOException otherwise. */
internal suspend fun tmdbGet(url: String, token: String): String? = withContext(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.setRequestProperty("Authorization", "Bearer $token")
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("User-Agent", "Nixie for TV")
        when (val code = connection.responseCode) {
            HttpURLConnection.HTTP_OK -> connection.inputStream.use { it.readBytes().decodeToString() }
            HttpURLConnection.HTTP_NOT_FOUND -> null
            else -> throw IOException("TMDB answered $code")
        }
    } finally {
        connection.disconnect()
    }
}
