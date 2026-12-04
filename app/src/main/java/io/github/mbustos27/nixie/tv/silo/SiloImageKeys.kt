// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import coil3.ComponentRegistry
import coil3.Uri
import coil3.intercept.Interceptor
import coil3.key.Keyer
import coil3.request.ImageResult
import coil3.request.Options

/**
 * TV 1.1 (S0): Silo signs its picture URLs and the signature rotates (`exp`, `sig`): the same poster comes back with a
 * new query at every answer. Coil keys its caches by the whole URL, so every new signature would be a miss, asked of the
 * server again. The app's image loader keys a signed picture by its stable address ([SiloImages.cacheKey]) instead:
 * - **memory:** [Keyer] of the request's data (Coil adds the size and transformations, as for any key);
 * - **disk:** the request's `diskCacheKey`, set by [interceptor] (Coil's network fetcher reads it, and the in-flight
 *   join of NixieImageRequests too, so one poster asked under two signatures at once is one request).
 * A URL with no signature (every Jellyfin picture) keeps Coil's own keys, unchanged.
 */
object SiloImageKeys {

    /** Adds both to the image loader's components: `components { SiloImageKeys.install(this) }`. */
    fun install(components: ComponentRegistry.Builder) {
        components.add(keyer, Uri::class)
        components.add(interceptor)
    }

    /** The memory cache's key of a signed picture; null (Coil's own key) for any other. */
    val keyer: Keyer<Uri> = Keyer { data, _: Options -> SiloImages.cacheKey(data.toString()) }

    /** Sets the disk cache's key of a signed picture; any other request goes on as it is. */
    val interceptor: Interceptor = object : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val request = chain.request
            if (request.diskCacheKey != null) return chain.proceed()
            val url = when (val data = request.data) {
                is String -> data
                is Uri -> data.toString()
                is okhttp3.HttpUrl -> data.toString()
                else -> null
            }
            val key = url?.let(SiloImages::cacheKey) ?: return chain.proceed()
            return chain.withRequest(request.newBuilder().diskCacheKey(key).build()).proceed()
        }
    }
}
