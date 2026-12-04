// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.JellyfinOptions
import org.jellyfin.sdk.api.client.ApiClientFactory
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.jellyfin.sdk.model.api.ImageType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * TV 1.1 (S0): the native session. One stored session per account, shared by its profiles; refreshed one at a time
 * under its own job (a rotated refresh token is never sent twice, and a cancelled caller never loses the new pair); a
 * 401 gets one refresh and one replay; a refused refresh ends the session. A Silo profile's Jellyfin `api` is a
 * tripwire that never reaches the network.
 */
class SiloSessionsTest {

    private class MemoryStore(start: AccountState) : DataStore<AccountState> {
        override val data = MutableStateFlow(start)

        private val writing = kotlinx.coroutines.sync.Mutex()

        override suspend fun updateData(transform: suspend (t: AccountState) -> AccountState): AccountState =
            writing.withLock { transform(data.value).also { data.value = it } }
    }

    private val silo = FakeSilo()
    private val folder: File = Files.createTempDirectory("nixie-silo-sessions").toFile()
    private val store = MemoryStore(AccountState())
    private val accounts = AccountRepository(store)
    private val sessions = SiloSessions(accounts, SiloClientFactory(SiloClient.http(), "Living room TV")) { folder }
    private val jellyfin = Jellyfin(
        JellyfinOptions(
            context = ContextWrapper(null),
            clientInfo = ClientInfo("Nixie for TV", "test"),
            deviceInfo = DeviceInfo(id = "install", name = "Living room TV"),
            apiClientFactory = NoClients,
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )
    private val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), sessions)
    private val server get() = ServerInfo("srv-1", "Home Silo", silo.address, null)
    private val account = SiloAccount("acct-1", "anna", false)
    private val main = SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true)
    private val kids = SiloProfileInfo("p-kids", "Kids", hasPin = true, isPrimary = false)

    private object NoClients : ApiClientFactory {
        override fun create(
            baseUrl: String?,
            accessToken: String?,
            clientInfo: ClientInfo,
            deviceInfo: DeviceInfo,
            httpClientOptions: org.jellyfin.sdk.api.client.HttpClientOptions,
            socketConnectionFactory: SocketConnectionFactory,
        ): org.jellyfin.sdk.api.client.ApiClient = error("no Jellyfin client on a Silo session")
    }

    @After
    fun tearDown() {
        silo.close()
        folder.deleteRecursively()
        SiloTripwire.trips.clear()
    }

    /** A password sign-in, kept for [profile]: a PIN profile's proof is asked on the new login, as the sign-in does. */
    private suspend fun signIn(profile: SiloProfileInfo = main): StoredUser {
        val auth = SiloAuth(SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "TV")))
        val tokens = auth.login("anna", "pw")
        val proof = if (profile.hasPin) auth.verifyPin(tokens.accessToken, profile.id, "1234") else null
        return sessions.signIn(server, tokens, account, "dev-1", profile, proof)
    }

    private fun stored() = store.data.value.nixieSilo

    private suspend fun waitFor(what: String, ok: () -> Boolean) {
        withTimeout(5_000) { while (!ok()) delay(20) }
        assertTrue(what, ok())
    }

    @Test
    fun `a sign-in keeps one session for the account, and its profiles share it`() = runBlocking {
        val anna = signIn()
        assertEquals(SiloIds.profileUser("acct-1", "p-main").toString(), anna.userId)
        assertNull("no Jellyfin token for a Silo profile", anna.accessToken)
        assertEquals("p-main", anna.nixieSilo?.profileId)
        assertEquals(silo.address, store.data.value.servers.single().siloUrl)
        assertEquals("srv-1", store.data.value.lastServerId)
        val first = stored().single()
        assertEquals("dev-1", first.deviceId)

        val kidsUser = signIn(kids) // the same account, signed in again for another profile
        assertEquals(1, stored().size)
        assertTrue(stored().single().accessToken != first.accessToken)
        assertEquals(silo.proofFor(stored().single().accessToken), kidsUser.nixieSilo?.profileToken)
        assertEquals(2, store.data.value.users.size)
        assertTrue(store.data.value.users.all { store.data.value.nixieSignedIn(it) })
        // the replaced session's refresh token is no one's: it is ended on Silo
        waitFor("the old session ended") { loggedOut(first.accessToken) }
    }

    @Test
    fun `a new sign-in asks the PIN profiles again, their PIN on the kept session works`() = runBlocking {
        val kidsUser = signIn(kids) // its proof is bound to this login session
        assertTrue(manager.open("srv-1", kidsUser.userId))
        manager.session.value!!.silo!!.get("/api/v2/catalog")
        manager.leave()

        signIn(main) // another sign-in of the account: a new login session replaces the one the proof was bound to
        val state = store.data.value
        val kidsNow = state.users.single { it.userId == kidsUser.userId }
        assertNull("the proof went with the replaced session", kidsNow.nixieSilo?.profileToken)
        assertTrue(state.nixieSiloNeedsPin(kidsNow))
        assertFalse(state.nixieSiloNeedsPin(state.users.single { it.userId != kidsUser.userId }))
        assertFalse("no request that Silo would refuse", manager.open("srv-1", kidsUser.userId))
        // the old proof on the new session is what Silo refuses (the fake binds proofs as Silo does)
        val newToken = stored().single().accessToken
        val stale = SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "TV"))
        val refused = runCatching { stale.send("GET", "/api/v2/catalog", newToken, kidsUser.nixieSilo!!.acting) }
        assertEquals("profile_verification_required", (refused.exceptionOrNull() as SiloError).code)

        assertFalse(sessions.verifyPin("srv-1", kidsUser.userId, "0000"))
        assertTrue(sessions.verifyPin("srv-1", kidsUser.userId, "1234"))
        assertEquals(1, stored().size) // the PIN went on the kept session: no new sign-in
        assertTrue(manager.open("srv-1", kidsUser.userId))
        manager.session.value!!.silo!!.get("/api/v2/catalog")
        assertEquals(silo.proofFor(newToken), silo.seen.last().profileToken)
    }

    @Test
    fun `the id map is saved when the app goes to the background and at a sign-out`() = runBlocking {
        val inFront = kotlinx.coroutines.flow.MutableStateFlow(true)
        sessions.foreground = inFront
        val anna = signIn()
        assertTrue(manager.open("srv-1", anna.userId))
        val ids = manager.session.value!!.silo!!.ids
        val action = ids.remember(SiloIdKind.Genre, "Action")
        inFront.value = false // the app went to the background: long before the map's own 5 s
        waitFor("saved in the background") { SiloIdMap(folder, "srv-1").toNative(action) != null }

        inFront.value = true
        val drama = ids.remember(SiloIdKind.Genre, "Drama")
        manager.signOut()
        assertEquals("Drama", SiloIdMap(folder, "srv-1").toNative(drama, SiloIdKind.Genre))
    }

    private fun loggedOut(token: String) = silo.seen.any { it.path == "/api/v2/auth/logout" && it.bearer == token }

    @Test
    fun `a Silo profile opens with a tripwire for Glacier's client and Silo's own API as the profile`() = runBlocking {
        val kidsUser = signIn(kids)
        assertTrue(manager.open("srv-1", kidsUser.userId))
        val session = manager.session.value!!
        val api = session.api
        assertTrue(api is SiloTripwire)
        assertNull(api.baseUrl)
        assertNull(api.accessToken)
        assertEquals("dev-1", api.deviceInfo.id)
        val before = silo.seen.size
        assertTrue(runCatching { api.userApi.getCurrentUser() }.exceptionOrNull() is SiloTripwireException)
        val picture = runCatching { api.imageApi.getItemImageUrl(UUID.randomUUID(), ImageType.PRIMARY) }
        assertTrue(picture.exceptionOrNull() is SiloTripwireException)
        assertEquals("nothing reached the network", before, silo.seen.size)
        assertEquals(2, SiloTripwire.trips.size)

        val answer = session.silo!!.get("/api/v2/catalog?limit=1")
        assertTrue(answer.toString().contains("/api/v2/catalog"))
        val read = silo.seen.last()
        assertEquals(stored().single().accessToken, read.bearer)
        assertEquals("p-kids", read.profileId)
        assertEquals(silo.proofFor(read.bearer!!), read.profileToken)
        assertEquals("dev-1", read.deviceId)
        assertEquals(UUID.fromString(kidsUser.userId), session.silo!!.userId)
    }

    @Test
    fun `a Jellyfin profile is untouched, and a Silo profile without a session does not open`() = runBlocking {
        val anna = signIn()
        store.updateData { it.copy(nixieSilo = emptyList()) }
        assertFalse(manager.open("srv-1", anna.userId))
        assertNull(manager.session.value)
        assertFalse(store.data.value.nixieSignedIn(store.data.value.users.single()))
    }

    @Test
    fun `a 401 gets one refresh and one replay, and the rotated pair is kept`() = runBlocking {
        val anna = signIn()
        manager.open("srv-1", anna.userId)
        val old = stored().single()
        silo.liveAccess.clear() // Silo no longer takes the access token
        manager.session.value!!.silo!!.get("/api/v2/home/sections")
        assertEquals(1, silo.refreshes.get())
        val renewed = stored().single()
        assertTrue(renewed.accessToken != old.accessToken && renewed.refreshToken != old.refreshToken)
        val reads = silo.seen.filter { it.path == "/api/v2/home/sections" }
        assertEquals(listOf(old.accessToken, renewed.accessToken), reads.map { it.bearer })
        assertTrue(silo.seen.single { it.path == "/api/v2/auth/refresh" }.body.contains(old.refreshToken!!))
    }

    @Test
    fun `a 401 after the refresh is not replayed again`() = runBlocking {
        val anna = signIn()
        manager.open("srv-1", anna.userId)
        silo.routes["GET /api/v2/home/sections"] = { FakeSilo.problem(401, "profile_token_required") }
        val profile = manager.session.value!!.silo!!
        val e = runCatching { profile.get("/api/v2/home/sections") }.exceptionOrNull() as SiloError
        assertEquals(SiloFailure.Refused, e.failure)
        assertEquals(2, silo.count("GET /api/v2/home/sections"))
        assertEquals(1, silo.refreshes.get())
    }

    @Test
    fun `requests that all meet a 401 at once refresh once`() = runBlocking {
        val anna = signIn()
        manager.open("srv-1", anna.userId)
        val profile = manager.session.value!!.silo!!
        silo.liveAccess.clear()
        silo.refreshDelayMs = 300
        val reads = List(6) { async(Dispatchers.IO) { profile.get("/api/v2/catalog?n=$it") } }
        reads.awaitAll()
        assertEquals(1, silo.refreshes.get())
        assertEquals(1, silo.count("POST /api/v2/auth/refresh"))
    }

    @Test
    fun `a token at 80 percent of its life is refreshed before the request`() = runBlocking {
        val anna = signIn()
        manager.open("srv-1", anna.userId)
        val issued = stored().single().accessIssuedAt!!
        sessions.now = { issued + 800_000 } // 900 s token, 800 s gone
        manager.session.value!!.silo!!.get("/api/v2/catalog")
        val order = silo.seen.map { "${it.method} ${it.path}" }
        assertEquals(listOf("POST /api/v2/auth/refresh", "GET /api/v2/catalog"), order.takeLast(2))
        assertEquals(stored().single().accessToken, silo.seen.last().bearer)
    }

    @Test
    fun `a caller that gives up keeps nobody from the new pair`() = runBlocking {
        val anna = signIn()
        manager.open("srv-1", anna.userId)
        val profile = manager.session.value!!.silo!!
        val old = stored().single()
        silo.liveAccess.clear()
        silo.refreshDelayMs = 500
        val caller = launch(Dispatchers.IO) { profile.get("/api/v2/catalog") }
        waitFor("the refresh asked") { silo.seen.any { it.path == "/api/v2/auth/refresh" } }
        caller.cancel() // the page was left while the refresh was on its way
        waitFor("the new pair kept") { stored().singleOrNull()?.accessToken != old.accessToken }
        silo.refreshDelayMs = 0
        profile.get("/api/v2/catalog")
        assertEquals("no second refresh: the spent token was never sent again", 1, silo.refreshes.get())
        assertEquals(stored().single().accessToken, silo.seen.last().bearer)
    }

    @Test
    fun `a refused refresh ends the session, says so, and the profile stays listed`() = runBlocking {
        val anna = signIn()
        manager.open("srv-1", anna.userId)
        val ended = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { sessions.ended.first() }
        silo.liveAccess.clear()
        silo.liveRefresh = null // the refresh token was spent elsewhere, or the session revoked
        val e = runCatching { manager.session.value!!.silo!!.get("/api/v2/catalog") }.exceptionOrNull() as SiloError
        assertEquals(SiloFailure.Refused, e.failure)
        assertEquals("no_session", e.code)
        assertTrue(stored().isEmpty())
        assertEquals("srv-1", withTimeout(2_000) { ended.await() })
        val user = store.data.value.users.single()
        assertNotNull(user.nixieSilo)
        assertFalse(store.data.value.nixieSignedIn(user))
    }

    @Test
    fun `a busy refresh keeps the tokens for the next try`() = runBlocking {
        val anna = signIn()
        manager.open("srv-1", anna.userId)
        val old = stored().single()
        silo.liveAccess.clear()
        silo.routes["POST /api/v2/auth/refresh"] = { FakeSilo.Answer(503, "{}", mapOf("Retry-After" to "1")) }
        val e = runCatching { manager.session.value!!.silo!!.get("/api/v2/catalog") }.exceptionOrNull() as SiloError
        assertEquals(SiloFailure.Busy, e.failure)
        assertEquals(old, stored().single())
    }

    @Test
    fun `signing out one profile keeps the account's session for the other, the last one ends it on Silo`() =
        runBlocking {
            val anna = signIn()
            val kidsUser = signIn(kids)
            val token = stored().single().accessToken
            manager.open("srv-1", kidsUser.userId)
            manager.signOut()
            assertEquals(1, stored().size)
            assertNull(store.data.value.users.single { it.userId == kidsUser.userId }.nixieSilo)
            assertTrue(silo.seen.none { it.path == "/api/v2/auth/logout" && it.bearer == token })

            manager.open("srv-1", anna.userId)
            manager.removeFromDevice()
            assertTrue(stored().isEmpty())
            waitFor("the session ended on Silo") { loggedOut(token) }
            assertTrue("no Jellyfin sign-out", silo.seen.none { it.path.contains("Sessions", ignoreCase = true) })
        }

    @Test
    fun `the stored session survives the accounts file and never prints a token`() = runBlocking {
        signIn(kids)
        val json = Json { ignoreUnknownKeys = true }
        val text = json.encodeToString(AccountState.serializer(), store.data.value)
        val back = json.decodeFromString(AccountState.serializer(), text)
        assertEquals(store.data.value.nixieSilo, back.nixieSilo)
        assertEquals(store.data.value.users, back.users)
        val shown = back.toString()
        assertFalse(shown.contains(back.nixieSilo.single().accessToken))
        assertFalse(shown.contains(back.nixieSilo.single().refreshToken!!))
        assertFalse(shown.contains(back.users.single().nixieSilo!!.profileToken!!))
        // a file from before TV 1.1 reads with no Silo sessions
        val old = json.decodeFromString(AccountState.serializer(), """{"servers":[],"users":[]}""")
        assertTrue(old.nixieSilo.isEmpty())
    }

    @Test
    fun `a refresh is due at 80 percent of the life or the last minute, never without a refresh token`() {
        val s = StoredSiloSession(
            "s",
            "a",
            "http://x",
            "t",
            "r",
            accessExpiresAt = 1_000_000,
            accessIssuedAt = 100_000,
            deviceId = "d",
        )
        assertFalse(s.refreshDue(819_999))
        assertTrue(s.refreshDue(820_000))
        assertTrue(s.copy(accessIssuedAt = null).refreshDue(950_000))
        assertFalse(s.copy(accessIssuedAt = null).refreshDue(900_000))
        assertFalse(s.copy(refreshToken = null).refreshDue(999_000))
        assertFalse(s.copy(accessExpiresAt = null).refreshDue(999_000))
    }

    @Test
    fun `a Silo request with no stored session is refused with no request`() = runBlocking {
        val anna = signIn()
        manager.open("srv-1", anna.userId)
        val profile = manager.session.value!!.silo!!
        store.updateData { it.copy(nixieSilo = emptyList()) }
        val before = silo.seen.size
        try {
            profile.get("/api/v2/catalog")
            fail("no session")
        } catch (e: SiloError) {
            assertEquals("no_session", e.code)
        }
        assertEquals(before, silo.seen.size)
    }
}
