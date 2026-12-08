// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.AgeLimit
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.Protection
import io.github.glacier_jellyfin.androidtv.core.data.Session
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.settings.DeviceSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.PreferencesFailure
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferences
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsBackup
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsSync
import io.github.glacier_jellyfin.androidtv.core.data.settings.SubtitleMode
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.mbustos27.nixie.tv.data.ServerRemoval
import io.mockk.mockk
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1 (E): the edges on a Silo session. Removing a Silo server ends its native session on Silo and sends nothing to
 * a Jellyfin path; the settings copies stay on this TV; the audio and subtitle preferences are Silo's own (read from the
 * resolved settings, written to the profile); Diagnostics' line says whether Silo's identity is the saved server's.
 */
class SiloEdgesTest {

    private class MemoryStore(start: AccountState) : DataStore<AccountState> {
        override val data = MutableStateFlow(start)
        private val writing = Mutex()

        override suspend fun updateData(transform: suspend (t: AccountState) -> AccountState): AccountState =
            writing.withLock { transform(data.value).also { data.value = it } }
    }

    /** Every Jellyfin client asked for, counted: none may be on a Silo path. */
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
            error("no Jellyfin request on a Silo path")
        }
    }

    private val silo = FakeSilo()
    private val folder: File = Files.createTempDirectory("nixie-silo-edges").toFile()
    private val store = MemoryStore(AccountState())
    private val accounts = AccountRepository(store)
    private val sessions = SiloSessions(accounts, SiloClientFactory(SiloClient.http(), "Living room TV")) { folder }
    private val clients = CountingClients()
    private val jellyfin = Jellyfin(
        JellyfinOptions(
            context = ContextWrapper(null),
            clientInfo = ClientInfo("Nixie for TV", "test"),
            deviceInfo = DeviceInfo(id = "install", name = "Living room TV"),
            apiClientFactory = clients,
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )
    private val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), sessions)

    @After
    fun tearDown() {
        silo.close()
        folder.deleteRecursively()
        SiloTripwire.trips.clear()
    }

    private suspend fun signIn(): StoredUser = sessions.signIn(
        ServerInfo("srv-1", "Home Silo", silo.address, null),
        SiloAuth(SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "TV"))).login("anna", "pw"),
        SiloAccount("acct-1", "anna", false),
        "dev-1",
        SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true),
        null,
    )

    private suspend fun open(): Session {
        val user = signIn()
        assertTrue(manager.open("srv-1", user.userId))
        return manager.session.value!!
    }

    @Test
    fun `removing a Silo server ends its native session on Silo and sends nothing to a Jellyfin path`() = runBlocking {
        open()
        // a profile kept from TV 1.0.2 with a layer token: never sent again, not even to end it
        store.updateData { s ->
            s.copy(
                users = s.users + StoredUser("srv-1", "old", "Old", null, "layer-token", lastUsedAt = 0),
            )
        }
        val removal = ServerRemoval(
            accounts,
            Authenticator(jellyfin),
            manager,
            mockk<SettingsSync>(relaxed = true),
            sessions,
        )
        assertTrue(removal.remove("srv-1"))
        assertNull(manager.session.value)
        withTimeout(5_000) { while (silo.count("POST /api/v2/auth/logout") == 0) delay(20) }
        assertTrue("the native session is forgotten", store.data.value.nixieSilo.isEmpty())
        assertTrue(store.data.value.servers.isEmpty())
        delay(200)
        assertEquals("no Jellyfin client was ever made", 0, clients.made)
        assertTrue(silo.seen.all { it.path.startsWith("/api/v2/") })
    }

    @Test
    fun `the settings copies stay on this TV on Silo`() = runBlocking {
        val session = open()
        val backup = SettingsBackup()
        assertEquals(emptyList<DeviceSettings>(), backup.list(session))
        backup.save(session, DeviceSettings("install", "TV", 1, ProfileSettings()))
        backup.delete(session, "install")
        assertTrue("no Jellyfin call reached the tripwire", SiloTripwire.trips.isEmpty())
        assertEquals(0, clients.made)
    }

    // ---- the preferences

    private val effective = """{"revision":30,"items":[""" +
        """{"key":"playback.audio_language","value":"ja","source":"profile"},""" +
        """{"key":"playback.subtitle_language","value":"pt-BR","source":"profile"},""" +
        """{"key":"playback.subtitle_mode","value":"off","source":"profile"},""" +
        """{"key":"playback.show_forced_subtitles","value":true,"source":"default"},""" +
        """{"key":"playback.auto_play_next","value":false,"source":"profile"},""" +
        """{"key":"ui.theme","value":"midnight-cinema","source":"default"}]}"""

    @Test
    fun `Silo's resolved settings are the profile's preferences`() {
        val read = SiloPreferences.fromEffective(Json.parseToJsonElement(effective).jsonObject)
        assertEquals("jpn", read.audioLanguage)
        assertEquals("por", read.subtitleLanguage)
        assertEquals(SubtitleMode.OnlyForced, read.subtitleMode)
        assertEquals(false, read.nextEpisodeAutoPlay)
        // the QA server's defaults: no language (inherit), auto
        val defaults = SiloPreferences.fromEffective(
            Json.parseToJsonElement(
                """{"items":[{"key":"playback.audio_language","value":null},{"key":"playback.subtitle_mode","value":"auto"}]}""",
            ).jsonObject,
        )
        assertNull(defaults.audioLanguage)
        assertEquals(SubtitleMode.Smart, defaults.subtitleMode)
        assertNull(SiloPreferences.language(JsonPrimitive("x-silo-original")))
        assertEquals("eng", SiloPreferences.language(JsonPrimitive("eng")))
    }

    @Test
    fun `a change goes to Silo's settings, only what changed, in Silo's words`() {
        val before = ServerPreferences(audioLanguage = "jpn", subtitleMode = SubtitleMode.OnlyForced)
        val local = before.copy(rememberAudio = false)
        val none = before.copy(audioLanguage = null, subtitleMode = SubtitleMode.None)
        assertTrue("a switch kept here is no setting", SiloPreferences.settingsChanged(before, local).isEmpty())
        assertEquals(
            listOf(
                "playback.audio_language" to JsonNull,
                "playback.subtitle_mode" to JsonPrimitive("off"),
                "playback.show_forced_subtitles" to JsonPrimitive(false),
            ),
            SiloPreferences.settingsChanged(before, none),
        )
        // Silo's subtitle modes are auto, always and off: "only forced" is off with forced subtitles on
        assertEquals(
            listOf("playback.subtitle_mode" to JsonPrimitive("auto")),
            SiloPreferences.settingsChanged(before, before.copy(subtitleMode = SubtitleMode.Smart)),
        )
        val forced = SiloPreferences.settingsChanged(before.copy(subtitleMode = SubtitleMode.None), before)
        assertEquals(listOf(JsonPrimitive("off"), JsonPrimitive(true)), forced.map { it.second })
    }

    @Test
    fun `saving reads Silo's settings fresh and writes the same settings at the profile's scope, keeps the rest here`() =
        runBlocking {
            val session = open()
            silo.routes["GET /api/v2/settings/values/effective"] = { FakeSilo.Answer(200, effective) }
            val prefs = SiloPreferences.standalone()
            val saved = prefs.update(session.silo!!) {
                it.copy(
                    subtitleLanguage = "spa",
                    audioLanguage = null,
                    nextEpisodeAutoPlay = true,
                    rememberAudio = false,
                )
            }!!
            assertEquals("spa", saved.subtitleLanguage)
            assertTrue("nothing written to the profile itself", silo.seen.none { it.method == "PATCH" })
            val puts = silo.seen.filter { it.method == "PUT" }
            val written = puts.map { it.path.removePrefix("/api/v2/settings/values/") }
            assertEquals(listOf("playback.subtitle_language", "playback.auto_play_next"), written)
            assertEquals(buildJsonObject { put("value", "spa") }, Json.parseToJsonElement(puts[0].body))
            assertTrue(puts.all { it.profileId == "p-main" })
            // no audio preference: the profile's value removed
            assertEquals(1, silo.count("DELETE /api/v2/settings/values/playback.audio_language"))
            val read = silo.seen.first { it.path == "/api/v2/settings/values/effective" }
            assertEquals("read as the profile", "p-main", read.profileId)
            assertTrue(SiloTripwire.trips.isEmpty())
            assertEquals(0, clients.made)
        }

    @Test
    fun `Diagnostics says whether Silo's identity is the saved server's, never the id itself`() {
        val info = SiloSystemInfo(2, SiloContract.BUILT_AGAINST, "0a631fb9")
        assertEquals(
            "Server: Silo 0a631fb9, API 2, contract as built, identity the saved server's",
            SiloDiagnostics.lineOf(info, "srv-1", "srv-1"),
        )
        val moved = SiloDiagnostics.lineOf(info.copy(contractDigest = "other"), "srv-native", "layer-id")
        assertTrue(moved.endsWith("contract differs, identity not the saved id (kept from TV 1.0.2)"))
        assertTrue("no id in the line", !moved.contains("srv-native") && !moved.contains("layer-id"))
    }

    @Test
    fun `Diagnostics reads system-info and system-identity through the session`() = runBlocking {
        val session = open()
        assertEquals(
            "Server: Silo fake, API 2, contract as built, identity the saved server's",
            SiloDiagnostics.line(session.silo!!, session.server),
        )
        assertEquals("Silo fake", SiloDiagnostics.version(session.silo!!))
    }

    // ---- the age limit, and what the start reads: no /Users/Me

    private fun title(
        id: String,
        rating: String?,
        kind: ItemKind = ItemKind.Movie,
        series: String? = null,
    ) = MediaItem(
        id = SiloIds.compat(SiloIdKind.Item, id),
        kind = kind,
        title = id,
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = rating,
        runtimeMinutes = 100,
        genres = emptyList(),
        overview = null,
        parentTitle = null,
        seriesId = series?.let { SiloIds.compat(SiloIdKind.Item, it) },
        seasonNumber = null,
        episodeNumber = null,
        progress = null,
        remainingMinutes = null,
        unwatchedCount = null,
        isFavorite = false,
        played = false,
        childCount = null,
        quality = null,
        posterUrl = null,
        thumbUrl = null,
        backdropUrl = null,
    )

    private fun movie(n: Long, rating: String?) = title("movie-tmdb-$n", rating)

    private suspend fun ageLimited(age: AgeLimit, blockUnrated: Boolean = false): AgeFilter {
        val session = open()
        val protection = Protection(maxAge = age, blockUnrated = blockUnrated)
        store.updateData { s ->
            val users = s.users.map { if (it.userId == session.user.userId) it.copy(protection = protection) else it }
            s.copy(users = users)
        }
        val parental = ParentalControl(accounts, manager)
        withTimeout(5_000) { while (parental.lock.value.protection != protection) delay(10) }
        return AgeFilter(manager, parental, SiloAgeFilter())
    }

    private fun page(id: String, body: String) {
        silo.routes["GET /api/v2/catalog/items/$id"] = { FakeSilo.Answer(200, body) }
    }

    @Test
    fun `an age-limited Silo profile hides a title over its limit, with no Jellyfin request`() = runBlocking {
        val ages = ageLimited(AgeLimit.A12)
        val r = movie(1, "R")
        val pg = movie(2, "PG")
        val pg13 = movie(3, "PG-13")
        val unrated = movie(4, null)
        assertEquals(listOf(pg, unrated), ages.screen(listOf(r, pg, pg13, unrated)))
        assertTrue("a title over the limit is locked", ages.isLocked(r.id))
        // a title no list showed is read once from Silo
        page("movie-tmdb-9", """{"content_id":"movie-tmdb-9","type":"movie","content_rating":"TV-MA"}""")
        assertTrue(ages.isLocked(SiloIds.compat(SiloIdKind.Item, "movie-tmdb-9")))
        assertEquals(0, silo.seen.count { it.path == "/Users/Me" })
        assertTrue("no Jellyfin call reached the tripwire: ${SiloTripwire.trips}", SiloTripwire.trips.isEmpty())
        assertTrue(silo.seen.all { it.path.startsWith("/api/v2/") })
        assertEquals(0, clients.made)
    }

    @Test
    fun `an episode takes its series' rating, as on Jellyfin (Silo gives episodes none)`() = runBlocking {
        val ages = ageLimited(AgeLimit.A12, blockUnrated = true)
        val adult = title("series-tvdb-1", "TV-MA", ItemKind.Series)
        val kids = title("series-tvdb-2", "TV-Y7", ItemKind.Series)
        val adultEpisode = title("episode-tvdb-1-1-1", null, ItemKind.Episode, series = "series-tvdb-1")
        val kidsEpisode = title("episode-tvdb-2-1-1", null, ItemKind.Episode, series = "series-tvdb-2")
        assertEquals(listOf(kids, kidsEpisode), ages.screen(listOf(adult, kids, adultEpisode, kidsEpisode)))
        // an episode no list showed: its page names its series, whose rating is read once
        for (n in 1..2) {
            val id = "episode-tvdb-3-1-$n"
            page(id, """{"content_id":"$id","type":"episode","series_id":"series-tvdb-3"}""")
        }
        page("series-tvdb-3", """{"content_id":"series-tvdb-3","type":"series","content_rating":"GB:18"}""")
        assertTrue(ages.isLocked(SiloIds.compat(SiloIdKind.Item, "episode-tvdb-3-1-1")))
        assertTrue(ages.isLocked(SiloIds.compat(SiloIdKind.Item, "episode-tvdb-3-1-2")))
        assertEquals("the series read once", 1, silo.count("GET /api/v2/catalog/items/series-tvdb-3"))
        assertTrue(SiloTripwire.trips.isEmpty())
    }

    @Test
    fun `Silo's own profile limits are Silo's, the TV's limit is the TV's, with no profile read`() = runBlocking {
        val ages = ageLimited(AgeLimit.A16)
        assertEquals("16", ages.limits()?.maxOfficialRating)
        val pg = movie(2, "PG")
        val r = movie(5, "R")
        assertEquals(listOf(pg), ages.screen(listOf(pg, r)))
        // the Silo profile's limits aren't read: Silo applies them itself
        assertEquals(0, silo.count("GET /api/v2/profiles"))
        assertTrue(SiloTripwire.trips.isEmpty())
    }

    @Test
    fun `Silo's country prefixes and the common ratings are read, anything else is unrated, as on Jellyfin`() {
        assertEquals(10, SiloAgeFilter.ageOf("GB:PG"))
        assertEquals(0, SiloAgeFilter.ageOf("KR:ALL"))
        assertEquals(12, SiloAgeFilter.ageOf("IN:UA"))
        assertEquals(12, SiloAgeFilter.ageOf("JP:PG12"))
        assertEquals(15, SiloAgeFilter.ageOf("JP:R15+"))
        assertEquals(13, SiloAgeFilter.ageOf("PG-13"))
        assertEquals(16, SiloAgeFilter.ageOf("FSK 16"))
        assertEquals(12, SiloAgeFilter.ageOf("DE-12"))
        assertEquals(17, SiloAgeFilter.ageOf("TV-MA"))
        assertEquals(0, SiloAgeFilter.ageOf("TV-Y"))
        assertEquals(7, SiloAgeFilter.ageOf("TV-Y7-FV"))
        assertEquals(18, SiloAgeFilter.ageOf("IN:A"))
        assertNull(SiloAgeFilter.ageOf("TV-NR"))
        assertNull(SiloAgeFilter.ageOf("US:NR"))
        assertNull(SiloAgeFilter.ageOf("Banned in Narnia"))
        // unrated or unreadable: hidden only with "block unrated"
        assertFalse(SiloAgeFilter.over("Banned in Narnia", 12, blockUnrated = false))
        assertTrue(SiloAgeFilter.over("Banned in Narnia", 12, blockUnrated = true))
        assertFalse(SiloAgeFilter.over("TV-NR", 12, blockUnrated = false))
        assertTrue(SiloAgeFilter.over("TV-NR", 12, blockUnrated = true))
        assertFalse(SiloAgeFilter.over("R", null, blockUnrated = false))
        assertFalse(SiloAgeFilter.over("GB:PG", 12, blockUnrated = false))
    }

    @Test
    fun `a failed rating check hides nothing, as on Jellyfin`() = runBlocking {
        val ages = ageLimited(AgeLimit.A12, blockUnrated = true)
        silo.routes["GET /api/v2/catalog/items/movie-tmdb-7"] = { FakeSilo.problem(500, "internal") }
        assertFalse(ages.isLocked(SiloIds.compat(SiloIdKind.Item, "movie-tmdb-7")))
    }

    @Test
    fun `Silo's refusal of the preferences is told as a refusal, not an unreachable server`() = runBlocking {
        // TV 1.1.1 (the review's B7): the fake Silo had no settings route; its 404 read "cannot be reached" in Settings.
        silo.routes["GET /api/v2/settings/values/effective"] = { FakeSilo.problem(404, "not_found") }
        val repository = ServerPreferencesRepository(manager, SiloPreferences.standalone())
        open()
        assertNull(repository.refresh())
        assertEquals(PreferencesFailure.Refused, repository.lastFailure)
        silo.routes["GET /api/v2/settings/values/effective"] = { FakeSilo.Answer(200, effective) }
        assertEquals("jpn", repository.refresh()?.audioLanguage)
        assertNull(repository.lastFailure)
    }

    @Test
    fun `a gateway's 502 or 504 in front of Silo is a server not reached, not Silo's refusal`() = runBlocking {
        // TV 1.2 (the TV 1.1.1 sound review's Minor 5): a proxy's 502 read as Silo's refusal. Set before the session opens,
        // so the repository's own read at the start gets a gateway's answer too.
        silo.routes["GET /api/v2/settings/values/effective"] = { FakeSilo.problem(502, "bad_gateway") }
        val repository = ServerPreferencesRepository(manager, SiloPreferences.standalone())
        open()
        for (status in listOf(502, 504)) {
            silo.routes["GET /api/v2/settings/values/effective"] = { FakeSilo.problem(status, "bad_gateway") }
            assertNull(repository.refresh())
            assertEquals("$status", PreferencesFailure.Unreachable, repository.lastFailure)
        }
    }

    @Test
    fun `Silo gone from the network is a server not reached`() = runBlocking {
        // TV 1.2: the sound review's missing test for the other side of the refusal
        silo.routes["GET /api/v2/settings/values/effective"] = { FakeSilo.Answer(200, effective) }
        val repository = ServerPreferencesRepository(manager, SiloPreferences.standalone())
        open()
        // the repository's own read at the start is done (its preferences are set last)
        withTimeout(5_000) { while (repository.preferences.value == null) delay(10) }
        assertNull(repository.lastFailure)
        silo.close()
        assertNull(repository.refresh())
        assertEquals(PreferencesFailure.Unreachable, repository.lastFailure)
    }

    @Test
    fun `the preferences read at the start ask Silo, never Users-Me`() = runBlocking {
        silo.routes["GET /api/v2/settings/values/effective"] = { FakeSilo.Answer(200, effective) }
        val repository = ServerPreferencesRepository(manager, SiloPreferences.standalone())
        open()
        val read = withTimeout(5_000) {
            var got: ServerPreferences? = null
            while (got == null) {
                got = repository.preferences.value
                delay(10)
            }
            got
        }
        assertEquals("jpn", read.audioLanguage)
        assertEquals(0, silo.seen.count { it.path == "/Users/Me" })
        assertTrue(SiloTripwire.trips.isEmpty())
        assertEquals(0, clients.made)
        assertEquals(
            "Japanese and the rest come from this TV's own list",
            true,
            repository.languages().any { it.code == "jpn" },
        )
    }
}
