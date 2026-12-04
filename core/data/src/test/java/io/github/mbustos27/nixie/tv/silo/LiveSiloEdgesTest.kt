// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.mbustos27.nixie.tv.data.SocketEvent
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * TV 1.1 (E): the edges against the local Silo QA server, from the PC, native `127.0.0.1:8290` only. Opt-in:
 * `NIXIE_LIVE_SILO=1` (it signs in twice, spending two of the accounts' sign-ins). The accounts file is read, never
 * printed; no token, proof, PIN or server id is printed or put in an assertion's message. It checks: a profile switch to
 * the PIN profile with no new sign-in (Silo checks the PIN; one right PIN, never a wrong one, so nothing is locked on the
 * shared server), a `user_state` frame on the events socket after a favourite is made (and taken back), and
 * `system/identity` through Diagnostics' line. No request goes to a Jellyfin path.
 */
class LiveSiloEdgesTest {
    private val folder: File = Files.createTempDirectory("nixie-live-edges").toFile()
    private val factory = SiloClientFactory(SiloClient.http(), "Nixie for TV live check")
    private val deviceId = "nixie-tv-e-live-" + UUID.randomUUID().toString().take(8)
    private val auth = SiloAuth(factory.create(NATIVE, deviceId))
    private val store = MemoryStore()
    private val accounts = AccountRepository(store)
    private val sessions = SiloSessions(accounts, factory) { folder }
    private val profiles = SiloProfiles(sessions, accounts)
    private val clients = CountingClients()
    private val jellyfin = Jellyfin(
        JellyfinOptions(
            context = ContextWrapper(null),
            clientInfo = ClientInfo("Nixie for TV", "live"),
            deviceInfo = DeviceInfo(id = "install", name = "PC"),
            apiClientFactory = clients,
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )
    private val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), sessions)

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    private class MemoryStore : DataStore<AccountState> {
        override val data = MutableStateFlow(AccountState())
        private val writing = Mutex()

        override suspend fun updateData(transform: suspend (t: AccountState) -> AccountState): AccountState =
            writing.withLock { transform(data.value).also { data.value = it } }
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
            error("no Jellyfin client on a Silo session")
        }
    }

    private fun live() = assumeTrue(
        "set NIXIE_LIVE_SILO=1 to run against the local QA Silo",
        System.getenv("NIXIE_LIVE_SILO") == "1",
    )

    private fun credentials(): JsonObject {
        val file = File(System.getenv("NIXIE_LIVE_SILO_CREDENTIALS") ?: "F:\\Dev\\silo-qa\\qa-credentials.json")
        return runCatching { Json.parseToJsonElement(file.readText().removePrefix("\uFEFF")).jsonObject }
            .getOrElse { throw IllegalStateException("the QA accounts file couldn't be read as JSON") }
    }

    private fun JsonObject.text(vararg path: String): String =
        path.dropLast(1).fold(this) { o, k -> o.getValue(k).jsonObject }.getValue(path.last()).jsonPrimitive.content

    // a password sign-in kept as the account's one session, for its primary profile (no PIN), opened
    private suspend fun signIn(username: String, password: String): String {
        val serverId = auth.serverId()
        val tokens = auth.login(username, password)
        val account = auth.account(tokens.accessToken)
        val first = auth.profiles(tokens.accessToken).first { it.isPrimary && !it.hasPin }
        val stored = sessions.signIn(ServerInfo(serverId, "QA", NATIVE, null), tokens, account, deviceId, first, null)
        assertTrue(manager.open(serverId, stored.userId))
        return serverId
    }

    @Test
    fun `a profile switch to the PIN profile, with no new sign-in, and system-identity`() = runBlocking {
        live()
        val admin = credentials().getValue("admin").jsonObject
        val serverId = signIn(admin.text("username"), admin.text("password"))
        try {
            val listed = profiles.listed(serverId)!!
            say("Who's watching: ${listed.size} profiles, ${listed.count { it.profile.hasPin }} with a PIN")
            val locked = listed.first { it.profile.hasPin }
            val other = listed.firstOrNull { !it.profile.hasPin && !it.profile.isPrimary }
            val pairBefore = store.data.value.nixieSilo.single()

            // the PIN profile: Silo checks the PIN on the kept session, and the profile reads with its proof
            val check = profiles.verifyPin(locked, admin.text("pin_profile", "pin"))
            assertTrue("the right PIN is taken", check is SiloPinCheck.Granted)
            profiles.choose(locked, (check as SiloPinCheck.Granted).proof)
            assertTrue(manager.open(serverId, locked.userId))
            val asLocked = manager.session.value!!.silo!!
            asLocked.get("/api/v2/user/libraries")
            say("switched to the PIN profile: it reads with Silo's proof")

            // another profile, no PIN: opens on the same session
            other?.let {
                profiles.choose(it, null)
                assertTrue(manager.open(serverId, it.userId))
                manager.session.value!!.silo!!.get("/api/v2/user/libraries")
                say("switched to another profile: it reads")
            }
            val pairAfter = store.data.value.nixieSilo.single()
            assertEquals("one session for the account, no new sign-in", pairBefore.deviceId, pairAfter.deviceId)
            assertEquals(1, store.data.value.nixieSilo.size)

            val line = SiloDiagnostics.line(asLocked, store.data.value.servers.single())
            say(line)
            assertTrue(line.endsWith("identity the saved server's"))
            assertEquals("no Jellyfin client was made", 0, clients.made)
        } finally {
            manager.signOut()
        }
    }

    @Test
    fun `a user_state frame on the events socket after a mark`() = runBlocking {
        live()
        val user = credentials().getValue("user").jsonObject
        signIn(user.text("username"), user.text("password"))
        val session = manager.session.value!!
        val silo = session.silo!!
        val link = SiloEventsLink(factory)
        val seen = CopyOnWriteArrayList<SocketEvent>()
        val collecting = launch(Dispatchers.IO) { link.open(session).collect { seen += it } }
        try {
            val opened = withTimeoutOrNull(15_000) { while (SocketEvent.Opened !in seen) delay(50) }
            assertTrue("the socket said hello", opened != null)
            say("events socket: connected (handshakes ${link.handshakes})")
            val library = (silo.get("/api/v2/user/libraries").obj()["items"] as kotlinx.serialization.json.JsonArray)
                .first().jsonObject.getValue("id").jsonPrimitive.content
            val page = silo.get("/api/v2/catalog?library_id=${segment(library)}&limit=1").obj()
            val card = (page["items"] as kotlinx.serialization.json.JsonArray).first().siloAs(SiloCard.serializer())
            val was = card.userState?.isFavorite == true
            val path = "/api/v2/favorites/${segment(card.contentId)}"
            silo.send(if (was) "DELETE" else "PUT", path)
            try {
                val id = SiloIds.compat(SiloIdKind.Item, card.contentId)
                val frame = withTimeoutOrNull(20_000) {
                    while (true) {
                        val change = seen.filterIsInstance<SocketEvent.Changed>().flatMap { it.changes }
                            .firstOrNull { it.itemId == id && !it.reload }
                        if (change != null) return@withTimeoutOrNull change
                        delay(100)
                    }
                    @Suppress("UNREACHABLE_CODE")
                    null
                }
                say(
                    "user_state after the mark: ${if (frame != null) "read, favourite ${frame.isFavorite}" else "none"}",
                )
                assertTrue("a user_state frame came and was read", frame != null)
                assertEquals(!was, frame!!.isFavorite)
                val changed = seen.filterIsInstance<SocketEvent.Changed>().first { e ->
                    e.changes.any { it.itemId == id }
                }
                assertEquals(
                    "under the profile's user",
                    SiloIds.profileUser(silo.accountId, silo.acting.profileId),
                    changed.userId,
                )
            } finally {
                silo.send(if (was) "PUT" else "DELETE", path) // the mark taken back
            }
            assertEquals("no Jellyfin client was made", 0, clients.made)
        } finally {
            collecting.cancel()
            manager.signOut()
        }
    }

    private fun say(line: String) = println("[live E] $line")

    private companion object {
        const val NATIVE = "http://127.0.0.1:8290"
    }
}
