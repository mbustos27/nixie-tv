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
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.FolderRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeScreenRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LiveTvRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsState
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.mbustos27.nixie.tv.data.ContinueWatchingRemovals
import io.github.mbustos27.nixie.tv.data.ContinueWatchingServer
import io.github.mbustos27.nixie.tv.data.HomeProgress
import io.github.mbustos27.nixie.tv.data.HomeStart
import io.github.mbustos27.nixie.tv.data.NixieHomeSettings
import io.github.mbustos27.nixie.tv.data.WatchedServer
import io.github.mbustos27.nixie.tv.data.WatchedUndo
import io.github.mbustos27.nixie.tv.data.WatchedUndoResult
import io.github.mbustos27.nixie.tv.data.localNow
import io.github.mbustos27.nixie.tv.data.watchnext.WatchNextProfiles
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * TV 1.1 (B): Home, the user data and the launcher's rows on Silo's own API, through Glacier's repositories and
 * Nixie's own Home classes with a Silo session (HomeSilo answers as the contract and the QA server do). Continue
 * watching and Up next are one read of the section, paged on by `has_more`; Remove from Continue watching clears the
 * resume point and its Undo is one `sync/progress` with no `updated_at`; nothing reaches Glacier's Jellyfin client.
 */
class SiloHomeTest {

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

