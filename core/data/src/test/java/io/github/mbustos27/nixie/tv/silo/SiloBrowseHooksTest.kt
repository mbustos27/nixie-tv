// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.FavoritesRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.FolderRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.Library
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryQuery
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryScope
import io.github.glacier_jellyfin.androidtv.core.data.media.LiveTvRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.NameIndexStore
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsState
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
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
 * TV 1.1 (A): the `// Nixie (TV 1.1, A)` hooks in Glacier's repositories, on a signed-in Silo profile over HTTP (S0's
 * [FakeSilo]): the library grid, its letters and places, the favourites page, a collection's titles and a library's
 * count all read Silo's own API as the profile, and nothing reaches Glacier's Jellyfin client (the tripwire stays
 * quiet). Jellyfin's own paths are the existing tests', unchanged.
 */
class SiloBrowseHooksTest {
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

    private val silo = FakeSilo()
    private val folder: File = Files.createTempDirectory("nixie-silo-hooks").toFile()
    private val accounts = AccountRepository(Memory(AccountState()))
    private val siloSessions = SiloSessions(accounts, SiloClientFactory(SiloClient.http(), "Living room TV")) { folder }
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
    private val sessions = SessionManager(jellyfin, accounts, Authenticator(jellyfin), siloSessions)
    private val ages = AgeFilter(sessions, ParentalControl(accounts, sessions))
    private val settings = SettingsRepository(Memory(SettingsState()), sessions)
    private val context = object : ContextWrapper(null) {
        override fun getCacheDir(): File = folder
    }

    private fun card(id: String, title: String) =
        """{"content_id":"$id","type":"movie","title":"$title","poster_url":"/api/v2/artwork/$id/w500.webp?exp=9&sig=s"}"""

    private val page = FakeSilo.Answer(
        200,
        """{"window_cursor":"w1","items":[${card(
            "movie-tmdb-603",
            "The Matrix",
        )},${card("movie-tmdb-604", "The Matrix Reloaded")}],""" +
            """"page":{"has_more":false},"total":2,"total_exact":true}""",
    )

    private fun signedIn() = runBlocking {
        val tokens = SiloAuth(
            SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "TV")),
        ).login("anna", "pw")
        val user = siloSessions.signIn(
            ServerInfo("srv-1", "Home Silo", silo.address, null),
            tokens,
            SiloAccount("acct-1", "anna", false),
            "dev-1",
            SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true),
            null,
        )
        check(sessions.open("srv-1", user.userId))
        silo.routes["GET /api/v2/catalog"] = { page }
        silo.routes["POST /api/v2/catalog/letters"] = {
            FakeSilo.Answer(
                200,
                """{"total":2,"letters":[{"letter":"M","count":2,"position":0}],"runs":[{"letter":"M","position":0}]}""",
            )
        }
    }

    private fun catalogAsks() = silo.seen.filter { it.path.startsWith("/api/v2/catalog") }

    @After
    fun tearDown() {
        silo.close()
        folder.deleteRecursively()
        SiloTripwire.trips.clear()
        SiloBrowse.forgetAll()
    }

    @Test
    fun `the library grid, its letters and its places read Silo as the profile`() = runBlocking {
        signedIn()
        val library = LibraryRepository(sessions, ages, NameIndexStore(context))
        val movies = SiloIds.compat(SiloIdKind.Library, "1")
        val query = LibraryQuery(LibraryKind.Movies, libraryId = movies)

        val first = library.firstPage(query, 70)
        assertEquals(listOf("The Matrix", "The Matrix Reloaded"), first.items.map { it.title })
        assertEquals(2, first.total)
        assertTrue(first.serverOrder)
        assertEquals(silo.address + "/api/v2/artwork/movie-tmdb-603/w500.webp?exp=9&sig=s", first.items[0].posterUrl)
        assertEquals(setOf('M'), library.knownLetters(query))
        assertEquals(setOf('M'), library.availableLetters(query))
        assertEquals(0, library.indexOfLetter(query, 'M'))
        assertEquals(0, library.serverPosition(query, 'M'))
        assertEquals(2, library.serverPosition(query))
        assertEquals(2, library.page(query, 0, 70, fromLetter = 'M').items.size)
        assertFalse("no index on Silo", library.indexReady(query))
        assertEquals(null, library.indexOf(query, first.items[0].id))
        assertEquals(14, library.rowStart(query, 15, 7))
        assertEquals(2, library.ids(query).size)
        assertEquals(1f, library.artistShare(query))
        assertTrue(library.page(LibraryQuery(LibraryKind.Music), 0, 70).items.isEmpty())
        assertEquals(null, library.progress.value)

        val asks = catalogAsks()
        assertTrue(asks.isNotEmpty())
        assertTrue("every ask as the profile", asks.all { it.profileId == "p-main" && it.bearer != null })
        assertEquals("the tripwire stayed quiet", emptyList<String>(), SiloTripwire.trips)
    }

    @Test
    fun `the favourites page, a collection's titles and a library's count read Silo`() = runBlocking {
        signedIn()
        var asked = 0
        val none = FakeSilo.Answer(
            200,
            """{"window_cursor":"w2","items":[],"page":{"has_more":false},"total":0,"total_exact":true}""",
        )
        silo.routes["GET /api/v2/catalog"] = { if (asked++ == 0) page else none } // the films, then no episodes
        val favorites = FavoritesRepository(sessions, ages).load()
        assertEquals(2, favorites.movies.size)
        assertTrue(favorites.episodes.isEmpty())
        assertEquals("films and shows, then episodes", 2, silo.count("GET /api/v2/catalog"))
        silo.routes["GET /api/v2/catalog"] = { page }

        val details = DetailRepository(
            sessions,
            ages,
            ServerPreferencesRepository(sessions),
            FolderRepository(sessions, ages, settings),
        )
        val pair = SiloIds.compat(SiloIdKind.Collection, "154570040216177306")
        assertEquals(listOf("The Matrix", "The Matrix Reloaded"), details.collectionItems(pair).map { it.title })

        val home = HomeRepository(sessions, ages, LiveTvRepository(sessions, settings), settings)
        val movies = Library(SiloIds.compat(SiloIdKind.Library, "1"), "Movies", LibraryKind.Movies, null, null)
        assertEquals(mapOf(movies.id to 2), home.counts(listOf(movies)))

        val shows = LibraryRepository(sessions, ages, NameIndexStore(context))
        silo.routes["GET /api/v2/library/1/collections"] = {
            FakeSilo.Answer(
                200,
                """{"library_id":"1","collections":[{"id":"154570040216177306","title":"Matrix Pair","item_count":2,"poster_url":""}],"groups":[]}""",
            )
        }
        val collections = shows.firstPage(
            LibraryQuery(LibraryKind.Movies, libraryId = movies.id, scope = LibraryScope.Collections),
            24,
        )
        assertEquals(pair, collections.items.single().id)
        assertEquals("the tripwire stayed quiet", emptyList<String>(), SiloTripwire.trips)
    }
}
