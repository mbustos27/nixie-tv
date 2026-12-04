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
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
 * TV 1.1 (S0): the seam against the local Silo QA server, from the PC. Opt-in: `NIXIE_LIVE_SILO=1` (it signs in, so it
 * spends one of the account's sign-ins). Nixie's own code talks only to Silo's own API at 127.0.0.1:8290; the check
 * reads the Jellyfin layer at 127.0.0.1:8296 only to compare ids. The accounts file is read, never printed; no token is
 * printed or put in an assertion's message. It checks: a password sign-in kept as the account's session, a read as
 * the profile, a refresh that rotates the refresh token, and that the UUIDs Nixie makes from native ids are the
 * layer's for the titles, libraries, seasons, episodes and the profile's user.
 */
class LiveSiloTest {
    private val folder: File = Files.createTempDirectory("nixie-live-silo").toFile()
    private val http = SiloClient.http()
    private val factory = SiloClientFactory(http, "Nixie for TV live check")
    private val deviceId = "nixie-tv-s0-live-" + UUID.randomUUID().toString().take(8)
    private val auth = SiloAuth(factory.create(NATIVE, deviceId))
    private val store = MemoryStore()
    private val accounts = AccountRepository(store)
    private val sessions = SiloSessions(accounts, factory) { folder }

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

    @Test
    fun `the seam on the QA server - sign-in, a read, a refresh, and the layer's ids`() = runBlocking {
        assumeTrue("set NIXIE_LIVE_SILO=1 to run against the local QA Silo", System.getenv("NIXIE_LIVE_SILO") == "1")
        val (username, password) = credentials()

        val info = auth.systemInfo()
        val verdict = SiloContract.check(info)
        val sameDigest = info.contractDigest.equals(SiloContract.BUILT_AGAINST, true)
        say("system/info: api_major ${info.apiMajor}, verdict $verdict, digest is the one built against: $sameDigest")
        assertEquals(SiloContract.Verdict.Usable, verdict)

        val signedIn = signIn(username, password)
        val silo = manager.session.value!!.silo!!
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        try {
            val read = readAsProfile(silo, mapper)
            refresh(silo)
            val compared = Layer(http).use { layer ->
                layer.signIn(username, password)
                compareIds(layer, silo, mapper, signedIn, read)
            }
            say("ids: $compared of the layer's ids are the ones Nixie makes from native ids")
            assertTrue("at least a few ids compared", compared >= 5)
        } finally {
            manager.signOut() // the account's session ends on Silo (the last profile of it)
        }
    }

    // the accounts file's "user" (a parse failure would quote the file: it is said in words only)
    private fun credentials(): Pair<String, String> {
        val file = File(System.getenv("NIXIE_LIVE_SILO_CREDENTIALS") ?: "F:\\Dev\\silo-qa\\qa-credentials.json")
        val root = runCatching { Json.parseToJsonElement(file.readText().removePrefix("\uFEFF")).jsonObject }
            .getOrElse { throw IllegalStateException("the QA accounts file couldn't be read as JSON") }
        val user = root.getValue("user").jsonObject
        return user.getValue("username").jsonPrimitive.content to user.getValue("password").jsonPrimitive.content
    }

    private class SignedIn(val account: SiloAccount, val profile: SiloProfileInfo)

    private class Read(val libraries: List<SiloLibrary>, val titles: List<SiloCard>)

    // a password sign-in, kept as the account's one session, for its primary profile, then opened
    private suspend fun signIn(username: String, password: String): SignedIn {
        val serverId = auth.serverId()
        val tokens = auth.login(username, password)
        val account = auth.account(tokens.accessToken)
        val profiles = auth.profiles(tokens.accessToken)
        val profile = profiles.firstOrNull { it.isPrimary && !it.hasPin } ?: profiles.first { !it.hasPin }
        val refreshGiven = tokens.refreshToken != null
        val lives = tokens.expiresIn
        say("signed in: ${profiles.size} profile(s), access token for $lives s, refresh token: $refreshGiven")
        val server = ServerInfo(serverId, "QA", NATIVE, null)
        val stored = sessions.signIn(server, tokens, account, deviceId, profile, null)
        assertTrue(manager.open(serverId, stored.userId))
        return SignedIn(account, profile)
    }

    // a read as the profile, mapped into Glacier's models
    private suspend fun readAsProfile(silo: SiloSession, mapper: SiloMapper): Read {
        val libraries = silo.get("/api/v2/user/libraries").obj()["items"]!!
            .siloAs(ListSerializer(SiloLibrary.serializer()))
        val titles = libraries.flatMap { library ->
            val path = "/api/v2/catalog?library_id=${segment(library.id)}&limit=50&image_size=medium"
            silo.get(path).siloAs(SiloPage.serializer(SiloCard.serializer())).items
        }
        say("read as the profile: ${libraries.size} libraries, ${titles.size} titles")
        assertTrue(titles.isNotEmpty())
        assertTrue(titles.map(mapper::item).all { it.posterUrl == null || it.posterUrl!!.startsWith("http") })
        return Read(libraries, titles)
    }

    // a refresh: the refresh token rotates, the new pair is kept and reads; then what Silo does with a spent one
    private suspend fun refresh(silo: SiloSession) {
        val before = store.data.value.nixieSilo.single()
        delay(1_100) // Silo's tokens are JWTs stamped to the second: a same-second refresh hands the same pair back
        val renewed = sessions.refresh(before.key, before)
        val refreshRotated = before.refreshToken != renewed.refreshToken
        val accessRotated = before.accessToken != renewed.accessToken
        assertTrue("the refresh token rotated", refreshRotated)
        silo.get("/api/v2/user/libraries")
        assertTrue("the new pair is the kept one", store.data.value.nixieSilo.single().samePair(renewed))
        say("refreshed: refresh token rotated $refreshRotated, access token rotated $accessRotated, the new pair reads")
        // recorded, not asserted: Nixie never sends a spent token on purpose; the kept pair must still refresh after it
        val spent = runCatching { auth.refresh(before.refreshToken!!) }.exceptionOrNull()
        val refused = spent as? SiloError
        val said = refused?.let { "${it.failure} ${it.status} ${it.code}" } ?: spent?.javaClass?.simpleName
        say("the spent refresh token sent again: ${said ?: "accepted (a new pair)"}")
        delay(1_100)
        val kept = store.data.value.nixieSilo.single()
        val again = runCatching { sessions.refresh(kept.key, kept) }
        say("the kept pair refreshes after that: ${again.isSuccess}")
        assertTrue("the kept pair still refreshes", again.isSuccess)
        silo.get("/api/v2/user/libraries")
    }

    // the layer's ids, read at 8296 with the same account, compared title by title; the count compared
    private suspend fun compareIds(
        layer: Layer,
        silo: SiloSession,
        mapper: SiloMapper,
        who: SignedIn,
        read: Read,
    ): Int {
        var compared = 0
        val user = layer.get("/Users/Me").jsonObject.getValue("Id").jsonPrimitive.content
        assertEquals("the profile's user", uuid(user), SiloIds.profileUser(who.account.id, who.profile.id))
        compared++
        val items = layer.items("/Items?Recursive=true&IncludeItemTypes=Movie,Series&userId=$user")
        for (card in read.titles) {
            val match = items.firstOrNull { it.text("Name") == card.title } ?: continue
            assertEquals(card.title, uuid(match.text("Id")!!), mapper.idOf(card))
            compared++
        }
        val views = layer.items("/Users/$user/Views")
        for (library in read.libraries) {
            val view = views.firstOrNull { it.text("Name") == library.name } ?: continue
            assertEquals(library.name, uuid(view.text("Id")!!), SiloIds.compat(SiloIdKind.Library, library.id))
            compared++
        }
        val show = read.titles.firstOrNull { it.type == "series" } ?: return compared
        return compared + compareSeasons(layer, silo, mapper, show, user)
    }

    // a show's seasons, and the first season's episodes
    private suspend fun compareSeasons(
        layer: Layer,
        silo: SiloSession,
        mapper: SiloMapper,
        show: SiloCard,
        user: String,
    ): Int {
        var compared = 0
        val seasons = silo.get("/api/v2/catalog/series/${segment(show.contentId)}/seasons")
            .siloAs(SiloPage.serializer(SiloSeason.serializer())).items
        val showId = mapper.idOf(show)
        val layerSeasons = layer.items("/Shows/$showId/Seasons?userId=$user")
        for (season in seasons) {
            val match = layerSeasons.firstOrNull { it.number("IndexNumber") == season.seasonNumber } ?: continue
            assertEquals(season.contentId, uuid(match.text("Id")!!), mapper.season(season).id)
            compared++
        }
        val first = seasons.firstOrNull { !it.isSpecials } ?: seasons.firstOrNull() ?: return compared
        val episodes = silo.get("/api/v2/catalog/items/${segment(first.contentId)}/episodes")
            .siloAs(SiloPage.serializer(SiloEpisode.serializer())).items
        val layerEpisodes = layer.items("/Shows/$showId/Episodes?userId=$user&seasonId=${mapper.season(first).id}")
        for (episode in episodes) {
            val match = layerEpisodes.firstOrNull { it.number("IndexNumber") == episode.episodeNumber } ?: continue
            val mapped = mapper.episode(episode, show.contentId, show.title)
            assertEquals(episode.contentId, uuid(match.text("Id")!!), mapped.id)
            compared++
        }
        return compared
    }

    private fun say(line: String) = println("[live silo] $line")

    private fun uuid(text: String): UUID {
        if (text.length != 32) return UUID.fromString(text)
        val parts = listOf(0..7, 8..11, 12..15, 16..19, 20..31).map { text.substring(it) }
        return UUID.fromString(parts.joinToString("-"))
    }

    private fun JsonObject.number(name: String): Int? = this[name]?.jsonPrimitive?.content?.toIntOrNull()

    /** Silo's Jellyfin layer, read only to compare ids. */
    private class Layer(private val http: OkHttpClient) : AutoCloseable {
        private var token: String? = null
        private val client = "MediaBrowser Client=\"Nixie for TV live check\", Device=\"PC\", " +
            "DeviceId=\"nixie-tv-s0-live\", Version=\"1.1\""

        private fun header() = client + (token?.let { ", Token=\"$it\"" } ?: "")

        private fun request(path: String) = Request.Builder().url(COMPAT + path).header("Authorization", header())

        fun signIn(username: String, password: String) {
            val body = buildJsonObject {
                put("Username", username)
                put("Pw", password)
            }.toString().toRequestBody("application/json".toMediaType())
            http.newCall(request("/Users/AuthenticateByName").post(body).build()).execute().use {
                check(it.isSuccessful) { "the layer's sign-in answered ${it.code}" }
                token = Json.parseToJsonElement(it.body.string()).jsonObject.text("AccessToken")
            }
        }

        fun get(path: String) = http.newCall(request(path).build()).execute().use {
            check(it.isSuccessful) { "the layer answered ${it.code} for a read" }
            Json.parseToJsonElement(it.body.string())
        }

        fun items(path: String): List<JsonObject> {
            val items = get(path).jsonObject.getValue("Items").jsonArray
            return items.map { it.jsonObject }
        }

        override fun close() {
            if (token == null) return
            runCatching {
                http.newCall(request("/Sessions/Logout").post(ByteArray(0).toRequestBody()).build()).execute().close()
            }
        }
    }

    private companion object {
        const val NATIVE = "http://127.0.0.1:8290"
        const val COMPAT = "http://127.0.0.1:8296"
    }
}
