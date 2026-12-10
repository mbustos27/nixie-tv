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
import io.github.glacier_jellyfin.androidtv.core.data.media.FolderRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.LiveTvRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferencesRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsState
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.mbustos27.nixie.tv.data.ContinueWatchingRemovals
import io.github.mbustos27.nixie.tv.data.ContinueWatchingServer
import io.github.mbustos27.nixie.tv.data.HomeStart
import io.github.mbustos27.nixie.tv.data.NixieHomeSettings
import io.github.mbustos27.nixie.tv.data.RemovalNotice
import io.github.mbustos27.nixie.tv.data.localNow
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * TV 1.1 (B): Home and the user data against the local Silo QA server, from the PC (native 127.0.0.1:8290 only).
 * Opt-in: `NIXIE_LIVE_SILO=1` (it signs in, so it spends one of the account's sign-ins). Through Glacier's repositories
 * and Nixie's Home classes with a Silo session: Home's rows, a favourite set and unset, a watched mark set and unset,
 * then Remove from Continue watching and its Undo. Every change is put back as it was found (the QA server is shared);
 * a watched mark leaves a play in the profile's history, as Silo keeps it. The accounts file is read, never printed;
 * nothing printed names a title, a token or a picture address: counts and yes/no only.
 */
class LiveSiloHomeTest {
    private val folder: File = Files.createTempDirectory("nixie-live-silo-home").toFile()
    private val factory = SiloClientFactory(SiloClient.http(), "Nixie for TV live check")
    private val deviceId = "nixie-tv-b-live-" + UUID.randomUUID().toString().take(8)
    private val auth = SiloAuth(factory.create(NATIVE, deviceId))
    private val accounts = AccountRepository(Memory(AccountState()))
    private val sessions = SiloSessions(accounts, factory) { folder }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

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
    private val details =
        DetailRepository(manager, ages, ServerPreferencesRepository(manager), FolderRepository(manager, ages, settings))

    @After
    fun tearDown() {
        scope.cancel()
        folder.deleteRecursively()
    }

    @Test
    fun `Home's rows, a favourite, a watched mark, then a remove and its Undo on the QA server`() = runBlocking {
        assumeTrue("set NIXIE_LIVE_SILO=1 to run against the local QA Silo", System.getenv("NIXIE_LIVE_SILO") == "1")
        SiloHome.forget()
        SiloTripwire.trips.clear()
        signIn()
        val silo = manager.session.value!!.silo!!
        try {
            rows(silo)
            val film = quietFilm(silo)
            favourite(silo, film)
            watched(silo, film)
            removeAndUndo(silo, film)
            say("requests that reached Glacier's Jellyfin client: ${SiloTripwire.trips.size}")
            assertTrue(SiloTripwire.trips.isEmpty())
        } finally {
            manager.signOut() // the account's session ends on Silo
        }
    }

    /**
     * What Silo's Up next does that Jellyfin's Next Up is told (the review's Minor 5): a show watched again (Jellyfin's
     * `enableRewatching`) and a show last watched more than a year ago (Nixie's 365-day cutoff). A show with no user
     * data is used, and every mark is taken off again at the end (a play stays in the profile's history).
     */
    @Test
    fun `Up next on the QA server - rewatching and the year's cutoff`() = runBlocking {
        assumeTrue("set NIXIE_LIVE_SILO=1 to run against the local QA Silo", System.getenv("NIXIE_LIVE_SILO") == "1")
        SiloHome.forget()
        signIn()
        val silo = manager.session.value!!.silo!!
        try {
            UpNextProbe(silo).run()
        } finally {
            manager.signOut()
        }
    }

    @Suppress("LongMethod") // the probe's three steps, in order
    private inner class UpNextProbe(private val silo: SiloSession) {
        private lateinit var show: String
        private lateinit var episodes: List<SiloEpisode>

        suspend fun run() {
            check(quietShow()) { "a show with three episodes and no user data on the QA server" }
            val first = episodes[0].contentId
            val second = episodes[1].contentId
            try {
                // the first episode's file length (its page's first version), else its runtime
                val page = silo.get("/api/v2/catalog/items/${segment(first)}").siloAs(SiloCard.serializer())
                val ms = page.versions.firstOrNull()?.duration?.let { it * 1000 } ?: ((page.runtime ?: 30) * 60_000L)
                say(
                    "the first episode's length: ${ms / 1000} s (its file's: ${page.versions.firstOrNull()?.duration != null})",
                )

                // 1: the first episode watched now
                silo.send("POST", "/api/v2/watched/${segment(first)}")
                val finished = silo.get("/api/v2/progress?status=completed&limit=50").obj()["items"]
                    ?.siloAs(kotlinx.serialization.builtins.ListSerializer(ProgressRow.serializer())).orEmpty()
                    .any { it.mediaItemId == first }
                say("watched now: in the completed progress list $finished")
                val plain = SiloHome.rowCards(silo, 100, 100)
                val card = (plain.continueWatching + plain.nextUp)
                    .firstOrNull { it.contentId == second && it.itemSource == "next_up" }
                say(
                    "watched now: the next episode in Up next ${card != null}; its card has a rating ${card?.contentRating != null}",
                )
                reset()

                // 2: what sync/progress does with a finished position and with a date 400 days back
                sync(first, ms * 98 / 100, ms, null)
                say(
                    "98% now: completed ${progress(
                        "completed",
                        first,
                    ) != null}, under way ${progress("in_progress", first) != null}",
                )
                reset()
                val longAgo = java.time.Instant.now().minus(java.time.Duration.ofDays(400)).toString()
                sync(first, ms / 2, ms, longAgo)
                val half = progress("in_progress", first)
                say("half way, dated 400 days ago: under way ${half != null}, dated ${daysAgo(half)} days ago")
                reset()
                sync(first, ms * 98 / 100, ms, longAgo)
                val dated = progress("completed", first)
                val old = SiloHome.rowCards(silo, 100, 100)
                    .let { it.continueWatching + it.nextUp }
                    .any { it.contentId == second }
                say(
                    "98%, dated 400 days ago: completed ${dated != null}, dated ${daysAgo(
                        dated,
                    )} days ago; the next in Up next $old",
                )
                reset()

                // 3: the whole show watched, then its first episode watched again
                silo.send("POST", "/api/v2/watched/${segment(show)}")
                sync(first, ms / 2, ms, null)
                val again = SiloHome.rowCards(silo, 100, 100)
                val underWay = again.continueWatching.any { it.contentId == first }
                say("watched again, under way: in Continue watching $underWay")
                silo.send("POST", "/api/v2/watched/${segment(first)}") // a rewatch under way: another play
                val rewatch = SiloHome.rowCards(silo, 100, 100)
                    .let { it.continueWatching + it.nextUp }
                    .firstOrNull { it.contentId == second }
                say(
                    "watched again, finished: the next (watched) episode in Up next ${rewatch != null}, marked watched ${rewatch?.userState?.played}",
                )
            } finally {
                reset()
                val left = episodes()
                say(
                    "put back as found: ${left.none {
                        it.userData?.played == true || (it.userData?.positionSeconds ?: 0.0) > 0
                    }}",
                )
            }
        }

        private suspend fun progress(status: String, content: String) =
            silo.get("/api/v2/progress?status=$status&limit=50").obj()["items"]
                ?.siloAs(kotlinx.serialization.builtins.ListSerializer(ProgressRow.serializer())).orEmpty()
                .firstOrNull { it.mediaItemId == content }

        private fun daysAgo(row: ProgressRow?) =
            row?.updatedAt?.let { SiloHome.instantMs(it) }?.let { (System.currentTimeMillis() - it) / 86_400_000 }

        private suspend fun reset() {
            silo.send("DELETE", "/api/v2/watched/${segment(show)}")
        }

        private suspend fun sync(
            content: String,
            positionMs: Long,
            durationMs: Long,
            at: String?,
        ) {
            val body = kotlinx.serialization.json.buildJsonObject {
                put(
                    "items",
                    kotlinx.serialization.json.buildJsonArray {
                        add(
                            kotlinx.serialization.json.buildJsonObject {
                                put("media_item_id", kotlinx.serialization.json.JsonPrimitive(content))
                                put("position_ms", kotlinx.serialization.json.JsonPrimitive(positionMs))
                                put("duration_ms", kotlinx.serialization.json.JsonPrimitive(durationMs))
                                put("force_overwrite", kotlinx.serialization.json.JsonPrimitive(true))
                                at?.let { put("updated_at", kotlinx.serialization.json.JsonPrimitive(it)) }
                            },
                        )
                    },
                )
            }
            val answer = silo.send("POST", "/api/v2/sync/progress", body).siloAs(SiloSyncAnswer.serializer())
            check(answer.items.singleOrNull()?.status == "success") { "a position wasn't taken" }
        }

        private suspend fun episodes(): List<SiloEpisode> {
            val seasons = silo.get("/api/v2/catalog/series/${segment(show)}/seasons")
                .siloAs(SiloPage.serializer(SiloSeason.serializer())).items
            val season = seasons.firstOrNull { !it.isSpecials } ?: return emptyList()
            return silo.get("/api/v2/catalog/items/${segment(season.contentId)}/episodes")
                .siloAs(SiloPage.serializer(SiloEpisode.serializer())).items
        }

        private suspend fun quietShow(): Boolean {
            val shows = silo.get("/api/v2/catalog?type=series&limit=50&skip_total=true")
                .siloAs(SiloPage.serializer(SiloCard.serializer())).items
            for (candidate in shows) {
                show = candidate.contentId
                episodes = episodes().sortedBy { it.episodeNumber ?: 0 }
                val quiet = episodes.none { it.userData?.played == true || (it.userData?.positionSeconds ?: 0.0) > 0 }
                if (episodes.size >= 3 && quiet && candidate.userState?.played != true) {
                    say(
                        "shows read: ${shows.size}; a quiet one found (its card has a rating ${candidate.contentRating != null})",
                    )
                    return true
                }
            }
            return false
        }
    }

    @kotlinx.serialization.Serializable
    private data class ProgressRow(
        @kotlinx.serialization.SerialName("media_item_id") val mediaItemId: String = "",
        @kotlinx.serialization.SerialName("updated_at") val updatedAt: String? = null,
    )

    private suspend fun signIn() {
        val (username, password) = credentials()
        val serverId = auth.serverId()
        val tokens = auth.login(username, password)
        val account = auth.account(tokens.accessToken)
        val profiles = auth.profiles(tokens.accessToken)
        val profile = profiles.firstOrNull { it.isPrimary && !it.hasPin } ?: profiles.first { !it.hasPin }
        val stored = sessions.signIn(ServerInfo(serverId, "QA", NATIVE, null), tokens, account, deviceId, profile, null)
        assertTrue(manager.open(serverId, stored.userId))
    }

    // Home's two rows and the top bar's libraries, as HomeStart loads them; what Silo's section and pictures say
    private suspend fun rows(silo: SiloSession) {
        val p = HomeStart.rows(home, null, NixieHomeSettings(), localNow()).toList().last()
        say(
            "Home: settled ${p.settled}, failed ${p.failed}; Continue watching ${p.content.continueWatching.size}, " +
                "Up next ${p.content.upNext.size}, top bar libraries ${p.content.libraries.size}",
        )
        assertTrue(p.settled && !p.failed)
        assertTrue(p.content.libraries.isNotEmpty())
        val heads = silo.get(
            "/api/v2/home/sections?image_size=small&item_limit=1",
        ).siloAs(SiloSectionHeads.serializer())
        say(
            "home sections: ${heads.sections.size}, a Continue watching one: ${heads.sections.any {
                it.sectionType == "continue_watching"
            }}",
        )
        val cards = SiloHome.rowCards(silo)
        say("one read: ${cards.continueWatching.size} under way, ${cards.nextUp.size} up next")
        val picture = (p.content.continueWatching + p.content.upNext + home.latest(p.content.libraries.first()))
            .firstNotNullOfOrNull { it.backdropUrl ?: it.posterUrl }
        val exp = picture?.toHttpUrlOrNull()?.queryParameter("exp")?.toLongOrNull()
        val hours = exp?.let { (it * 1000 - System.currentTimeMillis()) / 3_600_000.0 }
        say("a picture's signature: exp given ${exp != null}, ends in ${hours?.let { "%.1f h".format(it) } ?: "?"}")
    }

    // a film with no favourite, no watched mark and no resume point, so every change below is put back as found
    private suspend fun quietFilm(silo: SiloSession): MediaItem {
        val films = home.views().libraries.flatMap { home.latest(it) }.filter { it.kind.name == "Movie" }
        val film = films.firstOrNull { !it.isFavorite && !it.played && it.resumePositionMs == 0L }
        assertNotNull("a film with no user data on the QA server", film)
        say("films read: ${films.size}; a quiet one found")
        return film!!.also { state(silo, it.id) }
    }

    private suspend fun state(silo: SiloSession, id: UUID): SiloCard {
        val content = SiloHome.contentId(silo, id)!!
        return silo.get("/api/v2/catalog/items/${segment(content)}?image_size=small").siloAs(SiloCard.serializer())
    }

    private suspend fun favourite(silo: SiloSession, film: MediaItem) {
        details.setFavorite(film.id, true)
        val on = state(silo, film.id).userState?.isFavorite
        val inRow = home.favorites().any { it.id == film.id }
        details.setFavorite(film.id, false)
        val off = state(silo, film.id).userState?.isFavorite
        say("favourite: set $on, in the favourites row $inRow, unset ${off == false}")
        assertEquals(true, on)
        assertTrue(inRow)
        assertEquals(false, off)
    }

    private suspend fun watched(silo: SiloSession, film: MediaItem) {
        details.setPlayed(film.id, true)
        val on = state(silo, film.id).userState?.played
        details.setPlayed(film.id, false)
        val off = state(silo, film.id).userState?.played
        say("watched: marked $on, unmarked ${off == false}")
        assertEquals(true, on)
        assertEquals(false, off)
    }

    // a resume point made for the film (it had none), then Remove from Continue watching and its Undo; the resume point
    // is cleared at the end, as the film was found
    private suspend fun removeAndUndo(silo: SiloSession, film: MediaItem) {
        val at = 754_000L // 12:34
        SiloHome.setPosition(silo, film.id, at * 10_000)
        val before = state(silo, film.id)
        val contentId = SiloHome.contentId(silo, film.id)
        val card = SiloHome.rowCards(silo).continueWatching.firstOrNull { it.contentId == contentId }
        val where = when {
            before.positionSeconds != null -> "the card's own"
            before.userData?.positionSeconds != null -> "user_data"
            else -> "none"
        }
        val made = position(before) == at
        say("resume point made: $made (the title's page carries it in: $where); in Continue watching: ${card != null}")
        assertEquals(at, position(before))
        assertNotNull(card)
        val item = SiloMapper(silo.siloUrl, silo.ids).item(card!!)
        val removals = ContinueWatchingRemovals(scope, ContinueWatchingServer(manager), profile = {
            manager.session.value?.let { "${it.server.id}/${it.user.userId}" }
        }, undoMs = 60_000)
        val notices = scope.async(start = CoroutineStart.UNDISPATCHED) { removals.notices.first() }
        val undone = scope.async(start = CoroutineStart.UNDISPATCHED) { removals.undone.first() }
        try {
            removals.remove(item, 0)
            withTimeout(15_000) { while (removals.pending.value[item.id]?.before == null) delay(20) }
            val removed = state(silo, film.id)
            val gone = SiloHome.rowCards(silo).continueWatching.none { it.contentId == card.contentId }
            say(
                "removed: resume point cleared ${position(removed) == 0L}, out of Continue watching $gone, " +
                    "watched mark kept ${removed.userState?.played == before.userState?.played}",
            )
            assertTrue(position(removed) == 0L && gone)

            removals.undo(item.id)
            withTimeout(15_000) { undone.await() }
            val notice = if (notices.isCompleted) notices.await() else null
            val back = state(silo, film.id)
            val again = SiloHome.rowCards(silo).continueWatching.any { it.contentId == card.contentId }
            val ms = position(back)
            say("Undo: notice ${notice ?: "none"}, resume point back ${ms == at}, back in Continue watching $again")
            assertEquals(null, notice as RemovalNotice?)
            assertEquals(at, ms)
            assertTrue(again)
        } finally {
            SiloHome.setPosition(silo, film.id, 0) // as found: no resume point
            val last = state(silo, film.id)
            val none = position(last) == 0L
            say("put back as found: no resume point $none, not watched ${last.userState?.played == false}")
            assertFalse(last.userState?.played == true)
        }
    }

    // the resume point as Nixie reads it (SiloUserData: the card's own, else its user_data), in ms
    private fun position(card: SiloCard) = SiloUserData.of(card).positionMs

    private fun credentials(): Pair<String, String> {
        val file = File(System.getenv("NIXIE_LIVE_SILO_CREDENTIALS") ?: "F:\\Dev\\silo-qa\\qa-credentials.json")
        val root = runCatching { Json.parseToJsonElement(file.readText().removePrefix("\uFEFF")).jsonObject }
            .getOrElse { throw IllegalStateException("the QA accounts file couldn't be read as JSON") }
        val user = root.getValue("user").jsonObject
        return user.getValue("username").jsonPrimitive.content to user.getValue("password").jsonPrimitive.content
    }

    private fun say(line: String) = println("[live silo home] $line")

    private companion object {
        const val NATIVE = "http://127.0.0.1:8290"
    }
}
