// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.PinHash
import io.github.glacier_jellyfin.androidtv.core.data.Protection
import io.github.glacier_jellyfin.androidtv.core.data.StartChoice
import io.github.glacier_jellyfin.androidtv.core.data.StartMode
import io.github.glacier_jellyfin.androidtv.core.data.StartProfile
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.profilesFor
import io.github.glacier_jellyfin.androidtv.core.data.startChoice
import io.github.glacier_jellyfin.androidtv.core.jellyfin.PublicUser
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1 (E): "Who's watching" on Silo. The account's profiles are listed with its one session (no new sign-in); a PIN
 * is Silo's to check, sent once per press and never repeated (five wrong ones lock the profile, and that lockout holds
 * nothing else); a picked profile is kept beside its account's session; TV 1.0.2's handoff servers move over once.
 */
class SiloProfilesTest {

    private class MemoryStore(start: AccountState) : DataStore<AccountState> {
        override val data = MutableStateFlow(start)
        private val writing = Mutex()

        override suspend fun updateData(transform: suspend (t: AccountState) -> AccountState): AccountState =
            writing.withLock { transform(data.value).also { data.value = it } }
    }

    private val silo = FakeSilo()
    private val folder: File = Files.createTempDirectory("nixie-silo-profiles").toFile()
    private val store = MemoryStore(AccountState())
    private val accounts = AccountRepository(store)
    private val sessions = SiloSessions(accounts, SiloClientFactory(SiloClient.http(), "Living room TV")) { folder }
    private val profiles = SiloProfiles(sessions, accounts)
    private val server get() = ServerInfo("srv-1", "Home Silo", silo.address, null)
    private val account = SiloAccount("acct-1", "anna", false)
    private val main = SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true)
    private val kids = SiloProfileInfo("p-kids", "Kids", hasPin = true, isPrimary = false)
    private val key = StoredSiloSession.keyOf("srv-1", "acct-1")

    @After
    fun tearDown() {
        silo.close()
        folder.deleteRecursively()
    }

    private suspend fun signIn() = sessions.signIn(
        server,
        SiloAuth(SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "TV"))).login("anna", "pw"),
        account,
        "dev-1",
        main,
        null,
    )

    @Test
    fun `the account's profiles are listed with its session, as the account (no profile headers)`() = runBlocking {
        signIn()
        val listed = profiles.listed("srv-1")!!
        assertEquals(listOf("p-main", "p-kids"), listed.map { it.profile.id })
        assertEquals(SiloIds.profileUser("acct-1", "p-kids").toString(), listed[1].userId)
        val asked = silo.seen.single { it.path == "/api/v2/profiles" }
        assertNull("listing acts as the account, not a profile", asked.profileId)
        assertEquals(emptyList<SiloListed>(), profiles.listed("srv-other"))
        assertEquals("no request for a server with no session", 1, silo.count("GET /api/v2/profiles"))
    }

    @Test
    fun `a listing met by a 401 is refreshed once and asked once more`() = runBlocking {
        signIn()
        silo.liveAccess.clear() // the access token is no longer taken; the refresh token still is
        assertEquals(2, profiles.list(key).size)
        assertEquals(1, silo.refreshes.get())
        assertEquals(2, silo.count("GET /api/v2/profiles"))
    }

    @Test
    fun `the right PIN gives the profile's proof, a wrong one says so, each sent once`() = runBlocking {
        signIn()
        val right = profiles.verifyPin(SiloListed("srv-1", "acct-1", kids), "1234")
        assertTrue(right is SiloPinCheck.Granted && right.proof.startsWith("pt-kids"))
        assertEquals(SiloPinCheck.Wrong, profiles.verifyPin(SiloListed("srv-1", "acct-1", kids), "0000"))
        assertEquals(2, silo.count("POST /api/v2/profiles/p-kids/verify-pin"))
        assertFalse("the proof is never in toString", right.toString().contains("pt-kids"))
    }

    @Test
    fun `a locked profile says how long, is asked once, and holds nothing else of the account`() = runBlocking {
        signIn()
        silo.routes["POST /api/v2/profiles/p-kids/verify-pin"] = {
            FakeSilo.problem(429, "rate_limited").copy(headers = mapOf("Retry-After" to "287"))
        }
        val locked = profiles.verifyPin(SiloListed("srv-1", "acct-1", kids), "1234")
        assertEquals(SiloPinCheck.Locked(287_000), locked)
        assertEquals("never asked again by itself", 1, silo.count("POST /api/v2/profiles/p-kids/verify-pin"))
        // the lockout is the profile's own: the account's next read goes out at once
        val began = System.nanoTime()
        profiles.list(key)
        assertTrue("no pause held for the account", (System.nanoTime() - began) / 1_000_000 < 2_000)
    }

    @Test
    fun `a lockout with no Retry-After lasts Silo's five minutes`() = runBlocking {
        signIn()
        silo.routes["POST /api/v2/profiles/p-kids/verify-pin"] = { FakeSilo.problem(429, "rate_limited") }
        assertEquals(SiloPinCheck.Locked(300_000), profiles.verifyPin(SiloListed("srv-1", "acct-1", kids), "1234"))
    }

    @Test
    fun `a PIN check met by a 401 is never replayed`() = runBlocking {
        signIn()
        silo.liveAccess.clear()
        val check = profiles.verifyPin(SiloListed("srv-1", "acct-1", kids), "1234")
        assertTrue(check is SiloPinCheck.Failed && check.failure == SiloFailure.Refused)
        assertEquals(1, silo.count("POST /api/v2/profiles/p-kids/verify-pin"))
    }

    @Test
    fun `a PIN check with no session asks for a sign-in, with no request`() = runBlocking {
        assertEquals(SiloPinCheck.SignedOut, profiles.verifyPin(SiloListed("srv-1", "acct-1", kids), "1234"))
        assertTrue(silo.seen.isEmpty())
    }

    @Test
    fun `a picked profile is kept beside its account's session, with its proof and this TV's PIN`() = runBlocking {
        signIn()
        val kidsId = SiloIds.profileUser("acct-1", "p-kids").toString()
        val pin = PinHash("salt", "hash", 1)
        store.updateData { s ->
            s.copy(
                users = s.users + StoredUser("srv-1", kidsId, "Kids", null, "layer-token", pin = pin, lastUsedAt = 0),
            )
        }
        val user = profiles.choose(SiloListed("srv-1", "acct-1", kids), "pt-kids")
        assertEquals(StoredSiloProfile("acct-1", "p-kids", "pt-kids", primary = false, hasPin = true), user.nixieSilo)
        assertNull("a layer token is never kept", user.accessToken)
        assertEquals(pin, user.pin)
        assertEquals("one session for the account", 1, store.data.value.nixieSilo.size)
        assertTrue(store.data.value.nixieSignedIn(user))
    }

    // ---- "Who's watching"'s list

    private val silo1 = StoredServer(
        "srv-1",
        "Home Silo",
        "http://silo.invalid",
        null,
        0,
        siloUrl = "http://silo.invalid",
    )
    private val session1 = StoredSiloSession("srv-1", "acct-1", "http://silo.invalid", "a", "r", deviceId = "d")

    @Test
    fun `on Jellyfin the list is Glacier's own`() {
        val jf = StoredServer("jf", "Jellyfin", "http://jf.invalid", "10.11.0", 0)
        val user = StoredUser("jf", UUID(0, 1).toString(), "ann", null, "token", lastUsedAt = 0)
        val state = AccountState(servers = listOf(jf), users = listOf(user))
        val public = listOf(PublicUser(UUID(0, 2), "bob", null))
        assertEquals(state.profilesFor("jf", public), state.nixieProfilesFor("jf", public, null))
    }

    @Test
    fun `on Silo the accounts' profiles are signed in through their session, Silo's PIN profiles locked`() {
        val kept = StoredUser(
            "srv-1",
            SiloIds.profileUser("acct-1", "p-main").toString(),
            "Anna",
            null,
            null,
            lastUsedAt = 5,
            nixieSilo = StoredSiloProfile("acct-1", "p-main", primary = true),
        )
        val other = StoredUser(
            "srv-1",
            SiloIds.profileUser("acct-2", "q").toString(),
            "Old",
            null,
            null,
            lastUsedAt = 1,
        )
        val state = AccountState(servers = listOf(silo1), users = listOf(kept, other), nixieSilo = listOf(session1))
        val listed = listOf(SiloListed("srv-1", "acct-1", main), SiloListed("srv-1", "acct-1", kids))
        val shown = state.nixieProfilesFor("srv-1", null, listed)
        assertEquals(listOf("Anna", "Kids", "Old"), shown.map { it.name })
        assertEquals(listOf(true, true, false), shown.map { it.isSignedIn })
        assertEquals(listOf(false, true, false), shown.map { it.nixieSiloPin })
        assertEquals(listOf(false, true, false), shown.map { it.pinLocked })
        // without Silo's list (the start, from what is saved): the kept profile opens on its account's session
        val saved = state.nixieProfilesFor("srv-1", null, null)
        assertEquals(listOf(true, false), saved.map { it.isSignedIn })
        // and "the last profile" counts it, though it has no Jellyfin token
        val last = state.copy(startProfile = StartProfile(mode = StartMode.Last))
        assertEquals(StartChoice.Open(kept.userId), last.startChoice("srv-1", saved))
    }

    @Test
    fun `a kept PIN profile opens with its proof, and asks its PIN by Silo once its proof went with a replaced session`() {
        val kidsUser = StoredUser(
            "srv-1",
            SiloIds.profileUser("acct-1", "p-kids").toString(),
            "Kids",
            null,
            null,
            lastUsedAt = 5,
            nixieSilo = StoredSiloProfile("acct-1", "p-kids", "pt", primary = false, hasPin = true),
        )
        val state = AccountState(servers = listOf(silo1), users = listOf(kidsUser), nixieSilo = listOf(session1))
        val kept = state.nixieProfilesFor("srv-1", null, null).single()
        assertTrue(kept.isSignedIn && !kept.pinLocked && !kept.nixieSiloPin)
        assertEquals(StartChoice.Open(kidsUser.userId), state.startChoice("srv-1", listOf(kept)))
        // another sign-in of the account replaced the session: the proof went (S0's nixieSiloNeedsPin)
        val gone = state.copy(users = listOf(kidsUser.copy(nixieSilo = kidsUser.nixieSilo!!.copy(profileToken = null))))
        val asks = gone.nixieProfilesFor("srv-1", null, null).single()
        assertTrue(asks.isSignedIn && asks.pinLocked && asks.nixieSiloPin)
        assertEquals(StartChoice.Focus(kidsUser.userId), gone.startChoice("srv-1", listOf(asks)))
        // Silo's list says the same: a PIN profile with no proof here asks, one with its proof doesn't
        val listed = listOf(SiloListed("srv-1", "acct-1", kids))
        assertTrue(gone.nixieProfilesFor("srv-1", null, listed).single().nixieSiloPin)
        assertFalse(state.nixieProfilesFor("srv-1", null, listed).single().nixieSiloPin)
    }

    // ---- TV 1.0.2's handoff users

    private val layer = StoredServer(
        "layer-id",
        "Home",
        "http://127.0.0.1:8296",
        "10.11.0",
        0,
        siloUrl = "http://127.0.0.1:8290/",
    )
    private val jellyfin = StoredServer("jf", "Jellyfin", "http://jf.invalid", "10.11.0", 0)
    private val handoffUser = StoredUser(
        "layer-id", SiloIds.profileUser("acct-1", "p-main").toString(), "Anna", null, "layer-token", lastUsedAt = 3,
        pin = PinHash("s", "h", 1), protection = Protection(pinOnProfileSwitch = true), deviceId = "dev",
    )
    private val jfUser = StoredUser("jf", UUID(0, 9).toString(), "Ben", null, "jf-token", lastUsedAt = 1)

    @Test
    fun `TV 1-0-2's handoff server moves to Silo's own address once, keeping its id, its profiles and their PINs`() {
        val before = AccountState(
            servers = listOf(layer, jellyfin),
            users = listOf(handoffUser, jfUser),
            startProfile = StartProfile(StartMode.Fixed, "layer-id", handoffUser.userId),
        )
        assertEquals(listOf(layer), before.nixieHandoffServers())
        val after = before.withHandoffMovedOver()
        val moved = after.servers.single { it.id == "layer-id" }
        assertEquals("http://127.0.0.1:8290/", moved.address)
        assertTrue(moved.nixieIsSilo)
        val anna = after.users.single { it.serverId == "layer-id" }
        assertNull("the layer token is never sent again", anna.accessToken)
        assertEquals(handoffUser.pin, anna.pin)
        assertEquals(handoffUser.protection, anna.protection)
        assertEquals(before.startProfile, after.startProfile)
        assertEquals("a Jellyfin server is untouched", jfUser, after.users.single { it.serverId == "jf" })
        assertEquals(jellyfin, after.servers.single { it.id == "jf" })
        assertTrue("once only", after.nixieHandoffServers().isEmpty())
        assertEquals(after, after.withHandoffMovedOver())
        // its profile is now a Silo profile that needs Silo's sign-in, once
        assertFalse(after.nixieProfilesFor("layer-id", null, null).single().isSignedIn)
        // a native sign-in at that Silo address keeps the saved server's id
        assertEquals("layer-id", after.nixieSiloServerAt("http://127.0.0.1:8290"))
        assertNull(after.nixieSiloServerAt("http://127.0.0.1:8296"))
    }

    @Test
    fun `the move-over runs once and a native sign-in at the Silo address then keeps the old server`() = runBlocking {
        store.updateData {
            AccountState(
                servers = listOf(layer.copy(siloUrl = silo.address)),
                users = listOf(handoffUser),
            )
        }
        val mover = SiloMoveOver(accounts)
        assertEquals(1, mover.run())
        assertEquals(0, mover.run())
        val id = store.data.value.nixieSiloServerAt(silo.address)!!
        val user = sessions.signIn(
            ServerInfo(id, "Home", silo.address, null),
            SiloAuth(SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "TV"))).login("anna", "pw"),
            account,
            "dev-1",
            main,
            null,
        )
        val state = store.data.value
        assertEquals(listOf("layer-id"), state.servers.map { it.id })
        assertEquals(handoffUser.userId, user.userId)
        assertEquals("the PIN this TV kept stays", handoffUser.pin, user.pin)
        assertTrue(state.nixieSignedIn(user))
        assertTrue("nothing went to a Jellyfin path", silo.seen.all { it.path.startsWith("/api/v2/") })
    }
}
