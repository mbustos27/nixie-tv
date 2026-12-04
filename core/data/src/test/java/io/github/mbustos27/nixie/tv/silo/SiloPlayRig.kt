// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.DeviceCapabilities
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.HdrType
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.SubtitleBurnIn
import io.github.glacier_jellyfin.androidtv.core.jellyfin.playback.VideoCodecSupport
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.JellyfinOptions
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.ApiClientFactory
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.Assert.assertTrue

/**
 * TV 1.1 (D): a signed-in Silo profile on a [FakeSilo] with Silo's playback ([SiloPlayFake]): the accounts, the
 * session store and Glacier's SessionManager, as the app has them. [close] ends it all.
 */
class SiloPlayRig : AutoCloseable {
    class MemoryStore<T>(start: T) : DataStore<T> {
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

    val silo = FakeSilo()
    val fake = SiloPlayFake(silo)
    private val folder: File = Files.createTempDirectory("nixie-silo-play").toFile()
    val accounts = AccountRepository(MemoryStore(AccountState()))
    val sessions = SiloSessions(accounts, SiloClientFactory(SiloClient.http(), "Living room TV")) { folder }
    val jellyfin = Jellyfin(
        JellyfinOptions(
            context = ContextWrapper(null),
            clientInfo = ClientInfo("Nixie for TV", "1.1.0-test"),
            deviceInfo = DeviceInfo(id = "install", name = "Living room TV"),
            apiClientFactory = NoClients,
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )
    val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), sessions)

    /** A password sign-in of the primary profile, opened: its [SiloSession]. */
    suspend fun signIn(): SiloSession {
        val user = sessions.signIn(
            ServerInfo("srv-1", "Home Silo", silo.address, null),
            SiloAuth(SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "TV"))).login("anna", "pw"),
            SiloAccount("acct-1", "anna", false),
            "dev-1",
            SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true),
            null,
        )
        check(manager.open(user.serverId, user.userId)) { "the profile didn't open" }
        return checkNotNull(manager.session.value?.silo)
    }

    override fun close() {
        silo.close()
        folder.deleteRecursively()
        SiloTripwire.trips.clear()
    }

    companion object {
        /** A 4K HDR TV with Dolby Vision 5 and 8, a receiver that takes AC-3 and E-AC-3, eight channels. */
        val DEVICE = DeviceCapabilities(
            h264 = VideoCodecSupport(3840, 2160, 51, tenBit = false),
            hevc = VideoCodecSupport(3840, 2160, 153, tenBit = true),
            av1 = null,
            vp9 = null,
            otherVideoCodecs = setOf("mpeg2video"),
            audioCodecs = setOf("aac", "ac3", "eac3", "truehd", "mp3"),
            maxAudioChannels = 8,
            passthroughAudio = setOf("ac3", "eac3"),
            hdr = setOf(HdrType.Hdr10, HdrType.DolbyVision),
            dolbyVisionProfiles = setOf(5, 8),
        )

        fun offer(capBps: Int? = null, burnIn: SubtitleBurnIn = SubtitleBurnIn.Auto) =
            SiloPlayOffers.of(DEVICE, burnIn, capBps, "1.1.0", "14")

        suspend fun waitFor(what: String, ok: () -> Boolean) {
            withTimeout(8_000) { while (!ok()) delay(20) }
            assertTrue(what, ok())
        }
    }
}
