// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength", "MagicNumber", "LongMethod", "CyclomaticComplexMethod")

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
 * TV 1.1.1 (the fix round's B3 and B7): two questions to the local Silo QA server, from the PC. Opt-in:
 * `NIXIE_LIVE_SILO=1` (it signs in, and opens a film twice for a moment). Only Silo's own API at 127.0.0.1:8290.
 * B7: does `settings/values/effective` answer for a profile (Settings' language rows said "cannot be reached")? B3: does
 * a plan name a rung (`active_quality`) on an uncapped play, and on a capped one? Printed: outcomes, statuses and rung
 * labels; never a URL, `st`, a token or the accounts file.
 */
class LiveSiloFixRoundTest {
    private val folder: File = Files.createTempDirectory("nixie-live-silo-fix").toFile()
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
            clientInfo = ClientInfo("Nixie for TV", "1.1.1-live"),
            deviceInfo = DeviceInfo(id = "install", name = "PC"),
            apiClientFactory = NoClients,
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )
    private val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), sessions)

    @Test
    fun `settings effective answers, and what a plan names as its quality`() = runBlocking {
        assumeTrue("set NIXIE_LIVE_SILO=1 to run against the local QA Silo", System.getenv("NIXIE_LIVE_SILO") == "1")
        val (username, password) = credentials()
        val silo = signIn(username, password)
        try {
            // B7: Settings' language rows on Silo
            val read = runCatching { SiloPreferences.standalone().read(silo) }
            say(
                "settings/values/effective: " + read.fold(
                    {
                        "answered; audio language set ${it.audioLanguage != null}, subtitle language set ${it.subtitleLanguage != null}, mode ${it.subtitleMode}"
                    },
                    { e ->
                        (e as? SiloError)?.let { "refused ${it.status} ${it.code} ${it.failure}" }
                            ?: e.javaClass.simpleName
                    },
                ),
            )
            // B3: the quality a plan names
            plans(silo)
        } finally {
            manager.signOut()
        }
        assertEquals("nothing reached a Jellyfin client", emptyList<String>(), SiloTripwire.trips.toList())
    }

    private suspend fun plans(silo: SiloSession) {
        val mapper = SiloMapper(silo.siloUrl, silo.ids)
        val (card, _) = film(silo)
        val itemId = mapper.idOf(card)
        val hadProgress = (card.positionSeconds ?: 0.0) > 0
        for (cap in listOf<Int?>(null, 1_500_000)) {
            val offer = SiloPlayRig.offer(cap)
            val opened = runCatching { playback.open(silo, SiloOpen(itemId, 60_000, null, null, null, offer)) }
            val source = opened.getOrElse { e ->
                say(
                    "cap ${cap?.let {
                        "${it / 1000} kbit/s"
                    } ?: "none"}: refused ${(e as? SiloPlayRefused)?.reason ?: e.javaClass.simpleName}",
                )
                null
            } ?: continue
            val play = checkNotNull(playback.play(source))
            val plan = play.plan
            say(
                "cap ${cap?.let { "${it / 1000} kbit/s" } ?: "none"}: ${plan.delivery} (${plan.decisionReason}), " +
                    "rungs ${plan.qualities.map {
                        it.label
                    }}, active_quality ${plan.activeQuality}, play quality ${play.quality}, " +
                    "offer cap ${offer.bandwidthCapKbps}, stepped down (1.1.1 rule) ${SiloPlayback.steppedDownBy(
                        offer,
                        play.quality,
                    )}, " +
                    "stepped down (1.1.0 rule) ${play.quality != SiloPlay.AUTO}",
            )
            playback.stopped(source, 61_000)
            withTimeout(8_000) { while (playback.plays(source)) delay(50) }
        }
        if (!hadProgress) {
            val cleared = runCatching { silo.send("DELETE", "/api/v2/progress/${segment(card.contentId)}/position") }
            say("resume point cleared again: ${cleared.isSuccess}")
        }
    }

    // the first film with a file
    private suspend fun film(silo: SiloSession): Pair<SiloCard, SiloWatch> {
        val items = silo.get("/api/v2/user/libraries").obj().getValue("items")
        val libraries = items.siloAs(ListSerializer(SiloLibrary.serializer()))
        val cards = libraries.filter { it.type == "movies" || it.type == "movie" }.flatMap { library ->
            silo.get(
                "/api/v2/catalog?library_id=${segment(library.id)}&limit=20",
            ).siloAs(SiloPage.serializer(SiloCard.serializer())).items
        }.filter { it.type == "movie" }.take(8)
        assertTrue("a film on the QA server", cards.isNotEmpty())
        return cards.firstNotNullOf { card ->
            runCatching {
                card to silo.get("/api/v2/watch/${segment(card.contentId)}").siloAs(SiloWatch.serializer())
            }.getOrNull()?.takeIf { it.second.versions.isNotEmpty() }
        }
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

    private fun say(line: String) = println("[live silo fix] $line")

    private companion object {
        const val NATIVE = "http://127.0.0.1:8290"
    }
}
