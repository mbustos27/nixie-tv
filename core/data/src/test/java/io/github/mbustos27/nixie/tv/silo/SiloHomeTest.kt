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
import io.github.mbustos27.nixie.tv.data.NixieRowIds
import io.github.mbustos27.nixie.tv.data.NixieSeeAll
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
    fun `Home's Continue watching is Silo's row's titles under way, and its next episodes are Up next`() {
        silo.movie(1, position = 600.0)
        silo.episode(73587, 1, 2, position = 300.0)
        silo.episode(81189, 1, 3)
        silo.nextUp += "episode-tvdb-81189-1-3"

        val p = load()
        assertTrue(p.settled && !p.failed)
        // desktop 1.23.3: Silo's default Next Up mode, "combined", lists next episodes in Continue Watching and no
        // Next Up row; Home's Up next is those cards
        assertEquals("newest activity first", listOf("Episode 2", "Film 1"), titles(p.content.continueWatching))
        assertEquals(listOf(id("episode-tvdb-81189-1-3")), p.content.upNext.map { it.id })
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

    // ---- desktop 1.23.3: with no Next Up row of Silo's own, its Continue Watching row's next episodes are Up next

    private fun session() = manager.session.value!!.silo!!

    @Test
    fun `with no Next Up row of Silo's, its row's next episodes are Up next and the titles under way stay, in its order`() =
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
            val underWay = listOf("movie-tmdb-1", "episode-tvdb-73587-1-2")
            val next = listOf("episode-tvdb-81189-1-3", "episode-tvdb-90210-2-1")

            val cards = SiloHome.rowCards(session())
            assertEquals(underWay, cards.continueWatching.map { it.contentId })
            assertEquals(listOf("in_progress", "in_progress"), cards.continueWatching.map { it.itemSource })
            assertEquals(next, cards.nextUp.map { it.contentId })
            assertEquals(listOf("next_up", "next_up"), cards.nextUp.map { it.itemSource })
            assertFalse(cards.moreContinue || cards.moreNextUp)
            assertEquals("the one section gave both rows", 1, silo.count("GET /api/v2/home/sections/cw-1/items"))
            assertEquals(0, silo.requests("GET", "/api/v2/catalog").size)

            val p = load()
            assertEquals(underWay.map(::id), p.content.continueWatching.map { it.id })
            assertEquals(next.map(::id), p.content.upNext.map { it.id })
            assertEquals(
                "a next episode has nothing to resume",
                listOf(0L, 0L),
                p.content.upNext.map { it.resumePositionMs },
            )
        }

    @Test
    fun `each row has its own most, so a next episode takes none of Continue watching's places`() = runBlocking {
        // Silo's row: 10 next episodes first, then 20 films under way
        repeat(20) { silo.movie(it + 1, position = 60.0) }
        repeat(10) { n ->
            silo.episode(3000 + n, 1, 2)
            silo.nextUp += "episode-tvdb-${3000 + n}-1-2"
        }
        val films = silo.titles.values.filter { it.type == "movie" }.sortedByDescending { it.updated }.map { it.id }
        silo.order += silo.nextUp + films

        val cards = SiloHome.rowCards(session())
        assertEquals(films.take(SiloHome.CONTINUE_MOST), cards.continueWatching.map { it.contentId })
        assertEquals(silo.nextUp, cards.nextUp.map { it.contentId })
        assertTrue("Silo holds more titles under way than the row shows", cards.moreContinue)
        assertFalse(cards.moreNextUp)

        // and the other way: more next episodes than Up next's most leave Continue watching whole
        val few = SiloHome.rowCards(session(), continueMost = 30, nextUpMost = 4)
        assertEquals(20, few.continueWatching.size)
        assertEquals(silo.nextUp.take(4), few.nextUp.map { it.contentId })
        assertTrue(few.moreNextUp && !few.moreContinue)
    }

    @Test
    fun `a section cut at its own limit gives Up next the next episodes behind it, with one more read`() = runBlocking {
        // the section's own limit is 20: 18 under way and 2 next episodes come, 3 more next episodes are behind
        repeat(18) { silo.movie(it + 1, position = 60.0) }
        repeat(5) { n ->
            silo.episode(4000 + n, 1, 2)
            silo.nextUp += "episode-tvdb-${4000 + n}-1-2"
        }
        val films = silo.titles.values.filter { it.type == "movie" }.sortedByDescending { it.updated }.map { it.id }
        silo.order += films + silo.nextUp
        silo.sectionCap = 20

        val cards = SiloHome.rowCards(session())
        assertEquals(SiloHome.CONTINUE_MOST, cards.continueWatching.size)
        assertEquals(silo.nextUp, cards.nextUp.map { it.contentId })
        assertFalse("nothing is left unread", cards.moreNextUp)
        assertEquals("Continue watching was full: the page was Up next's", 1, sectionPages())
    }

    // the further pages read of a home section (the catalog's source=section)
    private fun sectionPages() = silo.requests("GET", "/api/v2/catalog").count { it.param("source") == "section" }

    @Test
    fun `Home and the launcher read one more page of a section that holds more, and See all reads on`() = runBlocking {
        // neither row fills from the first read, and three more pages are behind it
        repeat(5) { silo.movie(it + 1, position = 60.0) }
        repeat(300) { n ->
            silo.episode(5000 + n, 1, 2)
            silo.nextUp += "episode-tvdb-${5000 + n}-1-2"
        }
        silo.sectionCap = 20

        val cards = SiloHome.rowCards(session())
        assertEquals("Home: one more page, never five", 1, sectionPages())
        assertEquals(5, cards.continueWatching.size)
        assertEquals(silo.nextUp.take(SiloHome.NEXT_UP_MOST), cards.nextUp.map { it.contentId })
        assertTrue(cards.moreNextUp)
        assertEquals(1, silo.count("GET /api/v2/home/sections/cw-1/items"))

        val all = NixieSeeAll(manager, ages, settings).titles(NixieRowIds.UP_NEXT)
        assertEquals("See all: the section to its end (20, then 100, 100 and 85)", 1 + 3, sectionPages())
        assertEquals(SiloRows.SEE_ALL_MOST, all.items.size)
        assertTrue("300 next episodes, 200 shown", all.cut)

        manager.leave()
        val content = HomeScreenRepository(jellyfin, accounts, Owner(), siloSessions).load()!!
        assertEquals("the launcher: one more page", 1 + 3 + 1, sectionPages())
        assertEquals(5 + SiloHome.LAUNCHER_MOST, content.continueWatching.size)
    }

    @Test
    fun `once both rows are full, nothing more of the section is read`() = runBlocking {
        repeat(20) { silo.movie(it + 1, position = 60.0) }
        repeat(20) { n ->
            silo.episode(6000 + n, 1, 2)
            silo.nextUp += "episode-tvdb-${6000 + n}-1-2"
        }
        silo.order += (0 until 20).flatMap { listOf("movie-tmdb-${it + 1}", "episode-tvdb-${6000 + it}-1-2") }
        silo.sectionCap = 40 // full at its own limit: it may hold more

        val cards = SiloHome.rowCards(session())
        assertEquals(SiloHome.CONTINUE_MOST, cards.continueWatching.size)
        assertEquals(SiloHome.NEXT_UP_MOST, cards.nextUp.size)
        assertTrue(cards.moreContinue && cards.moreNextUp)
        assertEquals(0, sectionPages())
    }

    @Test
    fun `an empty Up next never ends with See all, and a page that failed doesn't offer it`() = runBlocking {
        // 150 titles under way and no next episode: the section holds more after Home's one page
        repeat(150) { silo.movie(it + 1, position = 60.0) }
        silo.sectionCap = 20
        val none = SiloHome.rowCards(session())
        assertEquals(1, sectionPages())
        assertTrue(none.nextUp.isEmpty())
        assertFalse("no See all beside the empty line", none.moreNextUp)
        assertTrue(none.moreContinue)

        // two next episodes in the first read, and the page after it fails
        repeat(2) { n ->
            silo.episode(7000 + n, 1, 2)
            silo.nextUp += "episode-tvdb-${7000 + n}-1-2"
        }
        val films = silo.titles.values.filter { it.type == "movie" }.sortedByDescending { it.updated }.map { it.id }
        silo.order += silo.nextUp + films
        silo.routes["GET /api/v2/catalog"] = { HomeSilo.problem(500, "internal") }
        val failed = SiloHome.rowCards(session())
        assertEquals("what the first read gave stands", silo.nextUp, failed.nextUp.map { it.contentId })
        assertEquals(SiloHome.CONTINUE_MOST, failed.continueWatching.size)
        assertFalse("not known to hold more next episodes", failed.moreNextUp)

        // read, and more behind it: See all is offered beside the two
        silo.routes.clear()
        assertTrue(SiloHome.rowCards(session()).moreNextUp)
    }

    @Test
    fun `a show whose episode under way is past Continue watching's most keeps its next episode out of Up next`() =
        runBlocking {
            val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
            SiloHome.logRow = { lines += it }
            silo.movie(1, position = 600.0)
            silo.movie(2, position = 500.0)
            silo.episode(73587, 1, 2, position = 300.0)
            silo.episode(73587, 1, 3)
            silo.episode(81189, 1, 3)
            silo.nextUp += listOf("episode-tvdb-73587-1-3", "episode-tvdb-81189-1-3")
            silo.order += listOf(
                "episode-tvdb-73587-1-3",
                "movie-tmdb-1",
                "movie-tmdb-2",
                "episode-tvdb-73587-1-2", // under way, and past a row of two
                "episode-tvdb-81189-1-3",
            )

            val cards = SiloHome.rowCards(session(), continueMost = 2)
            assertEquals(listOf("movie-tmdb-1", "movie-tmdb-2"), cards.continueWatching.map { it.contentId })
            assertTrue(cards.moreContinue)
            assertEquals(listOf("episode-tvdb-81189-1-3"), cards.nextUp.map { it.contentId })
            assertTrue(
                lines.last(),
                lines.last().endsWith("1 shown (0 in progress, 1 up next), 1 left out (1 in Continue watching)"),
            )
        }

    @Test
    fun `a show under way whose next episode Silo's row holds too is on Home once, and the line counts it left out`() =
        runBlocking {
            val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
            SiloHome.logRow = { lines += it }
            silo.episode(73587, 1, 2, position = 300.0)
            silo.episode(73587, 1, 3)
            silo.episode(81189, 1, 3)
            silo.nextUp += listOf("episode-tvdb-73587-1-3", "episode-tvdb-81189-1-3")
            // the show's next episode comes before its episode under way
            silo.order += listOf("episode-tvdb-73587-1-3", "episode-tvdb-81189-1-3", "episode-tvdb-73587-1-2")

            val cards = SiloHome.rowCards(session())
            assertEquals(listOf("episode-tvdb-73587-1-2"), cards.continueWatching.map { it.contentId })
            assertEquals(listOf("episode-tvdb-81189-1-3"), cards.nextUp.map { it.contentId })
            assertEquals(
                listOf(
                    "Home's Continue watching: Silo's row found by its title key; " +
                        "1 shown (1 in progress, 0 up next), 0 left out",
                    "Home's Up next: Silo's row not listed, its cards taken from Continue watching's row " +
                        "(Silo lists no separate one); 1 shown (0 in progress, 1 up next), " +
                        "1 left out (1 in Continue watching)",
                ),
                lines,
            )
        }

    @Test
    fun `a next_up card with a resume point is under way - it stays in Continue watching, only where the row is split`() =
        runBlocking {
            silo.movie(1, position = 600.0)
            silo.episode(81189, 1, 3, position = 120.0) // Silo calls it next_up, and it has a resume point
            silo.episode(90210, 2, 1)
            silo.nextUp += listOf("episode-tvdb-81189-1-3", "episode-tvdb-90210-2-1")
            silo.order += listOf("episode-tvdb-90210-2-1", "episode-tvdb-81189-1-3", "movie-tmdb-1")

            val cards = SiloHome.rowCards(session())
            assertEquals(listOf("episode-tvdb-81189-1-3", "movie-tmdb-1"), cards.continueWatching.map { it.contentId })
            assertEquals(
                "counted under way",
                listOf("in_progress", "in_progress"),
                cards.continueWatching.map { it.itemSource },
            )
            assertEquals(listOf("episode-tvdb-90210-2-1"), cards.nextUp.map { it.contentId })
            val shown = load().content.continueWatching.first()
            assertEquals(id("episode-tvdb-81189-1-3"), shown.id)
            assertEquals("its press resumes", 120_000L, shown.resumePositionMs)

            // with a Next Up row of Silo's own, nothing changes: the card is that row's
            silo.order.clear()
            silo.separateNextUp = true
            val separate = SiloHome.rowCards(session())
            assertEquals(listOf("movie-tmdb-1"), separate.continueWatching.map { it.contentId })
            assertEquals(silo.nextUp, separate.nextUp.map { it.contentId })
            assertEquals(listOf("next_up", "next_up"), separate.nextUp.map { it.itemSource })
        }

    @Test
    fun `a card with no item_source is a next episode when it has no position`() = runBlocking {
        silo.movie(1, position = 600.0)
        silo.episode(81189, 1, 3)
        silo.nextUp += "episode-tvdb-81189-1-3"
        silo.noItemSource = true // an older Silo

        val cards = SiloHome.rowCards(session())
        assertEquals(listOf("movie-tmdb-1"), cards.continueWatching.map { it.contentId })
        assertEquals(listOf("episode-tvdb-81189-1-3"), cards.nextUp.map { it.contentId })
        assertEquals(listOf("in_progress"), cards.continueWatching.map { it.itemSource })
        assertEquals(listOf("next_up"), cards.nextUp.map { it.itemSource })
    }

    // TV 1.4.2 (the review's finding 3): only an episode is a next episode
    @Test
    fun `a film with no position on a Silo with no item_source is no next episode, and stays in Continue watching`() =
        runBlocking {
            silo.movie(1, position = 600.0)
            silo.movie(2) // listed with nothing to resume
            silo.episode(81189, 1, 3)
            silo.nextUp += listOf("movie-tmdb-2", "episode-tvdb-81189-1-3")
            silo.noItemSource = true // an older Silo

            val cards = SiloHome.rowCards(session())
            assertEquals(listOf("movie-tmdb-1", "movie-tmdb-2"), cards.continueWatching.map { it.contentId })
            assertEquals("episodes only", listOf("episode-tvdb-81189-1-3"), cards.nextUp.map { it.contentId })
        }

    // TV 1.4.2 (the review's finding 4): a later page failing is a failed read for See all, and Home keeps what it read
    @Test
    fun `See all takes a later page that failed as a read that failed, never a short row shown as the whole`() =
        runBlocking {
            // the first read gives 5 films under way and 15 of 300 next episodes; every page after it fails
            repeat(5) { silo.movie(it + 1, position = 60.0) }
            repeat(300) { n ->
                silo.episode(5000 + n, 1, 2)
                silo.nextUp += "episode-tvdb-${5000 + n}-1-2"
            }
            silo.sectionCap = 20
            silo.routes["GET /api/v2/catalog"] = { HomeSilo.problem(500, "internal") }

            val home = SiloHome.rowCards(session())
            assertEquals("Home shows what the first read gave", 15, home.nextUp.size)
            assertEquals(5, home.continueWatching.size)
            assertTrue("and knows both rows may be short", home.nextUpCutShort && home.continueCutShort)

            val seeAll = NixieSeeAll(manager, ages, settings)
            for (row in listOf(NixieRowIds.UP_NEXT, NixieRowIds.CONTINUE)) {
                // a read that failed: the page offers Retry, or keeps what it showed
                val read = runCatching { seeAll.titles(row) }
                assertTrue(
                    "$row: ${read.getOrNull()?.items?.size} titles shown as the whole row",
                    read.exceptionOrNull() is java.io.IOException,
                )
            }

            // asked again once the pages can be read: the whole row
            silo.routes.clear()
            assertEquals(SiloRows.SEE_ALL_MOST, seeAll.titles(NixieRowIds.UP_NEXT).items.size)
            assertFalse(SiloHome.rowCards(session()).nextUpCutShort)
        }

    @Test
    fun `a row of titles under way only leaves Up next empty, and its line says none shown`() = runBlocking {
        val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
        SiloHome.logRow = { lines += it }
        silo.movie(1, position = 600.0)
        val cards = SiloHome.rowCards(session())
        assertEquals(1, cards.continueWatching.size)
        assertTrue(cards.nextUp.isEmpty())
        assertEquals(
            "Home's Up next: Silo's row not listed, its cards taken from Continue watching's row " +
                "(Silo lists no separate one); 0 shown (0 in progress, 0 up next), 0 left out",
            lines.last(),
        )
    }

    @Test
    fun `the section's read failing leaves both rows unread, so Home keeps what it showed of both`() = runBlocking {
        silo.movie(1, position = 600.0)
        silo.episode(81189, 1, 3)
        silo.nextUp += "episode-tvdb-81189-1-3"
        val before = load().content
        assertEquals(1, before.continueWatching.size)
        assertEquals(1, before.upNext.size)

        silo.routes["GET /api/v2/home/sections/cw-1/items"] = { HomeSilo.problem(500, "internal") }
        val p = HomeStart.rows(home, before, NixieHomeSettings(), localNow()).toList().last()
        assertTrue("neither row was answered", p.failed)
        assertFalse(p.continueWatchingAnswered || p.upNextAnswered)
        assertEquals(before.continueWatching, p.content.continueWatching)
        assertEquals("never an empty Up next over a read that failed", before.upNext, p.content.upNext)
        try {
            SiloHome.rowCards(session())
            fail("the read failed")
        } catch (e: SiloError) {
            assertEquals(500, e.status)
        }
    }

    @Test
    fun `the next episodes taken from Silo's row are as Silo lists them, a show last watched over a year ago too`() {
        silo.episode(81189, 1, 2).apply {
            played = true
            finishedAt = daysAgo(400)
        }
        silo.episode(81189, 1, 3)
        silo.nextUp += "episode-tvdb-81189-1-3"
        assertEquals(listOf(id("episode-tvdb-81189-1-3")), load().content.upNext.map { it.id })
        assertEquals("Settings' year reads nothing for it", 0, silo.requests("GET", "/api/v2/progress").size)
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
        }

    @Test
    fun `with no Next Up row of Silo's, Nixie adds no show watched again to Up next`() = runBlocking {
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
    fun `with shows watched again off, a next episode marked watched is left out of Up next, and on it is there`() =
        runBlocking {
            // desktop 1.23.3: a show being watched again comes with its next episode marked watched and no resume
            // point. On (Settings' default), it shows, as on Silo's page (Home's watched filter never takes it out);
            // off, it is left out, in either Next Up mode: Silo's rows aren't asked without them
            silo.movie(1, position = 600.0)
            silo.episode(5, 1, 1).played = true
            silo.episode(5, 1, 2).played = true
            silo.episode(81189, 1, 3)
            silo.nextUp += listOf("episode-tvdb-5-1-2", "episode-tvdb-81189-1-3")
            val again = id("episode-tvdb-5-1-2")
            val fresh = id("episode-tvdb-81189-1-3")
            for (separate in listOf(false, true)) {
                silo.separateNextUp = separate
                for (rewatching in listOf(true, false)) {
                    val what = "separate $separate, rewatching $rewatching"
                    settings.update { it.copy(nixieHome = it.nixieHome.copy(rewatching = rewatching)) }
                    waitFor("the setting is in") { settings.settings.value.nixieHome.rewatching == rewatching }
                    val p = HomeStart.rows(home, null, settings.settings.value.nixieHome, localNow()).toList().last()
                    assertEquals(what, listOf(id("movie-tmdb-1")), p.content.continueWatching.map { it.id })
                    val expected = if (rewatching) listOf(again, fresh) else listOf(fresh)
                    assertEquals(what, expected, p.content.upNext.map { it.id })
                }
            }
            // the line counts it, with no name
            val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
            SiloHome.logRow = { lines += it }
            silo.separateNextUp = false
            SiloHome.rowCards(session(), rules = UpNextRules(rewatching = false))
            assertTrue(
                lines.last(),
                lines.last().endsWith(
                    "1 shown (0 in progress, 1 up next), 1 left out (1 watched again, off in Settings)",
                ),
            )
        }

    @Test
    fun `with shows watched again off, an Up next of watched next episodes only is empty, and one under way stays`() =
        runBlocking {
            silo.episode(5, 1, 2).played = true
            silo.episode(6, 1, 4, position = 90.0).played = true // watched before, under way again: not a next episode
            silo.nextUp += "episode-tvdb-5-1-2"
            val cards = SiloHome.rowCards(session(), rules = UpNextRules(rewatching = false))
            assertTrue(cards.nextUp.isEmpty())
            assertEquals(listOf("episode-tvdb-6-1-4"), cards.continueWatching.map { it.contentId })
            assertFalse("a card left out is no reason for See all", cards.moreNextUp)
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
                "The launcher's Up next: Silo's row not listed, and no Continue watching row to take next episodes " +
                    "from; 0 shown (0 in progress, 0 up next), 0 left out",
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

    private inner class Owner(private val profile: ProfileSettings = ProfileSettings()) : WatchNextProfiles {
        override val ownerKeys: Flow<String?> = flowOf("srv-1/${user.userId}")

        override suspend fun owner() = accounts.current().users.single()

        override suspend fun settingsOf(user: StoredUser) = profile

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
    fun `the launcher's row is the titles under way, then the next episodes of Silo's row, at most 20 of each`() =
        runBlocking {
            // desktop 1.23.3: as Home's two rows, one after the other (the Jellyfin path's 20 resumed and 20 next). The
            // titles under way are the ones the launcher had before, in Silo's order; the next episodes, which Silo's
            // row mixes among them, come after them now, each still a "next" one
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
            val films = mixed.filter { it.startsWith("movie") }.take(SiloHome.LAUNCHER_MOST)
            val next = mixed.filter { it.startsWith("episode") }.take(SiloHome.LAUNCHER_MOST)
            assertEquals((films + next).map(::id), row.map { it.item.id })
            assertEquals(List(20) { false } + List(20) { true }, row.map { it.nextUp })
            assertTrue("a title under way keeps its time", row.take(20).all { it.lastPlayedAt != null })
        }

    @Test
    fun `the launcher lists a show under way once, and no watched next episode with shows watched again off`() =
        runBlocking {
            silo.episode(73587, 1, 2, position = 300.0)
            silo.episode(73587, 1, 3) // its show is under way
            silo.episode(5, 1, 2).played = true // the next one of a show watched again
            silo.episode(81189, 1, 3)
            silo.nextUp += listOf("episode-tvdb-73587-1-3", "episode-tvdb-5-1-2", "episode-tvdb-81189-1-3")
            manager.leave()

            val on = HomeScreenRepository(jellyfin, accounts, Owner(), siloSessions).load()!!
            assertEquals(
                listOf("episode-tvdb-73587-1-2", "episode-tvdb-5-1-2", "episode-tvdb-81189-1-3").map(::id),
                on.continueWatching.map { it.item.id },
            )
            assertEquals(listOf(false, true, true), on.continueWatching.map { it.nextUp })

            val off = ProfileSettings(nixieHome = NixieHomeSettings(rewatching = false))
            val without = HomeScreenRepository(jellyfin, accounts, Owner(off), siloSessions).load()!!
            assertEquals(
                listOf("episode-tvdb-73587-1-2", "episode-tvdb-81189-1-3").map(::id),
                without.continueWatching.map { it.item.id },
            )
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
