// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.StartChoice
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeScreenRepository
import io.github.glacier_jellyfin.androidtv.core.data.profileChoice
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.mbustos27.nixie.tv.data.watchnext.WatchNextOwner
import io.github.mbustos27.nixie.tv.data.watchnext.WatchNextProfiles
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1 (F, the owner's "TV only", 2026-12-04): on TV a Silo PIN profile asks its PIN again after every app restart.
 * The process start ([SiloMoveOver.run]) drops the PIN profiles' proofs, and only those: the account's session stays,
 * and a profile without a PIN still opens straight away. Until the PIN is given, nothing goes to Silo as that profile:
 * no session opens and the launcher's rows are empty.
 */
class SiloPinRestartTest {
    private class MemoryStore(start: AccountState) : DataStore<AccountState> {
        override val data = MutableStateFlow(start)
        private val writing = Mutex()

        override suspend fun updateData(transform: suspend (t: AccountState) -> AccountState): AccountState =
            writing.withLock { transform(data.value).also { data.value = it } }
    }

    private object NoClients : ApiClientFactory {
        override fun create(
            baseUrl: String?,
            accessToken: String?,
            clientInfo: ClientInfo,
            deviceInfo: DeviceInfo,
            httpClientOptions: HttpClientOptions,
            socketConnectionFactory: SocketConnectionFactory,
        ): ApiClient = error("no Jellyfin client on a Silo session")
    }

    private val silo = FakeSilo()
    private val folder: File = Files.createTempDirectory("nixie-silo-pin-restart").toFile()
    private val accounts = AccountRepository(MemoryStore(AccountState()))
    private val sessions = SiloSessions(accounts, SiloClientFactory(SiloClient.http(), "Living room TV")) { folder }
    private val profiles = SiloProfiles(sessions, accounts)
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
    private val main = SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true)
    private val kids = SiloProfileInfo("p-kids", "Kids", hasPin = true, isPrimary = false)
    private val kidsListed = SiloListed("srv-1", "acct-1", kids)

    @After
    fun tearDown() {
        silo.close()
        folder.deleteRecursively()
    }

    /** Signed in as Anna (no PIN), then the Kids profile opened with its PIN, as a run of the app leaves them. */
    private suspend fun aRunOfTheApp(): Pair<StoredUser, StoredUser> {
        val anna = sessions.signIn(
            ServerInfo("srv-1", "Home Silo", silo.address, null),
            SiloAuth(SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "TV"))).login("anna", "pw"),
            SiloAccount("acct-1", "anna", false),
            "dev-1",
            main,
            null,
        )
        val check = profiles.verifyPin(kidsListed, "1234")
        assertTrue(check is SiloPinCheck.Granted)
        val kidsUser = profiles.choose(kidsListed, (check as SiloPinCheck.Granted).proof)
        assertTrue("the run itself opens Kids", manager.open("srv-1", kidsUser.userId))
        manager.leave()
        return anna to kidsUser
    }

    private suspend fun user(userId: String) = accounts.current().users.single { it.userId == userId }

    @Test
    fun `after a restart the PIN profile asks its PIN, the profile without one opens straight away`() = runBlocking {
        val (anna, kidsUser) = aRunOfTheApp()
        assertFalse(user(kidsUser.userId).nixieSilo!!.needsPin)

        val start = SiloMoveOver(accounts) // a new process
        start.run()

        assertEquals(1, start.pinProofsDropped)
        val state = accounts.current()
        assertTrue("Kids needs its PIN", state.nixieSiloNeedsPin(user(kidsUser.userId)))
        assertFalse("Anna doesn't", state.nixieSiloNeedsPin(user(anna.userId)))
        assertTrue("the account's session stays", state.nixieSilo.any { it.accountId == "acct-1" })
        val shown = state.nixieProfilesFor("srv-1", null, null)
        assertEquals(
            "the start opens Anna; for Kids it shows the profiles with the PIN asked",
            listOf(StartChoice.Open(anna.userId), StartChoice.Focus(kidsUser.userId)),
            listOf(profileChoice(anna.userId, shown), profileChoice(kidsUser.userId, shown)),
        )
        assertTrue(shown.single { it.userId == kidsUser.userId }.nixieSiloPin)
        assertTrue("Anna opens with no new sign-in", manager.open("srv-1", anna.userId))

        // the right PIN opens Kids again, and this process asks no more
        val again = profiles.verifyPin(kidsListed, "1234") as SiloPinCheck.Granted
        profiles.choose(kidsListed, again.proof)
        start.run()
        assertFalse("once per process", accounts.current().nixieSiloNeedsPin(user(kidsUser.userId)))
        assertTrue(manager.open("srv-1", kidsUser.userId))
    }

    @Test
    fun `no request goes to Silo as the PIN profile before its PIN, and its launcher rows are empty`() = runBlocking {
        val (_, kidsUser) = aRunOfTheApp()
        SiloMoveOver(accounts).run()
        val before = silo.seen.size

        assertFalse("no session opens for Kids", manager.open("srv-1", kidsUser.userId))
        val owner = object : WatchNextProfiles {
            override val ownerKeys = flowOf<String?>(WatchNextOwner.key(kidsUser))

            override suspend fun owner() = WatchNextOwner.of(accounts.current(), WatchNextOwner.key(kidsUser))

            override suspend fun settingsOf(user: StoredUser) = ProfileSettings()

            override fun record(serverId: String, userId: String) = Unit
        }
        val rows = HomeScreenRepository(jellyfin, accounts, owner, sessions).load()!!
        assertTrue(
            "the launcher's rows go",
            rows.continueWatching.isEmpty() && rows.recentlyAdded.isEmpty() && rows.recentReleases.isEmpty(),
        )
        val asKids = silo.seen.drop(before).filter { it.profileId == "p-kids" }
        assertEquals("nothing as Kids before its PIN", emptyList<String>(), asKids.map { "${it.method} ${it.path}" })
    }
}
