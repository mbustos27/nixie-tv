// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeScreenRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.mbustos27.nixie.tv.data.watchnext.WatchNextOwner
import io.github.mbustos27.nixie.tv.data.watchnext.WatchNextProfiles
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.JellyfinOptions
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.ApiClientFactory
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1 (E, the review's Major 5): TV 1.0.2's handoff users move over when the process starts, and the home screen's
 * background job waits for that before it loads, so a job that runs before any screen opens (the 6-hourly Watch Next
 * refresh) never loads through Silo's Jellyfin layer with a layer token.
 */
class SiloMoveOverTest {

    /** A store whose writes wait for [gate]: the start's move-over is still saving when the job asks. */
    private class SlowStore(start: AccountState) : DataStore<AccountState> {
        override val data = MutableStateFlow(start)
        val gate = CompletableDeferred<Unit>()
        val writing = CompletableDeferred<Unit>()
        private val lock = Mutex()

        override suspend fun updateData(transform: suspend (t: AccountState) -> AccountState): AccountState =
            lock.withLock {
                writing.complete(Unit)
                gate.await()
                transform(data.value).also { data.value = it }
            }
    }

    private class CountingClients : ApiClientFactory {
        var made = 0

        override fun create(
            baseUrl: String?,
            accessToken: String?,
            clientInfo: ClientInfo,
            deviceInfo: DeviceInfo,
            httpClientOptions: HttpClientOptions,
            socketConnectionFactory: SocketConnectionFactory,
        ): ApiClient {
            made++
            error("a Jellyfin request at $baseUrl")
        }
    }

    private val layer =
        StoredServer("layer-id", "Home", "http://127.0.0.1:8296", "10.11.0", 0, siloUrl = "http://127.0.0.1:8290")
    private val annaId = SiloIds.profileUser("acct", "p").toString()
    private val anna = StoredUser("layer-id", annaId, "Anna", null, "layer-token", lastUsedAt = 1)
    private val store = SlowStore(AccountState(servers = listOf(layer), users = listOf(anna)))
    private val accounts = AccountRepository(store)
    private val clients = CountingClients()
    private val jellyfin = Jellyfin(
        JellyfinOptions(
            context = ContextWrapper(null),
            clientInfo = ClientInfo("Nixie for TV", "test"),
            deviceInfo = DeviceInfo(id = "install", name = "TV"),
            apiClientFactory = clients,
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )

    /** The home screen's rows belong to Anna (she opened Nixie last, in TV 1.0.2). */
    private val owner = object : WatchNextProfiles {
        override val ownerKeys = flowOf<String?>(WatchNextOwner.key(anna))

        override suspend fun owner() = WatchNextOwner.of(accounts.current(), WatchNextOwner.key(anna))

        override suspend fun settingsOf(user: StoredUser) = ProfileSettings()

        override fun record(serverId: String, userId: String) = Unit
    }

    // F (integration): B's fourth parameter, Silo's own API for a Silo profile's rows; a moved-over profile has no
    // native session yet, so it reads nothing
    private val folder: File = Files.createTempDirectory("nixie-silo-moveover").toFile()
    private val siloSessions = SiloSessions(accounts, SiloClientFactory(SiloClient.http(), "Living room TV")) { folder }
    private val home = HomeScreenRepository(jellyfin, accounts, owner, siloSessions)

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    @Test
    fun `the background job waits for the start's move-over, then loads nothing through the layer`() = runBlocking {
        val mover = SiloMoveOver(accounts)
        // the process starts (GlacierApplication): the move-over begins and is still saving
        val start = launch(Dispatchers.Default) { mover.run() }
        store.writing.await()
        // the Watch Next job runs before any screen opened: it waits for the move-over, then loads
        val job = async(Dispatchers.Default) {
            mover.run()
            home.load()
        }
        kotlinx.coroutines.delay(200)
        assertTrue("the job waits while the move-over saves", job.isActive)
        store.gate.complete(Unit)
        start.join()
        assertNull("no rows from a layer token", job.await())
        assertEquals("no Jellyfin request was made", 0, clients.made)
        val moved = store.data.value
        assertEquals("http://127.0.0.1:8290", moved.servers.single().address)
        assertNull(moved.users.single().accessToken)
        assertEquals("once per process", 0, mover.run())
    }
}
