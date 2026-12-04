// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.log.Log
import java.util.concurrent.CopyOnWriteArrayList
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.client.HttpMethod
import org.jellyfin.sdk.api.client.RawResponse
import org.jellyfin.sdk.api.sockets.SocketApi
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo

/** A Glacier call that wasn't rerouted to Silo's own API reached the Jellyfin client of a Silo session. */
class SiloTripwireException(val call: String) :
    IllegalStateException("Not rerouted to Silo's own API: $call (docs/SILO-NATIVE.md names the stream that owns it)")

/**
 * TV 1.1 (S0): a Silo session's Jellyfin `api` ([io.github.glacier_jellyfin.androidtv.core.data.Session.api]). On Silo,
 * Nixie for TV talks only to Silo's own API, so every Glacier repository method is rerouted by a `// Nixie:` hook to
 * [io.github.mbustos27.nixie.tv.data] or [io.github.mbustos27.nixie.tv.silo] code. A call no hook caught lands here and
 * **fails loudly**: a request, a URL built from the client (an image, a stream), its socket or an update throw
 * [SiloTripwireException], and nothing reaches the network (it has no address and no token). Every trip is logged
 * once by its path (never a query) and kept in [trips], so a test that walks a screen on a Silo session sees what
 * wasn't rerouted.
 */
class SiloTripwire(override val clientInfo: ClientInfo, override val deviceInfo: DeviceInfo) : ApiClient() {
    override val baseUrl: String? get() = null
    override val accessToken: String? get() = null
    override val httpClientOptions: HttpClientOptions = HttpClientOptions()
    override val webSocket: SocketApi get() = throw trip("webSocket")

    override fun update(
        baseUrl: String?,
        accessToken: String?,
        clientInfo: ClientInfo,
        deviceInfo: DeviceInfo,
    ) = throw trip("update")

    override fun createUrl(
        pathTemplate: String,
        pathParameters: Map<String, Any?>,
        queryParameters: Map<String, Any?>,
        ignorePathParameters: Boolean,
    ): String = throw trip("url $pathTemplate")

    override suspend fun request(
        method: HttpMethod,
        pathTemplate: String,
        pathParameters: Map<String, Any?>,
        queryParameters: Map<String, Any?>,
        requestBody: Any?,
    ): RawResponse = throw trip("$method $pathTemplate")

    private fun trip(call: String): SiloTripwireException {
        if (call !in trips) {
            trips += call
            Log.e(TAG, "A call that was not rerouted reached the Jellyfin client of a Silo session: $call")
        }
        return SiloTripwireException(call)
    }

    companion object {
        private const val TAG = "SiloTripwire"

        /** Every call that tripped this run, by its method and path template; tests read and clear it. */
        val trips: MutableList<String> = CopyOnWriteArrayList()
    }
}
