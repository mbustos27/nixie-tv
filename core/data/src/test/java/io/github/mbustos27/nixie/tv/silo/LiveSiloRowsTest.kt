// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.LiveTvRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsState
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.mbustos27.nixie.tv.data.HomeStart
import io.github.mbustos27.nixie.tv.data.NixieHomeSettings
import io.github.mbustos27.nixie.tv.data.NixieRowIds
import io.github.mbustos27.nixie.tv.data.NixieSeeAll
import io.github.mbustos27.nixie.tv.data.localNow
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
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
 * TV 1.2 (B6 B7 F5): Home's watchlist and holiday rows and See all against the local Silo QA server, from the PC
 * (native 127.0.0.1:8290 only). Opt-in: `NIXIE_LIVE_SILO=1` (it signs in, so it spends one of the account's sign-ins).
 * Read only: nothing is added to the watchlist or changed. What Silo answers to the routes the rows read, then Home as
 * HomeStart loads it and See all of each row through NixieSeeAll. The accounts file is read, never printed; nothing
 * printed names a title, a token or a picture address: counts and yes/no only.
 */
class LiveSiloRowsTest {
    private val folder: File = Files.createTempDirectory("nixie-live-silo-rows").toFile()
    private val factory = SiloClientFactory(SiloClient.http(), "Nixie for TV live check")
    private val deviceId = "nixie-tv-rows-live-" + UUID.randomUUID().toString().take(8)
    private val auth = SiloAuth(factory.create(NATIVE, deviceId))
    private val accounts = AccountRepository(Memory(AccountState()))
    private val sessions = SiloSessions(accounts, factory) { folder }

    private class Memory<T>(start: T) : DataStore<T> {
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

    private val jellyfin = Jellyfin(
        JellyfinOptions(
            context = ContextWrapper(null),
            clientInfo = ClientInfo("Nixie for TV", "live"),
            deviceInfo = DeviceInfo(id = "install", name = "PC"),
            apiClientFactory = NoClients,
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )
    private val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), sessions)
    private val settings = SettingsRepository(Memory(SettingsState()), manager)
    private val ages = AgeFilter(manager, ParentalControl(accounts, manager))
    private val home = HomeRepository(manager, ages, LiveTvRepository(manager, settings), settings)
    private val seeAll = NixieSeeAll(manager, ages, settings)

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    @Test
    fun `the watchlist and holiday rows and See all on the QA server`() = runBlocking {
        assumeTrue("set NIXIE_LIVE_SILO=1 to run against the local QA Silo", System.getenv("NIXIE_LIVE_SILO") == "1")
        SiloHome.forget()
        SiloTripwire.trips.clear()
        signIn()
        val silo = manager.session.value!!.silo!!
        try {
            routes(silo)
            val now = localNow()
            val p = HomeStart.rows(home, null, NixieHomeSettings(), now).toList().last()
            val extras = p.content.nixieExtras
            val holidays = extras.seasonal.map { row -> "${row.holiday.key} ${row.items.size}" }
            say(
                "Home: settled ${p.settled}, failed ${p.failed}; Continue watching " +
                    "${p.content.continueWatching.size}, Up next ${p.content.upNext.size}, watchlist " +
                    "${extras.watchlist.size}, holiday rows $holidays, See all on ${extras.more.sorted()}",
            )
            assertTrue(p.settled && !p.failed)
            assertTrue("a row is at most ${SiloRows.ROW_MOST}", extras.watchlist.size <= SiloRows.ROW_MOST)
            assertTrue(extras.seasonal.all { it.items.size in SiloRows.FEWEST..SiloRows.ROW_MOST })

            val rows = mapOf(
                NixieRowIds.CONTINUE to p.content.continueWatching,
                NixieRowIds.UP_NEXT to p.content.upNext,
                NixieRowIds.WATCHLIST to extras.watchlist,
            ) + extras.seasonal.associate { NixieRowIds.seasonal(it.holiday) to it.items }
            for ((row, shown) in rows) {
                val all = seeAll.titles(row, now).items
                val first = all.take(shown.size).map { it.id } == shown.map { it.id }
                say("See all $row: ${all.size} titles (Home shows ${shown.size}); Home's are its first $first")
                assertTrue("See all $row holds at least Home's", all.size >= shown.size)
                if (row in extras.more) assertTrue("See all $row holds more than Home", all.size > shown.size)
            }
            say("requests that reached Glacier's Jellyfin client: ${SiloTripwire.trips.size}")
            assertTrue(SiloTripwire.trips.isEmpty())
        } finally {
            manager.signOut() // the account's session ends on Silo
        }
    }

    // what the QA server answers to the routes the rows read: a status, or how many it holds
    private suspend fun routes(silo: SiloSession) {
        val paths = listOf(
            "/api/v2/watchlist?limit=1",
            "/api/v2/sections/seasonal-themes",
            "/api/v2/profile/sections/settings",
        )
        for (path in paths) {
            val answer = runCatching { silo.get(path) }
            val status = answer.exceptionOrNull()?.let { (it as? SiloError)?.status ?: it.javaClass.simpleName }
            say("$path: ${status ?: "answered"}")
        }
    }

    private suspend fun signIn() {
        val (username, password) = credentials()
        val serverId = auth.serverId()
        val tokens = auth.login(username, password)
        val account = auth.account(tokens.accessToken)
        val profiles = auth.profiles(tokens.accessToken)
        val profile = profiles.firstOrNull { it.isPrimary && !it.hasPin } ?: profiles.first { !it.hasPin }
        val stored = sessions.signIn(ServerInfo(serverId, "QA", NATIVE, null), tokens, account, deviceId, profile, null)
        assertEquals(true, manager.open(serverId, stored.userId))
    }

    private fun credentials(): Pair<String, String> {
        val file = File(System.getenv("NIXIE_LIVE_SILO_CREDENTIALS") ?: "F:\\Dev\\silo-qa\\qa-credentials.json")
        val root = runCatching { Json.parseToJsonElement(file.readText().removePrefix("\uFEFF")).jsonObject }
            .getOrElse { throw IllegalStateException("the QA accounts file couldn't be read as JSON") }
        val user = root.getValue("user").jsonObject
        return user.getValue("username").jsonPrimitive.content to user.getValue("password").jsonPrimitive.content
    }

    private fun say(line: String) = println("[live silo rows] $line")

    private companion object {
        const val NATIVE = "http://127.0.0.1:8290"
    }
}
