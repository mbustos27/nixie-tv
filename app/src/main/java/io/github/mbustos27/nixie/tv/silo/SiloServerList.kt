// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// SwallowedException: a server that doesn't answer as Silo is unreachable, by design.
@file:Suppress("SwallowedException")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.jellyfin.DiscoveredServer
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.glacier_jellyfin.androidtv.navigation.ProfilesRoute
import javax.inject.Inject
import kotlin.time.measureTimedValue
import kotlinx.coroutines.CancellationException

/**
 * TV 1.1 (E): a saved Silo server in the server list. It is checked at Silo's own address (`system/info`, public, no
 * token) and picking it opens its "Who's watching" at once: never the Jellyfin public-users or token checks Glacier makes
 * of a Jellyfin server, so nothing goes to a Jellyfin path, at Silo's address or its layer's.
 */
class SiloServerList @Inject constructor(
    private val factory: SiloClientFactory,
    private val accounts: AccountRepository,
) {
    /** The saved server [serverId] when it is a Silo server; null for a Jellyfin one. */
    suspend fun saved(serverId: String): StoredServer? =
        accounts.current().servers.firstOrNull { it.id == serverId && it.nixieIsSilo }

    /** Where picking the Silo server [serverId] goes ("Who's watching"); null for a Jellyfin server. */
    suspend fun route(serverId: String): Any? = saved(serverId)?.let { ProfilesRoute(it.id) }

    /** The server answering at its Silo address, with the time it took; null when it doesn't answer as Silo. */
    suspend fun probe(server: StoredServer): DiscoveredServer? {
        val address = server.siloUrl ?: return null
        val device = accounts.current().nixieSilo.firstOrNull { it.serverId == server.id }?.deviceId
            ?: factory.freshDeviceId()
        return try {
            val (info, took) = measureTimedValue { SiloAuth(factory.create(address, device)).systemInfo() }
            val answered = ServerInfo(server.id, server.name, server.address, info.serverVersion ?: server.version)
            DiscoveredServer(answered, publicUsers = null, latencyMillis = took.inWholeMilliseconds)
                .takeIf { info.apiMajor > 0 }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SiloError) {
            null
        }
    }
}