    private val silo = HomeSilo()
    private val folder: File = Files.createTempDirectory("nixie-silo-home").toFile()
    private val store = Memory(AccountState())
    private val accounts = AccountRepository(store)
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
    private val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), siloSessions)
    private val settings = SettingsRepository(Memory(SettingsState()), manager)
    private val parental = ParentalControl(accounts, manager)
    private val ages = AgeFilter(manager, parental)
    private val home = HomeRepository(manager, ages, LiveTvRepository(manager, settings), settings)
    private val details = DetailRepository(
        manager,
        ages,
        ServerPreferencesRepository(manager),
        FolderRepository(manager, ages, settings),
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var user: StoredUser

    @Before
    fun setUp() = runBlocking {
        SiloHome.forget()
        SiloTripwire.trips.clear()
        user = siloSessions.signIn(
            ServerInfo("srv-1", "Home Silo", silo.address, null),
            SiloTokens("access-1", "refresh-1", 28_800),
            SiloAccount("acct-1", "anna", false),
            "dev-1",
            SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true),
            null,
        )
        check(manager.open("srv-1", user.userId))
    }

    @After
    fun tearDown() {
        scope.cancel()
        silo.close()
        folder.deleteRecursively()
        SiloHome.forget()
        assertTrue("nothing reached Glacier's Jellyfin client: ${SiloTripwire.trips}", SiloTripwire.trips.isEmpty())
    }

    // Home's and the user data's requests (stream E's preference reads when a profile opens left out)
    private fun homeRequests() = silo.seen.count { r -> HOME.any { r.path.startsWith(it) } }

    private companion object {
        val HOME = listOf(
            "/api/v2/home",
            "/api/v2/catalog",
            "/api/v2/progress",
            "/api/v2/sync",
            "/api/v2/favorites",
            "/api/v2/watched",
        )
    }

    private fun load(): HomeProgress = runBlocking {
        HomeStart.rows(
            home,
            null,
            NixieHomeSettings(),
            localNow(),
        ).toList().last()
    }

    private fun id(content: String) = SiloIds.compat(SiloIdKind.Item, content)

    private fun titles(items: List<MediaItem>) = items.map { it.title }

    private suspend fun waitFor(what: String, ok: () -> Boolean) {
        withTimeout(5_000) { while (!ok()) delay(10) }
        assertTrue(what, ok())
    }

    // ---- Home's rows

    @Test
    fun `Home's Continue watching is Silo's own row as it is, its next episodes too`() {
        silo.movie(1, position = 600.0)
        silo.episode(73587, 1, 2, position = 300.0)
        silo.episode(81189, 1, 3)
        silo.nextUp += "episode-tvdb-81189-1-3"

        val p = load()
        assertTrue(p.settled && !p.failed)
        // TV 1.2.1 (Match Silo): Silo's default Next Up mode, "combined", lists next episodes in Continue Watching
        assertEquals(
            "newest activity first, then the next episode, as Silo's page has them",
            listOf("Episode 2", "Film 1", "Episode 3"),
            titles(p.content.continueWatching),
        )
        assertTrue("Silo lists no Next Up row of its own", p.content.upNext.isEmpty())
        assertEquals(id("episode-tvdb-73587-1-2"), p.content.continueWatching.first().id)
        assertEquals(300_000L, p.content.continueWatching.first().resumePositionMs)
        assertTrue(
            "a signed picture, absolute",
            p.content.continueWatching.first().backdropUrl!!.startsWith(silo.address),
        )
        assertEquals(1, silo.count("GET /api/v2/home/sections"))
        assertEquals("the two rows share one read", 1, silo.count("GET /api/v2/home/sections/cw-1/items"))
        assertEquals("100", silo.requests("GET", "/api/v2/home/sections/cw-1/items").single().param("item_limit"))
        // the top bar's libraries: films and shows only (no music on Silo), names tidied
        assertEquals(listOf("Films", "Shows"), p.content.libraries.map { it.name })
        assertEquals(listOf("Films", "Shows"), home.libraries.value.map { it.name })
        assertFalse(home.liveTv.value)

        load() // TV 1.2.1: Home again lists Silo's rows again, as Silo's own page does
        assertEquals(2, silo.count("GET /api/v2/home/sections"))
        assertEquals(2, silo.count("GET /api/v2/home/sections/cw-1/items"))
    }

    @Test
    fun `a section cut at its own limit is read on until its row is full`() {
        repeat(12) { silo.movie(it + 1, position = 60.0) }
        // the section's own limit is 10: it sends 10 and, as Silo does, no has_more (TV 1.2, checks)
        silo.sectionCap = 10

        val p = load()
        assertEquals(12, p.content.continueWatching.size)
        val more = silo.requests("GET", "/api/v2/catalog").single()
        assertEquals("section", more.param("source"))
        assertEquals("cw-1", more.param("section_id"))
        assertEquals("where the first read ended", "10", more.param("seek"))
    }

    @Test
    fun `Silo's rows are listed at every read, so a home laid out again is followed`() {
        silo.movie(1, position = 600.0)
        load()
        silo.sectionId = "cw-2" // the profile's home was laid out again
        val p = load()
        assertEquals(listOf("Film 1"), titles(p.content.continueWatching))
        assertEquals(2, silo.count("GET /api/v2/home/sections"))
        assertEquals(1, silo.count("GET /api/v2/home/sections/cw-2/items"))
    }

    @Test
    fun `a server that refuses item_limit is asked without it from then on`() {
        silo.movie(1, position = 600.0)
        silo.refuseItemLimit = true
        assertEquals(listOf("Film 1"), titles(load().content.continueWatching))
        load()
        val items = silo.requests("GET", "/api/v2/home/sections/cw-1/items")
        assertEquals(2, items.size)
        assertTrue(items.all { it.param("item_limit") == null })
        assertEquals("one refusal only", 1, silo.seen.count { it.param("item_limit") != null })
    }

    @Test
    fun `a server with no home sections lists Continue watching from the progress list`() {
        silo.movie(1, position = 600.0)
        silo.noHome = true
        val p = load()
        assertEquals(listOf("Film 1"), titles(p.content.continueWatching))
        assertTrue(p.content.upNext.isEmpty())
        assertEquals(1, silo.requests("GET", "/api/v2/progress").count { it.param("status") == "in_progress" })
        assertEquals(1, silo.count("GET /api/v2/catalog/items/movie-tmdb-1"))
    }

    @Test
    fun `a home that lists no Continue Watching row has none, as on Silo's own page`() {
        // TV 1.2.1 (desktop 1.12.3): Silo lists no row with no cards, and a profile may turn the row off; Nixie's rows
        // are Silo's, so nothing is made up from the progress lists (1.1's Minor 4 did, on every such Home)
        silo.movie(1, position = 600.0)
        silo.show(5).playContentId = "episode-tvdb-5-1-2"
        silo.episode(5, 1, 1).played = true
        silo.episode(5, 1, 2)
        silo.noContinueSection = true

        val p = load()
        assertTrue(p.settled && !p.failed)
        assertTrue(p.content.continueWatching.isEmpty() && p.content.upNext.isEmpty())
        assertEquals(0, silo.requests("GET", "/api/v2/progress").size)
        assertEquals(0, silo.requests("GET", "/api/v2/catalog/items/").size)
    }

    private fun daysAgo(days: Long) = java.time.Instant.now().minus(java.time.Duration.ofDays(days)).toString()

    @Test
    fun `Up next leaves out a show last finished more than a year ago`() {
        silo.separateNextUp = true // TV 1.2.1: Settings' rules apply to Silo's own Next Up row only
        silo.episode(81189, 1, 2).apply {
            played = true
            finishedAt = daysAgo(400)
        }
        silo.episode(81189, 1, 3)
        silo.episode(90210, 1, 1).apply {
            played = true
            finishedAt = daysAgo(3)
        }
        silo.episode(90210, 1, 2)
        silo.nextUp += listOf("episode-tvdb-81189-1-3", "episode-tvdb-90210-1-2")
        assertEquals(listOf(id("episode-tvdb-90210-1-2")), load().content.upNext.map { it.id })
    }

    @Test
    fun `with rewatching on, Up next lists a show being watched again, which Silo leaves out`() = runBlocking {
        silo.separateNextUp = true // TV 1.2.1: only beside Silo's own Next Up row
        for (n in 1..3) {
            val episode = silo.episode(5, 1, n)
            episode.played = true
            episode.finishedAt = daysAgo(if (n == 1) 1 else 30)
        }
        val session = manager.session.value!!.silo!!
        val off = SiloHome.rowCards(session, rules = UpNextRules(rewatching = false))
        assertTrue(off.nextUp.isEmpty())
        val on = SiloHome.rowCards(session, rules = UpNextRules(rewatching = true))
        assertEquals(
            "the episode after the one watched again",
            listOf("episode-tvdb-5-1-2"),
            on.nextUp.map { it.contentId },
        )
        assertEquals(listOf(id("episode-tvdb-5-1-2")), load().content.upNext.map { it.id }) // Settings' default: on
        val reads = silo.count("GET /api/v2/catalog/items/season-tvdb-5-1/episodes")
        SiloHome.rowCards(session, rules = UpNextRules(rewatching = true))
        assertEquals(
            "the show's next episode is known for the run",
            reads,
            silo.count("GET /api/v2/catalog/items/season-tvdb-5-1/episodes"),
        )
    }

    // ---- TV 1.2.1: Continue watching on Silo matches Silo

    private fun session() = manager.session.value!!.silo!!

    @Test
    fun `Silo's combined row keeps its order, next episodes among the titles under way, each with its item_source`() =
        runBlocking {
            silo.movie(1, position = 600.0)
            silo.episode(73587, 1, 2, position = 300.0)
            silo.episode(81189, 1, 3)
            silo.episode(90210, 2, 1)
            silo.nextUp += listOf("episode-tvdb-81189-1-3", "episode-tvdb-90210-2-1")
            // as Silo sends it: newest activity first, whatever the kind
            silo.order += listOf(
                "episode-tvdb-81189-1-3",
                "movie-tmdb-1",
                "episode-tvdb-90210-2-1",
                "episode-tvdb-73587-1-2",
            )

            val cards = SiloHome.rowCards(session())
            assertEquals(silo.order, cards.continueWatching.map { it.contentId })
            assertEquals(
                listOf("next_up", "in_progress", "next_up", "in_progress"),
                cards.continueWatching.map { it.itemSource },
            )
            assertTrue(cards.nextUp.isEmpty())
            val p = load()
            assertEquals(silo.order.map(::id), p.content.continueWatching.map { it.id })
            assertTrue(p.content.upNext.isEmpty())
            assertTrue("an empty Up next says where they are", p.content.nixieExtras.nextInContinue)
        }

    @Test
    fun `Silo's combined row is left as Silo has it, a show last watched over a year ago too`() {
        silo.episode(81189, 1, 2).apply {
            played = true
            finishedAt = daysAgo(400)
        }
        silo.episode(81189, 1, 3)
        silo.nextUp += "episode-tvdb-81189-1-3"
        assertEquals(listOf(id("episode-tvdb-81189-1-3")), load().content.continueWatching.map { it.id })
        assertEquals("Settings' rules read nothing for it", 0, silo.requests("GET", "/api/v2/progress").size)
    }

    @Test
    fun `in Silo's separate mode, Up next is Silo's own Next Up row, with no title Continue watching shows`() =
        runBlocking {
            silo.separateNextUp = true
            silo.movie(1, position = 600.0)
            silo.episode(73587, 1, 2, position = 300.0)
            silo.episode(73587, 1, 3) // the show under way: Silo wouldn't list it, and Nixie never shows it twice
            silo.episode(81189, 1, 3)
            silo.nextUp += listOf("episode-tvdb-73587-1-3", "episode-tvdb-81189-1-3")

            val cards = SiloHome.rowCards(session())
            assertEquals(listOf("episode-tvdb-73587-1-2", "movie-tmdb-1"), cards.continueWatching.map { it.contentId })
            assertEquals(listOf("episode-tvdb-81189-1-3"), cards.nextUp.map { it.contentId })
            assertEquals(listOf("next_up"), cards.nextUp.map { it.itemSource })
            assertEquals(1, silo.count("GET /api/v2/home/sections/${HomeSilo.NEXT_UP_ID}/items"))

            val p = load()
            assertEquals(listOf("Episode 2", "Film 1"), titles(p.content.continueWatching))
            assertEquals(listOf(id("episode-tvdb-81189-1-3")), p.content.upNext.map { it.id })
            assertFalse(p.content.nixieExtras.nextInContinue)
        }

    @Test
    fun `in Silo's combined row, Nixie adds no show watched again to Up next`() = runBlocking {
        // TV 1.2.1: Nixie's own additions sit beside Silo's own Next Up row only (desktop's Silo path has none)
        for (n in 1..3) {
            val episode = silo.episode(5, 1, n)
            episode.played = true
            episode.finishedAt = daysAgo(if (n == 1) 1 else 30)
        }
        val cards = SiloHome.rowCards(session(), rules = UpNextRules(rewatching = true))
        assertTrue(cards.continueWatching.isEmpty() && cards.nextUp.isEmpty())
        assertEquals(0, silo.requests("GET", "/api/v2/progress").size)
    }

    @Test
    fun `a next episode marked watched with no resume point stays, in either row, whatever Settings say`() {
        // TV 1.2.1 (desktop's hotfix review, a Major): a show being watched again likely comes with its next episode
        // marked watched; Silo listed it as next_up, so the watched filter never takes it out
        silo.movie(1, position = 600.0)
        silo.episode(5, 1, 1).played = true
        silo.episode(5, 1, 2).played = true
        silo.nextUp += "episode-tvdb-5-1-2"
        val next = id("episode-tvdb-5-1-2")
        for (separate in listOf(false, true)) {
            silo.separateNextUp = separate
            for (rewatching in listOf(true, false)) {
                val p = runBlocking {
                    HomeStart.rows(home, null, NixieHomeSettings(rewatching = rewatching), localNow()).toList().last()
                }
                val row = if (separate) p.content.upNext else p.content.continueWatching
                assertTrue("separate $separate, rewatching $rewatching", next in row.map { it.id })
            }
        }
    }

    @Test
    fun `a title watched before and under way again stays in Continue watching, whatever Settings say`() {
        // Silo keeps its watched mark while it plays again, and counts it as under way on its own page
        silo.movie(1, position = 600.0).played = true
        silo.movie(2, position = 300.0)
        for (rewatching in listOf(true, false)) {
            val p = runBlocking {
                HomeStart.rows(home, null, NixieHomeSettings(rewatching = rewatching), localNow()).toList().last()
            }
            assertEquals("rewatching $rewatching", listOf("Film 2", "Film 1"), titles(p.content.continueWatching))
            assertEquals(600_000L, p.content.continueWatching.last().resumePositionMs)
        }
    }

    @Test
    fun `Continue Listening listed first is passed over, Continue watching is found by its title key`() = runBlocking {
        silo.listeningFirst = true
        silo.movie(1, position = 600.0)
        val p = load()
        assertEquals(listOf("Film 1"), titles(p.content.continueWatching))
        assertEquals(0, silo.count("GET /api/v2/home/sections/${HomeSilo.LISTENING_ID}/items"))
    }

    @Test
    fun `with no title keys, the first continue row of films and episodes is Continue watching`() = runBlocking {
        // an older Silo, or a row renamed: Continue Listening's first card is an audiobook
        silo.listeningFirst = true
        silo.noTitleKeys = true
        silo.movie(1, position = 600.0)
        assertEquals(listOf("Film 1"), titles(load().content.continueWatching))
        assertEquals(0, silo.count("GET /api/v2/home/sections/${HomeSilo.LISTENING_ID}/items"))
    }

    @Test
    fun `one line per row says what was found, shown and left out, with no names or ids`() = runBlocking {
        val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
        SiloHome.logRow = { lines += it }
        silo.separateNextUp = true
        silo.movie(1, position = 600.0)
        silo.episode(73587, 1, 2, position = 300.0)
        silo.episode(73587, 1, 3)
        silo.episode(81189, 1, 3)
        silo.nextUp += listOf("episode-tvdb-73587-1-3", "episode-tvdb-81189-1-3")

        SiloHome.rowCards(session())
        assertEquals(
            listOf(
                "Home's Continue watching: Silo's row found by its title key; 2 shown (2 in progress, 0 up next), " +
                    "0 left out",
                "Home's Up next: Silo's row found; 1 shown (0 in progress, 1 up next), " +
                    "1 left out (1 in Continue watching)",
            ),
            lines,
        )
        lines.clear()
        silo.separateNextUp = false
        silo.noContinueSection = true
        SiloHome.rowCards(session(), label = "The launcher")
        assertEquals(
            listOf(
                "The launcher's Continue watching: Silo's row not listed (off on this profile's Home, or no cards); " +
                    "0 shown (0 in progress, 0 up next), 0 left out",
                "The launcher's Up next: Silo's row not listed (next episodes are in Continue watching); " +
                    "0 shown (0 in progress, 0 up next), 0 left out",
            ),
            lines,
        )
    }

    // ---- the age limit (stream E's native filter)

    @Test
    fun `an age-limited profile's Home leaves out titles over its limit, and isLocked asks for the PIN`() =
        runBlocking {
            silo.separateNextUp = true // TV 1.2.1: Up next as Silo's own Next Up row
            silo.movie(1, position = 600.0).rating = "R"
            silo.movie(2, position = 300.0).rating = "PG"
            // an episode's card carries its show's rating, as the QA server's do (2026-12-04)
            silo.show(81189).rating = "TV-MA"
            silo.episode(81189, 1, 3).rating = "TV-MA"
            silo.show(90210).rating = "TV-PG"
            silo.episode(90210, 1, 2).rating = "TV-PG"
            silo.nextUp += listOf("episode-tvdb-81189-1-3", "episode-tvdb-90210-1-2")
            limit(Protection(maxAge = AgeLimit.A12))

            val p = load()
            assertEquals(listOf("Film 2"), titles(p.content.continueWatching))
            assertEquals(listOf(id("episode-tvdb-90210-1-2")), p.content.upNext.map { it.id })
            assertTrue("an R film asks for the PIN", ages.isLocked(id("movie-tmdb-1")))
            assertFalse(ages.isLocked(id("movie-tmdb-2")))
            assertTrue("an episode of a TV-MA show asks for the PIN", ages.isLocked(id("episode-tvdb-81189-1-3")))
            assertEquals("nothing asked of Glacier's client", emptyList<String>(), SiloTripwire.trips.toList())

            // with "PIN for locked titles" and a PIN: shown, locked
            limit(Protection(maxAge = AgeLimit.A12, pinForLocked = true), pin = "1234")
            val shown = load().content.continueWatching
            assertEquals(listOf("Film 1", "Film 2"), titles(shown).sorted())
            assertEquals(listOf(true, false), shown.sortedBy { it.title }.map { it.ageLocked })
        }

    @Test
    fun `E's age rules on Home - an episode by its show, an unreadable rating unrated, a failed check hiding nothing`() =
        runBlocking {
            silo.show(81189).rating = "TV-MA"
            silo.episode(81189, 1, 3) // no rating of its own: its show's
            silo.nextUp += "episode-tvdb-81189-1-3"
            silo.movie(1, position = 600.0).rating = "Kids-OK" // a rating this TV can't read
            silo.movie(2, position = 300.0).rating = "R"
            silo.movie(3)
            silo.routes["GET /api/v2/catalog/items/movie-tmdb-3"] = { HomeSilo.problem(500, "internal") }
            limit(Protection(maxAge = AgeLimit.A12))

            val p = load()
            assertEquals("an unreadable rating counts as unrated", listOf("Film 1"), titles(p.content.continueWatching))
            assertTrue("an episode is judged by its show", p.content.upNext.isEmpty())
            assertFalse("a failed check hides nothing", ages.isLocked(id("movie-tmdb-3")))
        }

    @Test
    fun `Remove clears the resume point, and Undo puts it back with one sync_progress dated by Silo`() = runBlocking {
        val film = silo.movie(1, position = 1234.5)
        val card = load().content.continueWatching.single()
        val removals = ContinueWatchingRemovals(
            scope,
            ContinueWatchingServer(manager),
            profile = { "srv-1/${user.userId}" },
            undoMs = 60_000,
        )
        val undone = scope.async(start = CoroutineStart.UNDISPATCHED) { removals.undone.first() }

        removals.remove(card, 0)
        waitFor("the removal was taken") { removals.pending.value[card.id]?.before != null }
        assertEquals(0.0, film.position, 0.0)
        assertEquals(1, silo.count("DELETE /api/v2/progress/movie-tmdb-1/position"))
        assertTrue("never a home dismissal", silo.seen.none { it.path.contains("dismissals") })

        removals.undo(card.id)
        withTimeout(5_000) { undone.await() }
        assertEquals(1234.5, film.position, 0.001)
        val sync = silo.requests("POST", "/api/v2/sync/progress").single()
        val row = silo.synced(sync).single()
        assertEquals("movie-tmdb-1", row.getValue("media_item_id").jsonPrimitive.content)
        assertEquals("positions in ms", 1_234_500L, row.getValue("position_ms").jsonPrimitive.long)
        assertEquals(0L, row.getValue("duration_ms").jsonPrimitive.long)
        assertEquals("true", row.getValue("force_overwrite").jsonPrimitive.content)
        assertFalse("a write made now carries no updated_at (Silo dates it)", "updated_at" in row)
    }

    @Test
    fun `Undo leaves a title played since as Silo has it`() = runBlocking {
        val film = silo.movie(1, position = 1234.5)
        val card = load().content.continueWatching.single()
        val removals = ContinueWatchingRemovals(
            scope,
            ContinueWatchingServer(manager),
            profile = { "srv-1/${user.userId}" },
            undoMs = 60_000,
        )
        val undone = scope.async(start = CoroutineStart.UNDISPATCHED) { removals.undone.first() }
        removals.remove(card, 0)
        waitFor("the removal was taken") { removals.pending.value[card.id]?.before != null }
        film.position = 99.0 // played on another device meanwhile
        removals.undo(card.id)
        withTimeout(5_000) { undone.await() }
        assertEquals(99.0, film.position, 0.0)
        assertEquals(0, silo.count("POST /api/v2/sync/progress"))
    }

    // ---- favourites and watched marks

    @Test
    fun `favourites and watched marks are Silo's own writes, and the pages hear of them`() = runBlocking {
        val film = silo.movie(5, position = 42.0)
        val filmId = id("movie-tmdb-5")
        val favorite = scope.async(start = CoroutineStart.UNDISPATCHED) { details.favoriteChanged.first() }
        val played = scope.async(start = CoroutineStart.UNDISPATCHED) { details.playedChanged.first() }

        details.setFavorite(filmId, true)
        assertTrue(film.favorite)
        assertEquals(filmId, withTimeout(5_000) { favorite.await() })
        details.setFavorite(filmId, false)
        assertFalse(film.favorite)
        home.setFavorite(filmId, true)
        assertTrue(film.favorite)
        assertEquals(2, silo.count("PUT /api/v2/favorites/movie-tmdb-5"))
        assertEquals(1, silo.count("DELETE /api/v2/favorites/movie-tmdb-5"))

        details.setPlayed(filmId, true)
        assertTrue(film.played)
        assertEquals(filmId, withTimeout(5_000) { played.await() })
        details.setPlayed(filmId, false)
        assertFalse(film.played)
        assertEquals(1, silo.count("POST /api/v2/watched/movie-tmdb-5"))
        assertEquals(1, silo.count("DELETE /api/v2/watched/movie-tmdb-5"))
    }

    @Test
    fun `a title Silo can't be asked by is refused with nothing sent`() = runBlocking {
        val before = homeRequests()
        try {
            details.setFavorite(UUID.randomUUID(), true)
            fail("refused")
        } catch (e: SiloError) {
            assertEquals("not_named", e.code)
        }
        assertEquals(before, homeRequests())
    }

    @Test
    fun `a collection has no watched mark on Silo, so its titles are marked one by one`() = runBlocking {
        silo.movie(1)
        silo.movie(2)
        val session = manager.session.value!!.silo!!
        val collection = session.ids.remember(SiloIdKind.Collection, "01JCOLLECTION")
        val mapper = SiloMapper(session.siloUrl, session.ids)
        val members = silo.titles.values.map { mapper.item(it.card()) }
        SiloHome.setPlayed(session, collection, true) { members }
        assertEquals(1, silo.count("POST /api/v2/watched/movie-tmdb-1"))
        assertEquals(1, silo.count("POST /api/v2/watched/movie-tmdb-2"))
        assertTrue(silo.titles.values.all { it.played })
    }

    @Test
    fun `a collection's mark sends nothing when one of its titles can't be named, and the pages still hear of it`() =
        runBlocking {
            silo.movie(1)
            val session = manager.session.value!!.silo!!
            val collection = session.ids.remember(SiloIdKind.Collection, "01JCOLLECTION")
            val mapper = SiloMapper(session.siloUrl, session.ids)
            val members = listOf(
                mapper.item(silo.titles.getValue("movie-tmdb-1").card()),
                mapper.item(silo.titles.getValue("movie-tmdb-1").card()).copy(id = UUID.randomUUID()),
            )
            try {
                SiloHome.setPlayed(session, collection, true) { members }
                fail("refused")
            } catch (e: SiloError) {
                assertEquals("not_named", e.code)
            }
            assertEquals("never half sent", 0, silo.requests("POST", "/api/v2/watched/").size)

            val played = scope.async(start = CoroutineStart.UNDISPATCHED) { details.playedChanged.first() }
            val unknown = UUID.randomUUID()
            runCatching { details.setPlayed(unknown, true) }
            assertEquals("a failed mark is still said", unknown, withTimeout(5_000) { played.await() })
        }

    private fun HomeSilo.Title.card(): SiloCard = silo.card(this, null).siloAs(SiloCard.serializer())

    // ---- a whole show marked watched, and its Undo

    @Test
    fun `a show's Undo unmarks its episodes and puts 120 resume points back, at most 100 a request`() = runBlocking {
        repeat(150) { n -> silo.episode(5, 1 + n / 100, n + 1, position = if (n < 120) 30.0 + n else 0.0) }
        val show = id("series-tvdb-5")
        val undo = WatchedUndo(scope, WatchedServer(manager), undoMs = 60_000)

        val before = undo.snapshot(show)!!
        assertEquals(150, before.size)
        assertEquals(1, silo.count("GET /api/v2/catalog/series/series-tvdb-5/seasons"))
        details.setPlayed(show, true)
        assertTrue(silo.titles.values.all { it.played && it.position == 0.0 })
        undo.open(show, before)

        assertEquals(WatchedUndoResult.Restored, undo.undo(show))
        assertTrue(silo.titles.values.none { it.played })
        assertEquals(120, silo.titles.values.count { it.position > 0 })
        assertEquals(30.0 + 7, silo.titles.getValue("episode-tvdb-5-1-8").position, 0.001)
        assertEquals(150, silo.requests("DELETE", "/api/v2/watched/").size)
        val syncs = silo.requests("POST", "/api/v2/sync/progress").map { silo.synced(it).size }
        assertEquals(listOf(100, 20), syncs)
    }

    // ---- the launcher's rows

    private inner class Owner : WatchNextProfiles {
        override val ownerKeys: Flow<String?> = flowOf("srv-1/${user.userId}")

        override suspend fun owner() = accounts.current().users.single()

        override suspend fun settingsOf(user: StoredUser) = ProfileSettings()

        override fun record(serverId: String, userId: String) = Unit
    }

    @Test
    fun `the launcher's rows are a Silo profile's, with no session open`() = runBlocking {
        silo.movie(1, position = 600.0)
        silo.movie(2).releaseDate = "2999-01-01" // announced
        silo.episode(81189, 1, 3)
        silo.nextUp += "episode-tvdb-81189-1-3"
        manager.leave() // in the background: no profile open in the app

        val content = HomeScreenRepository(jellyfin, accounts, Owner(), siloSessions).load()!!
        assertEquals("srv-1", content.serverId)
        assertEquals(listOf("Film 1", "Episode 3"), content.continueWatching.map { it.item.title })
        assertEquals(listOf(false, true), content.continueWatching.map { it.nextUp })
        assertNotNull(content.continueWatching.first().lastPlayedAt)
        assertEquals(listOf("Film 1", "Film 2"), content.recentlyAdded.map { it.item.title })
        assertEquals(
            "an announced title isn't a release",
            listOf("Film 1"),
            content.recentReleases.map { it.item.title },
        )
        assertTrue(content.recentlyAdded.first().item.posterUrl!!.contains("exp=${HomeSilo.EXP}"))
    }

    @Test
    fun `the launcher's row reads past a section cut at its own limit, so a Silo profile keeps 1_0's titles`() =
        runBlocking {
            // TV 1.2 (checks, queue 2): 1.0.x listed 34 here on Silo's Jellyfin layer (20 resumable + 20 next up), 1.1.0
            // 20: the section stops at its own limit and says no has_more, so nothing was read past it
            repeat(14) { silo.movie(it + 1, position = 60.0) }
            repeat(20) { n ->
                silo.episode(1000 + n, 1, 2)
                silo.nextUp += "episode-tvdb-${1000 + n}-1-2"
            }
            silo.sectionCap = 20
            manager.leave()

            val content = HomeScreenRepository(jellyfin, accounts, Owner(), siloSessions).load()!!
            assertEquals(34, content.continueWatching.size)
            assertEquals(List(14) { false } + List(20) { true }, content.continueWatching.map { it.nextUp })
            val more = silo.requests("GET", "/api/v2/catalog").single { it.param("source") == "section" }
            assertEquals("where the section's own 20 ended", "20", more.param("seek"))
        }

    @Test
    fun `the launcher's row is Silo's combined row in its order, at most 20 of each kind`() = runBlocking {
        // TV 1.2.1: as many as before (and as the Jellyfin path's 20 resumed and 20 next), in Silo's order
        repeat(22) { silo.movie(it + 1, position = 60.0) }
        repeat(25) { n ->
            silo.episode(2000 + n, 1, 2)
            silo.nextUp += "episode-tvdb-${2000 + n}-1-2"
        }
        val mixed = (0 until 25).flatMap { n ->
            listOfNotNull("episode-tvdb-${2000 + n}-1-2", "movie-tmdb-${n + 1}".takeIf { n < 22 })
        }
        silo.order += mixed
        manager.leave()

        val content = HomeScreenRepository(jellyfin, accounts, Owner(), siloSessions).load()!!
        val row = content.continueWatching
        val expected = mixed.take(SiloHome.LAUNCHER_MOST * 2).let { first ->
            val films = first.filter { it.startsWith("movie") }.take(20)
            films.toSet() + first.filter { it.startsWith("episode") }.take(20)
        }
        assertEquals(mixed.filter { it in expected }.map(::id), row.map { it.item.id })
        assertEquals(20, row.count { it.nextUp })
        assertEquals(20, row.count { !it.nextUp })
    }

    private suspend fun limit(protection: Protection, pin: String? = null) {
        store.updateData { st -> st.copy(users = st.users.map { it.copy(protection = protection) }) }
        pin?.let { accounts.setPin("srv-1", user.userId, it) }
        val lock = parental.lock
        val inPlace = { lock.value.protection == protection && lock.value.hasPin == (pin != null) }
        waitFor("the profile's lock is in", inPlace)
    }

    @Test
    fun `the launcher leaves out the titles over an age-limited profile's limit`() = runBlocking {
        silo.movie(1, position = 600.0).rating = "R"
        silo.movie(2, position = 300.0).rating = "PG"
        limit(Protection(maxAge = AgeLimit.A12))
        val content = HomeScreenRepository(jellyfin, accounts, Owner(), siloSessions).load()!!
        assertEquals(listOf("Film 2"), content.continueWatching.map { it.item.title })
        assertEquals(listOf("Film 2"), content.recentlyAdded.map { it.item.title })
        assertEquals(listOf("Film 2"), content.recentReleases.map { it.item.title })
    }

    @Test
    fun `a PIN profile whose proof is gone gets empty launcher rows, so the old ones go`() = runBlocking {
        silo.movie(1, position = 600.0)
        store.updateData { st ->
            st.copy(
                users = st.users.map { it.copy(nixieSilo = it.nixieSilo?.copy(hasPin = true, profileToken = null)) },
            )
        }
        val before = homeRequests()
        val content = HomeScreenRepository(jellyfin, accounts, Owner(), siloSessions).load()
        assertNotNull("empty rows, not none (none would keep the old rows)", content)
        assertTrue(
            content!!.continueWatching.isEmpty() && content.recentlyAdded.isEmpty() && content.recentReleases.isEmpty(),
        )
        assertEquals(before, homeRequests())
    }

    @Test
    fun `a Silo profile whose session Silo ended has no launcher rows, and nothing is asked`() = runBlocking {
        store.updateData { it.copy(nixieSilo = emptyList()) }
        val before = homeRequests()
        assertNull(HomeScreenRepository(jellyfin, accounts, Owner(), siloSessions).load())
        assertEquals(before, homeRequests())
    }

    // ---- the other rows

    @Test
    fun `a library's newest titles and the favourites come from the catalog`() = runBlocking {
        silo.movie(1).favorite = true
        silo.movie(2)
        val films = home.views().libraries.first { it.name == "Films" }
        assertEquals(listOf("Film 1", "Film 2"), titles(home.latest(films)))
        val latest = silo.requests("GET", "/api/v2/catalog").single()
        assertEquals("11", latest.param("library_id"))
        assertEquals("-added_at", latest.param("sort"))
        assertEquals(listOf("Film 1"), titles(home.favorites()))
        assertTrue(home.recentAlbums().isEmpty() && home.favoriteSongs().isEmpty())
        assertTrue(titles(home.favorites()).all { it.isNotEmpty() })
        assertEquals(ItemKind.Movie, home.favorites().single().kind)
    }
}
