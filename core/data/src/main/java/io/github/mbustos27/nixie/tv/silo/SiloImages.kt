// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * TV 1.1 (S0): Silo's pictures. Silo hands out presigned, short-lived URLs (`poster_url`, `still_url`, ...): Nixie never
 * builds a picture path on Silo and never adds a token. An expired URL answers 404, and the next answer signs the same
 * picture again with a new `exp` and `sig`.
 */
object SiloImages {
    /** The query parameters that sign a URL rather than name the picture; left out of the cache key. */
    val SIGNATURE = setOf("exp", "sig", "st", "token", "expires", "signature")

    // TV 1.2 (the review): the signature's end, in seconds since 1970 (ms from MS_FROM on)
    private val ENDS = setOf("exp", "expires")
    private const val MS_FROM = 100_000_000_000L
    private const val MS_PER_S = 1_000L

    /** [url] as Silo gave it (absolute, or root-relative to [siloUrl]), absolute; null for none or not http(s). */
    fun resolve(siloUrl: String, url: String?): String? {
        val text = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        text.toHttpUrlOrNull()?.let { return it.toString() }
        val base = (siloUrl.trimEnd('/') + "/").toHttpUrlOrNull() ?: return null
        return base.resolve(text)?.toString()
    }

    /**
     * TV 1.2 (the review of queue 1): when the signed picture [url] runs out, in ms since 1970 (its `exp` or `expires`:
     * seconds, or ms when that large); [Long.MAX_VALUE] for a URL with no signature (it doesn't run out), null for one
     * signed with no end that can be read.
     */
    fun runsOutAt(url: String): Long? {
        val parsed = url.toHttpUrlOrNull() ?: return Long.MAX_VALUE
        val names = parsed.queryParameterNames
        if (names.none { it.lowercase() in SIGNATURE }) return Long.MAX_VALUE
        val end = names.firstOrNull { it.lowercase() in ENDS }?.let(parsed::queryParameter)?.trim()?.toLongOrNull()
            ?: return null
        return if (end >= MS_FROM) end else end * MS_PER_S
    }

    /**
     * The picture's cache key: the URL without its signature ([SIGNATURE]), the rest of its query kept in order, so
     * every signature of one picture finds one entry in Coil's memory and disk caches, and each size (another path or
     * `w=`) is its own. Null when [url] carries no signature (a Jellyfin picture keeps Coil's own key, unchanged).
     */
    fun cacheKey(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val names = parsed.queryParameterNames
        if (names.none { it.lowercase() in SIGNATURE }) return null
        return stable(parsed).toString()
    }

    /**
     * TV 1.1.1 (the review): what a picture is, for a screen that remembers whether it loaded (the profile tile's
     * initial stands in until then): [cacheKey] for a signed Silo picture, so a new signature of the same picture is no
     * new picture and the initial does not flash over it; the URL itself for any other, null for none.
     */
    fun pictureKey(url: String?): String? = url?.let { cacheKey(it) ?: it }

    private fun stable(url: HttpUrl): HttpUrl {
        val builder = url.newBuilder().query(null)
        for (i in 0 until url.querySize) {
            val name = url.queryParameterName(i)
            if (name.lowercase() !in SIGNATURE) builder.addQueryParameter(name, url.queryParameterValue(i))
        }
        return builder.fragment(null).build()
    }
}
