// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.settings.PreferencesFailure
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferences
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import java.net.ConnectException
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.JellyfinOptions
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.ApiClientFactory
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.client.HttpMethod
import org.jellyfin.sdk.api.client.RawResponse
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.sockets.SocketApi
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * TV 1.2 (the TV 1.1.1 sound review's Minor 5 and its missing test): why Settings got no audio and subtitle preferences
 * from a Jellyfin server. A refusal (an HTTP error the SDK raises as [InvalidStatusException]) or an answer without the
 * user's configuration is the server's own word; no answer, or a gateway's 502, 503 or 504, is a server not reached.
 */
class PreferencesFailureTest {

    /** What the fake server does with `Users/Me`; the same for every read of one test step. */
    private class Server(private val reply: () -> RawResponse) : ApiClientFactory {
        // The repository's own read as the session opens may still be adding while the test reads the list: a
        // synchronized list's iteration isn't guarded and threw ConcurrentModificationException now and then.
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()

        override fun create(
            baseUrl: String?,
            accessToken: String?,
            clientInfo: ClientInfo,
            deviceInfo: DeviceInfo,
            httpClientOptions: HttpClientOptions,
            socketConnectionFactory: SocketConnectionFactory,
        ): ApiClient = object : ApiClient() {
            override var baseUrl: String? = baseUrl
            override var accessToken: String? = accessToken
            override var clientInfo: ClientInfo = clientInfo
            override var deviceInfo: DeviceInfo = deviceInfo
            override val httpClientOptions: HttpClientOptions = httpClientOptions
            override val webSocket: SocketApi get() = error("no sockets here")

            override fun update(
                baseUrl: String?,
                accessToken: String?,
                clientInfo: ClientInfo,
                deviceInfo: DeviceInfo,
            ) = Unit

            override suspend fun request(
                method: HttpMethod,
                pathTemplate: String,
                pathParameters: Map<String, Any?>,
                queryParameters: Map<String, Any?>,
                requestBody: Any?,
            ): RawResponse {
                asked += pathTemplate
                return reply()
            }
        }
    }

    private class MemoryStore(start: AccountState) : DataStore<AccountState> {
        override val data = MutableStateFlow(start)

        override suspend fun updateData(transform: suspend (t: AccountState) -> AccountState): AccountState =
            transform(data.value).also { data.value = it }
    }

    /** One read's outcome: the preferences it returned and the repository's failure after it. */
    private data class Read(val preferences: ServerPreferences?, val lastFailure: PreferencesFailure?)

    /**
     * A signed-in Jellyfin session whose server answers [reply], and its preferences read once. The repository reads them
     * once by itself as the session opens, with the same answer, so the order of the two reads doesn't matter.
     */
    private fun read(reply: () -> RawResponse): Read = runBlocking {
        val server = Server(reply)
        val stored = StoredServer("s1", "Home", "http://home.invalid", "10.10.7", lastUsedAt = 0)
        val user = StoredUser("s1", USER.toString(), "anna", null, "t", lastUsedAt = 0)
        val accounts = AccountRepository(MemoryStore(AccountState(servers = listOf(stored), users = listOf(user))))
        val jellyfin = Jellyfin(
            JellyfinOptions(
                context = ContextWrapper(null),
                clientInfo = ClientInfo("Nixie for TV", "test"),
                deviceInfo = DeviceInfo(id = "install", name = "Test TV"),
                apiClientFactory = server,
                socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
                minimumServerVersion = Jellyfin.minimumVersion,
            ),
        )
        val sessions = SessionManager(jellyfin, accounts, Authenticator(jellyfin))
        check(sessions.open("s1", USER.toString()))
        val repository = ServerPreferencesRepository(sessions)
        val preferences = repository.refresh()
        assertEquals(listOf("/Users/Me"), server.asked.distinct())
        Read(preferences, repository.lastFailure)
    }

    private fun json(body: String) =
        RawResponse(body.toByteArray(), 200, mapOf("content-type" to listOf("application/json")))

    @Test
    fun `a refusal from Jellyfin is told as a refusal`() {
        for (status in listOf(401, 403, 404, 500)) {
            val read = read { throw InvalidStatusException(status) }
            assertNull(read.preferences)
            assertEquals("$status", PreferencesFailure.Refused, read.lastFailure)
        }
    }

    @Test
    fun `a gateway's 502, 503 or 504 and no answer at all are a server not reached`() {
        for (status in listOf(502, 503, 504)) {
            val read = read { throw InvalidStatusException(status) }
            assertEquals("$status", PreferencesFailure.Unreachable, read.lastFailure)
        }
        assertEquals(
            PreferencesFailure.Unreachable,
            read { throw ConnectException("Connection refused") }.lastFailure,
        )
    }

    @Test
    fun `an answer without the user's configuration is the server's, not an unreachable server`() {
        val read = read { json("""{"Id":"$USER","Name":"anna"}""") }
        assertNull(read.preferences)
        assertEquals(PreferencesFailure.Refused, read.lastFailure)
    }

    @Test
    fun `an answer with the configuration gives the preferences and no failure`() {
        val read = read { json("""{"Id":"$USER","Name":"anna","Configuration":$CONFIGURATION}""") }
        assertEquals("jpn", read.preferences?.audioLanguage)
        assertNull(read.lastFailure)
    }

    private companion object {
        val USER: UUID = UUID.nameUUIDFromBytes("anna".toByteArray())

        const val CONFIGURATION = """{"AudioLanguagePreference":"jpn","PlayDefaultAudioTrack":true,
            "SubtitleLanguagePreference":"","DisplayMissingEpisodes":false,"GroupedFolders":[],"SubtitleMode":"Smart",
            "DisplayCollectionsView":false,"EnableLocalPassword":false,"OrderedViews":[],"LatestItemsExcludes":[],
            "MyMediaExcludes":[],"HidePlayedInLatest":true,"RememberAudioSelections":true,
            "RememberSubtitleSelections":true,"EnableNextEpisodeAutoPlay":true}"""
    }
}
