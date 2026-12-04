// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.AgeLimit
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.FolderRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.SearchRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsState
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.mbustos27.nixie.tv.data.search.NixieSearch
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.JellyfinOptions
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.ApiClientFactory
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo

/**
 * TV 1.1 (C): a Silo profile signed in on [FakeSilo] (its routes are each test's), and Glacier's own repositories on
 * that session, as the app makes them: a screen's call goes through the repository's `// Nixie:` hook. [close] ends it.
 * Every call that reaches the Jellyfin client is in [trips], `GET /Users/Me` included (the review's Major 3: the age
 * filter's). The server preferences (stream E's, which read the user configuration when a session opens) are made on
 * a manager with no session, so only what a test walks can trip.
 */
internal class SiloDetailsBed(
    /** Signs in elsewhere (the live check: the QA server), as the account's primary profile; null: on [silo]. */
    private val live: (suspend (SiloSessions) -> Pair<String, String>)? = null,
    /**
     * The profile's age limit (the review's Major 3): the profile's own protection here, and Silo's own for the
     * profile (`max_content_rating`, `max_advisory_age`, `is_child` in `GET profiles`); null: none.
     */
    private val ageLimit: AgeLimit? = null,
) : AutoCloseable {
    val silo = FakeSilo()
    private val folder: File = Files.createTempDirectory("nixie-silo-details").toFile()
    private val accounts = AccountRepository(MemoryStore(AccountState()))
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
    val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), sessions)
    val parental = ParentalControl(accounts, manager)
    private val ages = AgeFilter(manager, parental)
    private val noSession =
        SessionManager(jellyfin, AccountRepository(MemoryStore(AccountState())), Authenticator(jellyfin))
    val details = DetailRepository(
        manager,
        ages,
        ServerPreferencesRepository(noSession),
        FolderRepository(manager, ages, SettingsRepository(MemoryStore(SettingsState()), manager)),
    )
    val search = SearchRepository(manager, ages)
    val nixieSearch = NixieSearch(manager, ages)

    init {
        SiloTripwire.trips.clear()
        SiloSearch.forget()
        SiloDetails.forget()
        runBlocking {
            live?.let { signIn ->
                val (serverId, userId) = signIn(sessions)
                check(manager.open(serverId, userId))
                return@runBlocking
            }
            val server = ServerInfo("srv-1", "Home Silo", silo.address, null)
            val tokens = SiloAuth(
                SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "TV")),
            ).login("a", "b")
            val user = sessions.signIn(
                server,
                tokens,
                SiloAccount("acct-1", "anna", false),
                "dev-1",
                SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true),
                null,
            )
            ageLimit?.let { limit ->
                silo.routes["GET /api/v2/profiles"] = {
                    val main = """"id":"p-main","name":"Anna","has_pin":false,"is_primary":true,"is_child":true"""
                    val rules = """"max_content_rating":"PG-13","max_advisory_age":${limit.age}"""
                    FakeSilo.Answer(200, """{"items":[{$main,$rules}]}""")
                }
                accounts.updateProtection("srv-1", user.userId) { it.copy(maxAge = limit) }
            }
            check(manager.open("srv-1", user.userId))
            if (ageLimit != null) withTimeout(5_000) { parental.lock.first { it.protection.restricts } }
        }
    }

    /** The signed-in profile's Silo session. */
    val session: SiloSession get() = manager.session.value!!.silo!!

    /** A title's, season's or person's UUID as the app holds it. */
    fun id(kind: SiloIdKind, native: String) = session.ids.remember(kind, native)

    /** GETs of Silo's API the app made, "path?query", sign-in and system reads left out. */
    fun reads(): List<String> = silo.seen
        .filter { it.method == "GET" && it.path.startsWith("/api/v2/") }
        .filterNot { it.path.startsWith("/api/v2/system/") || it.path == "/api/v2/account/me" }
        .map { it.path + (it.query?.let { q -> "?$q" } ?: "") }

    /** Every call that reached the Jellyfin client this test. */
    fun trips(): List<String> = SiloTripwire.trips.toList()

    /** Answers GET [path] with [body] (200). */
    fun answer(path: String, body: String) {
        silo.routes["GET $path"] = { FakeSilo.Answer(200, body) }
    }

    override fun close() {
        silo.close()
        folder.deleteRecursively()
        SiloTripwire.trips.clear()
        SiloSearch.forget()
        SiloDetails.forget()
    }

    private class MemoryStore<T>(start: T) : DataStore<T> {
        override val data = MutableStateFlow(start)
        private val writing = Mutex()

        override suspend fun updateData(transform: suspend (t: T) -> T): T =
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
}
