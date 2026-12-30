// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.jellyfin

import okhttp3.Interceptor
import okhttp3.Response
import org.jellyfin.sdk.api.client.exception.InvalidStatusException

/**
 * TV 1.0.2 (Silo): a server that is busy answers 429 (too many requests, a locked name) or 503 (too busy to check a
 * password, a database that failed) with a `Retry-After`. The SDK's OkHttp client throws an [InvalidStatusException]
 * that carries the status and no headers, so [NixieRetryAfterInterceptor] notes the header here as the answer comes in
 * (before the SDK throws), and whoever catches the exception asks [of]. Said in words, never retried in a loop: the wait is bounded by [MOST_SECONDS].
 */
class ServerBusyException(
    val status: Int,
    val seconds: Int?,
    cause: Throwable? = null,
) : RuntimeException("Server busy ($status${seconds?.let { ", retry after ${it}s" }.orEmpty()})", cause)

object NixieRetryAfter {
    /** The longest wait the app obeys on its own; a longer one is only told to the viewer. */
    const val MOST_SECONDS = 60

    /** Quick Connect polls in a row a busy server may refuse before the flow says so. */
    const val MAX_BUSY_POLLS = 5

    /** A noted header counts for the exception that follows it at once, not for one long after. */
    private const val FRESH_MS = 10_000L

    private const val TOO_MANY = 429
    private const val UNAVAILABLE = 503
    private const val NOT_FOUND = 404
    private const val GONE = 410

    private class Noted(
        val status: Int,
        val seconds: Int?,
        val at: Long,
    )

    @Volatile
    private var last: Noted? = null

    /** TV 1.5.5: the last 404 or 410 that came in as a web page. */
    @Volatile
    private var page: Noted? = null

    /**
     * TV 1.5.5 (parity with desktop 1.24.1): whether [e], thrown for a title's own request, says that the server no
     * longer has it: its 404 or 410, but not a web page's, which a proxy in front of the server wrote.
     */
    fun saysGone(e: InvalidStatusException, now: Long = System.currentTimeMillis()): Boolean =
        (e.status == NOT_FOUND || e.status == GONE) &&
            page?.takeIf { it.status == e.status && now - it.at <= FRESH_MS } == null

    /** TV 1.5.5: the answer is a web page (HTML), not the server's own. */
    fun isWebPage(response: Response): Boolean =
        response.header("Content-Type").orEmpty().contains("html", ignoreCase = true)

    /** Called with every answer: remembers the `Retry-After` of a 429 or 503, and a 404 or 410 that is a web page. */
    fun note(
        status: Int,
        headers: Map<String, List<String>>,
        now: Long = System.currentTimeMillis(),
    ) {
        fun header(name: String) =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
        if (status == NOT_FOUND || status == GONE) {
            val html = header("Content-Type").orEmpty().contains("html", ignoreCase = true)
            page = if (html) Noted(status, null, now) else null // TV 1.5.5
        }
        if (status != TOO_MANY && status != UNAVAILABLE) return
        last = Noted(status, parse(header("Retry-After")), now)
    }

    /** Whole seconds from a `Retry-After` of seconds (the date form is not used by Silo and counts as unknown). */
    fun parse(value: String?): Int? = value?.trim()?.toIntOrNull()?.takeIf { it >= 0 }

    /** [e] as a busy server, or null when it is another failure. Seconds are null when no header was seen. */
    fun of(e: Throwable, now: Long = System.currentTimeMillis()): ServerBusyException? {
        if (e is ServerBusyException) return e
        if (e !is InvalidStatusException || (e.status != TOO_MANY && e.status != UNAVAILABLE)) return null
        val noted = last?.takeIf { it.status == e.status && now - it.at <= FRESH_MS }
        return ServerBusyException(e.status, noted?.seconds, e)
    }

    /** How long to wait before asking again: the server's word, at least [floorSeconds], at most [MOST_SECONDS]. */
    fun waitSeconds(busy: ServerBusyException, floorSeconds: Int = 1): Int =
        (busy.seconds ?: floorSeconds).coerceIn(floorSeconds, MOST_SECONDS)

    /** Forgets what was noted (tests). */
    fun clear() {
        last = null
        page = null
    }
}

/** The OkHttp interceptor that gives [NixieRetryAfter] every answer; added to the SDK's client in JellyfinModule. */
object NixieRetryAfterInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(chain.request()).also { NixieRetryAfter.note(it.code, it.headers.toMultimap()) }
}
