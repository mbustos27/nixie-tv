// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength", "MagicNumber", "LongMethod", "CyclomaticComplexMethod")

package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackPosition
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackSource
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * TV 1.1 (D): SiloPlayback against the local Silo QA server, from the PC. Opt-in: `NIXIE_LIVE_SILO=1` (it signs in,
 * so it spends one of the account's sign-ins, and it plays a film for a few seconds). Only Silo's own API at
 * 127.0.0.1:8290. It checks a direct start, its stream opened by the URL's `st` alone, progress and the heartbeat, a
 * seek replan, a track replan, and a stop. Printed: deliveries, statuses, outcomes and counts; never a URL, `st`, a
 * token or the accounts file.
 */
class LiveSiloPlayTest {
    private val folder: File = Files.createTempDirectory("nixie-live-silo-play").toFile()
    private val http = SiloClient.http()
    private val factory = SiloClientFactory(http, "Nixie for TV live check")
    private val deviceId = "nixie-tv-d-live-" + UUID.randomUUID().toString().take(8)
    private val auth = SiloAuth(factory.create(NATIVE, deviceId))
    private val accounts = AccountRepository(MemoryStore())
    private val sessions = SiloSessions(accounts, factory) { folder }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val playback = SiloPlayback(scope)

    @After
    fun tearDown() {
        scope.cancel()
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
            clientInfo = ClientInfo("Nixie for TV", "1.1.0-live"),
            deviceInfo = DeviceInfo(id = "install", name = "PC"),
            apiClientFactory = NoClients,
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )
    private val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), sessions)

    @Test
    fun `playback v3 on the QA server - start, progress, a seek replan, a track replan, a stop`() = runBlocking {
        assumeTrue("set NIXIE_LIVE_SILO=1 to run against the local QA Silo", System.getenv("NIXIE_LIVE_SILO") == "1")
        val (username, password) = credentials()
        val silo = signIn(username, password)
        try {
            play(silo)
        } finally {
            manager.signOut()
        }
        assertEquals("nothing reached a Jellyfin client", emptyList<String>(), SiloTripwire.trips.toList())
    }

    private suspend fun play(silo: SiloSession) {
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        val (card, watch) = film(silo)
        val itemId = mapper.idOf(card)
        val version = watch.versions.first()
        val tracks = SiloTrackMap(version)
        val seconds = (version.durationSeconds ?: 600.0)
        val at = { part: Double -> (seconds * part * 1000).toLong() }
        say(
            "film: ${seconds.toLong()} s, ${version.audioTracks.size} audio, ${version.subtitleTracks.size} subtitles, ${version.markers.size} markers, container ${version.container}, video ${version.codecVideo}",
        )
        val hadProgress = (card.positionSeconds ?: 0.0) > 0
        val offer = SiloPlayRig.offer()

        // 1. a direct start, a fifth in
        val begin = at(0.2)
        val source = playback.open(silo, SiloOpen(itemId, begin, null, null, null, offer))
        val play = checkNotNull(playback.play(source))
        val plan = play.plan
        say(
            "start: ${plan.delivery} (${plan.decisionReason}), method ${source.method}, signed ${SiloPlaySources.signed(
                plan.stream,
            )}, " +
                "header_refresh ${plan.stream.headerRefresh}, headers ${plan.stream.headers.size}, offset ${plan.timeline.offsetSeconds} s, " +
                "player start ${plan.timeline.playerStartSeconds} s, seek anywhere ${plan.timeline.canSeekAnywhere}, " +
                "window ${plan.timeline.windowStartSeconds}..${plan.timeline.windowEndSeconds}, rungs ${plan.qualities.map {
                    it.label
                }}, " +
                "active ${plan.activeQuality}, transformations ${plan.transformations.map { it.name }}, " +
                "subtitle mode ${plan.subtitle?.mode} of ${plan.subtitle?.inventory?.size}, link for ${hoursLeft(
                    play,
                )} h",
        )
        assertTrue("signed URL", SiloPlaySources.signed(plan.stream))
        say("the stream by its st alone: ${fetch(source)}")

        // 2. progress: the player's first position, a report, then the heartbeat's
        playback.started(source, PlaybackPosition(begin, paused = false))
        waitFor("the first sample taken") { play.accepted?.sequence == 1L }
        playback.progress(source, PlaybackPosition(begin + 4_000, paused = false))
        waitFor("the second") { play.accepted?.sequence == 2L }
        say("progress: sequences 1 and 2 taken, position ${play.accepted?.position}")
        waitFor("a heartbeat sample (every 5 s)", 12_000) { (play.accepted?.sequence ?: 0) >= 3 }
        say(
            "heartbeat: sequence ${play.accepted?.sequence}, position ${play.accepted?.position} (moved on from ${(begin + 4_000) / 1000} s while playing)",
        )
        playback.progress(source, PlaybackPosition(begin + 10_000, paused = true))
        waitFor("a paused sample") { play.accepted?.isPaused == true }
        say("paused: taken at ${play.accepted?.position}")

        // 3. a seek replan (outside the window when there is one; Silo's seek_reanchor either way)
        val windowEnd = plan.timeline.windowEndSeconds?.takeIf { it < seconds - 30 }
        val target = windowEnd?.let { ((it + 10) * 1000).toLong() } ?: at(0.6)
        val reanchors = playback.reanchors(source, target)
        play.hint = SiloReplans.SEEK
        val beforePlan = plan.planId
        val beforeExpiry = play.linkExpiresMs()
        val beforeUrl = source.url
        assertTrue(playback.carryOver(source, target))
        val sought = playback.open(silo, SiloOpen(itemId, target, null, null, null, offer))
        val soughtPlan = play.plan
        say(
            "seek replan to ${target / 1000} s (reanchor needed: $reanchors): ${soughtPlan.delivery}, same session ${sought.playSessionId == source.playSessionId}, " +
                "same plan id ${soughtPlan.planId == beforePlan}, new URL ${sought.url != beforeUrl}, source start ${soughtPlan.timeline.sourceStartSeconds} s, " +
                "offset ${soughtPlan.timeline.offsetSeconds} s, link moved ${moved(
                    beforeExpiry,
                    play.linkExpiresMs(),
                )}, link for ${hoursLeft(play)} h",
        )
        assertEquals(source.playSessionId, sought.playSessionId)
        say("the new stream by its st alone: ${fetch(sought)}")

        // 4. a track replan: another audio track, else a subtitle
        val audios = (0 until tracks.version.audioTracks.size).mapNotNull(tracks::audioIndex)
        val audio = audios.firstOrNull { it != sought.audioIndex }
        val subtitle = sought.subtitles.firstOrNull()?.track?.index
        assertTrue(playback.carryOver(sought, target + 5_000))
        val changed = if (audio != null) {
            playback.open(silo, SiloOpen(itemId, target + 5_000, audio, null, null, offer))
        } else {
            playback.open(silo, SiloOpen(itemId, target + 5_000, null, subtitle ?: -1, null, offer))
        }
        say(
            "track replan (${if (audio != null) "audio" else "subtitle"}): ${play.plan.delivery}, same session ${changed.playSessionId == source.playSessionId}, " +
                "audio ${changed.audioIndex} (asked ${audio ?: "-"}), subtitle ${changed.subtitleIndex} (asked ${if (audio == null) subtitle else "-"}), " +
                "selected ${play.plan.selectedTracks?.audio?.index}/${play.plan.selectedTracks?.subtitle?.index}, subtitle mode ${play.plan.subtitle?.mode}",
        )
        say(
            "subtitles of the plan: " +
                play.plan.subtitle?.inventory.orEmpty().joinToString {
                    "${it.combinedIndex} ${it.source}/${it.delivery} url ${it.url != null}"
                } +
                "; the player's: " + changed.subtitles.joinToString { "${it.track.index} ${it.delivery}" } +
                ", artifact ${play.plan.subtitle?.artifact?.format}",
        )
        if (audio != null) assertEquals(audio, changed.audioIndex)

        // 5. the stop
        playback.started(changed, PlaybackPosition(target + 6_000, paused = false))
        waitFor("a sample on the changed plan") { (play.accepted?.position ?: 0.0) >= (target + 6_000) / 1000.0 - 0.5 }
        playback.stopped(changed, target + 7_000)
        waitFor("stopped") { !playback.plays(changed) }
        val after = runCatching {
            silo.send(
                "POST",
                "/api/v2/playback/${segment(play.sessionId)}/progress",
                siloBody(SiloProgressBody(play.installationId, play.lastSequence + 1, 1.0, false)),
            )
        }.exceptionOrNull() as? SiloError
        say("stopped: ended ${play.ended}, a progress after it answers ${after?.status} ${after?.code}")
        assertNotNull("Silo no longer takes progress for it", after)

        // the QA title's resume point as it was
        if (!hadProgress) {
            val cleared = runCatching { silo.send("DELETE", "/api/v2/progress/${segment(card.contentId)}/position") }
            say(
                "resume point cleared again: ${cleared.isSuccess}${(cleared.exceptionOrNull() as? SiloError)?.let {
                    " (${it.status} ${it.code})"
                }.orEmpty()}",
            )
        }
    }

    // a film with the most audio and subtitle tracks of the first ones
    private suspend fun film(silo: SiloSession): Pair<SiloCard, SiloWatch> {
        val items = silo.get("/api/v2/user/libraries").obj().getValue("items")
        val libraries = items.siloAs(ListSerializer(SiloLibrary.serializer()))
        val cards = libraries.filter { it.type == "movies" || it.type == "movie" }.flatMap { library ->
            silo.get(
                "/api/v2/catalog?library_id=${segment(library.id)}&limit=20",
            ).siloAs(SiloPage.serializer(SiloCard.serializer())).items
        }.filter { it.type == "movie" }.take(8)
        assertTrue("a film on the QA server", cards.isNotEmpty())
        val read = cards.mapNotNull { card ->
            runCatching {
                card to silo.get(
                    "/api/v2/watch/${segment(card.contentId)}",
                ).siloAs(SiloWatch.serializer())
            }.getOrNull()
        }.filter { it.second.versions.isNotEmpty() }
        say("films read: ${read.size}")
        return read.maxBy { (_, w) -> w.versions.first().let { it.audioTracks.size * 10 + it.subtitleTracks.size } }
    }

    // the first 64 KB (or the playlist) with no header at all: the URL's st alone
    private fun fetch(source: PlaybackSource): String {
        val builder = Request.Builder().url(source.url)
        if (!source.isHls) builder.header("Range", "bytes=0-65535")
        val request = builder.build()
        return http.newBuilder().followRedirects(true).build().newCall(request).execute().use { r ->
            "HTTP ${r.code}, ${r.header(
                "Content-Type",
            )}, ${r.body.bytes().size} bytes${if (source.isHls) " (playlist)" else ""}"
        }
    }

    private fun hoursLeft(play: SiloPlay): String = play.linkExpiresMs()?.let {
        String.format(
            java.util.Locale.ROOT,
            "%.1f",
            (it - System.currentTimeMillis()) / 3_600_000.0,
        )
    } ?: "?"

    private fun moved(before: Long?, after: Long?): String = if (before == null ||
        after == null
    ) {
        "unknown"
    } else {
        "${(after - before) / 1000} s"
    }

    private suspend fun signIn(username: String, password: String): SiloSession {
        val serverId = auth.serverId()
        val tokens = auth.login(username, password)
        val account = auth.account(tokens.accessToken)
        val profiles = auth.profiles(tokens.accessToken)
        val profile = profiles.firstOrNull { it.isPrimary && !it.hasPin } ?: profiles.first { !it.hasPin }
        val stored = sessions.signIn(ServerInfo(serverId, "QA", NATIVE, null), tokens, account, deviceId, profile, null)
        assertTrue(manager.open(serverId, stored.userId))
        return checkNotNull(manager.session.value?.silo)
    }

    private fun credentials(): Pair<String, String> {
        val file = File(System.getenv("NIXIE_LIVE_SILO_CREDENTIALS") ?: "F:\\Dev\\silo-qa\\qa-credentials.json")
        val root = runCatching { Json.parseToJsonElement(file.readText().removePrefix("\uFEFF")).jsonObject }
            .getOrElse { throw IllegalStateException("the QA accounts file couldn't be read as JSON") }
        val user = root.getValue("user").jsonObject
        return user.getValue("username").jsonPrimitive.content to user.getValue("password").jsonPrimitive.content
    }

    private suspend fun waitFor(
        what: String,
        ms: Long = 8_000,
        ok: () -> Boolean,
    ) {
        withTimeout(ms) { while (!ok()) delay(50) }
        assertTrue(what, ok())
    }

    private fun say(line: String) = println("[live silo play] $line")

    private companion object {
        const val NATIVE = "http://127.0.0.1:8290"
    }
}
