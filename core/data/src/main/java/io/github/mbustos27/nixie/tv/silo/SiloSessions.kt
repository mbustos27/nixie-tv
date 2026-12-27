// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("TooManyFunctions")

package io.github.mbustos27.nixie.tv.silo

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.Session
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.jellyfin.DeviceIds
import io.github.mbustos27.nixie.tv.jellyfin.deviceFor
import io.github.mbustos27.nixie.tv.jellyfin.installDeviceId
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import org.jellyfin.sdk.Jellyfin

/**
 * TV 1.1 (S0): makes [SiloClient]s for Silo's own addresses: one HTTP client, the TV's device name (the one the
 * Jellyfin path sends, so the TV is one device to the server), and one [SiloPause] per account.
 */
@Singleton
class SiloClientFactory(private val http: OkHttpClient, val deviceName: String) {
    @Inject
    constructor(jellyfin: Jellyfin) : this(SiloClient.http(), jellyfin.deviceFor(null).name)

    private val pauses = ConcurrentHashMap<String, SiloPause>()

    /** A client of [base] as [deviceId]; requests of the same [pauseKey] (an account) share their pauses. */
    fun create(
        base: String,
        deviceId: String,
        pauseKey: String? = null,
    ): SiloClient = SiloClient(
        http,
        base,
        SiloDevice(SiloDevice.cleanId(deviceId) ?: DeviceIds.fresh(), deviceName),
        pauseKey?.let { pauses.getOrPut(it) { SiloPause() } } ?: SiloPause(),
    )

    /** A new device id for a sign-in attempt (Silo's rule: `[A-Za-z0-9._:-]`, at most 128). */
    fun freshDeviceId(): String = DeviceIds.fresh()

    /** TV 1.1 (E): the pause of the account [pauseKey]; the events socket waits it out before it asks for a ticket. */
    fun pauseOf(pauseKey: String): SiloPause = pauses.getOrPut(pauseKey) { SiloPause() }

    companion object {
        /** Tests and the places with no graph: a plain client. */
        fun plain(): SiloClientFactory = SiloClientFactory(SiloClient.http(), "Nixie for TV")
    }
}

/**
 * TV 1.1 (S0): the native Silo sessions on this TV, kept in the accounts file ([StoredSiloSession]: encrypted as the
 * Jellyfin tokens are). The rules, as desktop 1.11 learned them on the QA server:
 * - **One stored session per account**, shared by its profiles. The refresh token rotates at every refresh, so two
 *   sessions of one account would spend each other's tokens.
 * - **Refreshed one at a time, under its own job:** the refresh runs to its end in this object's scope, bounded by
 *   [refreshBoundMs], whatever the caller does, so a cancelled caller never loses the new pair (the old refresh token
 *   is spent once Silo answered). Callers that asked meanwhile take that one refresh's pair.
 * - **Before a request** at [StoredSiloSession.REFRESH_AT] of the token's life (or its last minute); **after a 401**,
 *   one refresh and one replay.
 * - **A refused refresh ends the session:** it is forgotten here, [ended] says so, and its profiles need a sign-in
 *   again. A 503 or a dropped connection keeps the tokens for the next try.
 * Nothing here logs a token, a password or a PIN.
 */
@Singleton
class SiloSessions internal constructor(
    private val accounts: AccountRepository,
    val clients: SiloClientFactory,
    private val idsFolder: () -> File,
) {
    @Inject
    constructor(
        accounts: AccountRepository,
        clients: SiloClientFactory,
        @ApplicationContext context: Context,
    ) : this(accounts, clients, { SiloIdMap.folderIn(context.filesDir) })

    /** The clock (ms); tests set their own. */
    internal var now: () -> Long = System::currentTimeMillis

    /** How long a refresh may take, whatever the request that asked for it. */
    internal var refreshBoundMs = REFRESH_BOUND_MS

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val inFlight = HashMap<String, Deferred<StoredSiloSession>>()
    private val idMaps = ConcurrentHashMap<String, SiloIdMap>()
    private val _ended = MutableSharedFlow<String>(extraBufferCapacity = ENDED_BUFFER)

    /** A session Silo ended (its refresh was refused): the server id. Its profiles ask for a sign-in again (stream E). */
    val ended: SharedFlow<String> = _ended.asSharedFlow()

    // ---- the sign-in

    /**
     * A native sign-in is kept: [server] (Silo's own address, its `system/identity` id) is remembered, the account's
     * one session is [tokens] (any earlier one of the account is ended on Silo), and the profile is a [StoredUser]
     * keyed by [SiloIds.profileUser]. Returns that profile, ready for [SessionManager.open].
     */
    suspend fun signIn(
        server: ServerInfo,
        tokens: SiloTokens,
        account: SiloAccount,
        deviceId: String,
        profile: SiloProfileInfo,
        profileToken: String?,
    ): StoredUser {
        val at = now()
        val session = StoredSiloSession.from(server.id, server.address, tokens, account.id, deviceId, at)
            .copy(accountName = account.username.ifEmpty { tokens.accountName })
        val user = StoredUser(
            serverId = server.id,
            userId = SiloIds.profileUser(account.id, profile.id).toString(),
            name = profile.name,
            primaryImageTag = null,
            accessToken = null,
            lastUsedAt = at,
            nixieSilo = StoredSiloProfile(
                accountId = account.id,
                profileId = profile.id,
                profileToken = profileToken?.takeIf { it.isNotEmpty() },
                primary = profile.isPrimary,
                hasPin = profile.hasPin || !profileToken.isNullOrEmpty(),
            ),
        )
        val before = accounts.current().nixieSilo.firstOrNull { it.key == session.key }
        withContext(NonCancellable) { accounts.nixieUpdate { it.withSiloSignIn(server, session, user, at) } }
        if (before != null && !before.samePair(session)) endOnSilo(before) // its refresh token is now no one's
        Log.i(
            TAG,
            "A native sign-in is kept for this account (${if (profile.isPrimary) "primary" else "another"} profile)",
        )
        return accounts.current().users.first { it.serverId == user.serverId && it.userId == user.userId }
    }

    // ---- opening a profile

    /**
     * Glacier's [Session] for a stored Silo profile: its Jellyfin `api` is a [SiloTripwire] (Glacier's own calls fail
     * loudly, none reaches the network) and [Session.silo] talks to Silo's own API as the profile. Null for a Jellyfin
     * profile, when the account has no stored session (it signed out, or Silo ended it), and for a PIN profile whose
     * proof went with a replaced session ([StoredSiloProfile.needsPin]: [verifyPin] first).
     */
    suspend fun session(
        server: StoredServer,
        user: StoredUser,
        jellyfin: Jellyfin,
    ): Session? {
        val profile = user.nixieSilo ?: return null
        if (profile.needsPin) return null // its proof went with a replaced session: the PIN first (verifyPin)
        val stored = accounts.current().nixieSiloSessionOf(user) ?: return null
        val silo = SiloSession(server.id, stored.siloUrl, profile.accountId, profile.acting, ids(server.id), this)
        val clientInfo = checkNotNull(jellyfin.clientInfo) { "The SDK was set up without a client" }
        val device = jellyfin.deviceFor(null).copy(id = stored.deviceId)
        return Session(
            server,
            user,
            SiloTripwire(clientInfo, device),
            installDeviceId = jellyfin.installDeviceId,
            silo = silo,
        )
    }

    /**
     * The review's Major 1: a PIN profile's PIN, checked on the account's current session (no new sign-in, so the other
     * profiles keep their proofs), and its new proof kept. True when the PIN was right; false for a wrong one. Never
     * repeated by itself (five wrong PINs lock the profile). Throws [SiloError]: `no_session` when the account has none.
     */
    suspend fun verifyPin(
        serverId: String,
        userId: String,
        pin: String,
    ): Boolean {
        val user = accounts.current().users.firstOrNull { it.serverId == serverId && it.userId == userId }
        val profile = user?.nixieSilo ?: throw noSession()
        var session = accounts.current().nixieSiloSessionOf(user) ?: throw noSession()
        if (session.refreshDue(now())) session = refresh(session.key, session)
        val proof = SiloAuth(client(session)).verifyPin(session.accessToken, profile.profileId, pin) ?: return false
        withContext(NonCancellable) { accounts.nixieUpdate { it.withSiloProof(serverId, userId, proof) } }
        return true
    }

    /**
     * The id map of a Silo server (its name-based ids, saved per server); one per server for the run. It saves itself
     * 5 s after new names, at a sign-out, and when the app goes to the background (the review's Minor 8).
     */
    fun ids(serverId: String): SiloIdMap = idMaps.getOrPut(serverId) {
        watchBackground()
        SiloIdMap(idsFolder(), serverId, ID_FLUSH_MS)
    }

    /** Every id map saved now (what came in since the last save). Never throws. */
    fun flushIds() = idMaps.values.forEach { it.flush() }

    /** Whether the app is in the front (any screen started); tests give their own. */
    internal var foreground: Flow<Boolean> = flow {
        emitAll(ProcessLifecycleOwner.get().lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) })
    }

    private val watching = java.util.concurrent.atomic.AtomicBoolean()

    // the app going to the background saves the id maps: a TV app is ended there without a word
    private fun watchBackground() {
        if (!watching.compareAndSet(false, true)) return
        scope.launch {
            try {
                foreground.distinctUntilChanged().collect { inFront -> if (!inFront) flushIds() }
            } catch (e: IllegalStateException) {
                Log.i(TAG, "The app's foreground can't be followed (${e.javaClass.simpleName}); maps save on their own")
            }
        }
    }

    // ---- signing out

    /**
     * A Silo profile signs out or is removed from this TV ([SessionManager.signOut], [SessionManager.removeFromDevice]):
     * its link to the account's session goes, and when no other profile of the account uses the session any more, the
     * session is ended on Silo and forgotten. Never throws; ending on Silo is bounded.
     */
    suspend fun signOut(serverId: String, userId: String) {
        var gone: List<StoredSiloSession> = emptyList()
        withContext(NonCancellable) {
            accounts.nixieUpdate { state ->
                val without = state.withoutSiloProfile(serverId, userId)
                gone = without.unusedSiloSessions()
                gone.fold(without) { s, unused -> s.withoutSiloSession(unused.key) }
            }
        }
        gone.forEach { endOnSilo(it) }
        withContext(Dispatchers.IO) { flushIds() } // the review's Minor 8: the names met so far are kept
    }

    /** Sessions no profile uses any more (a server removed with its profiles): ended on Silo and forgotten. */
    suspend fun forgetUnused() {
        var gone: List<StoredSiloSession> = emptyList()
        withContext(NonCancellable) {
            accounts.nixieUpdate { state ->
                gone = state.unusedSiloSessions()
                gone.fold(state) { s, unused -> s.withoutSiloSession(unused.key) }
            }
        }
        gone.forEach { endOnSilo(it) }
    }

    private fun endOnSilo(session: StoredSiloSession) {
        scope.launch {
            runCatching {
                withTimeout(LOGOUT_BOUND_MS) { SiloAuth(client(session)).logout(session.accessToken) }
            }.onFailure { Log.i(TAG, "Ending a native session on Silo took too long; it is left to expire") }
        }
    }

    // ---- requests

    internal fun client(session: StoredSiloSession): SiloClient = clients.create(
        session.siloUrl,
        session.deviceId,
        session.key,
    )

    internal suspend fun stored(key: String): StoredSiloSession? =
        accounts.current().nixieSilo.firstOrNull { it.key == key }

    /**
     * A request as [acting] on the account [key]'s session: refreshed first when due, and after a 401 refreshed once
     * and asked once more. Throws [SiloError]; [SiloFailure.Refused] with code `no_session` when the account has none.
     */
    internal suspend fun request(
        key: String,
        acting: SiloActing,
        method: String,
        path: String,
        body: JsonElement?,
        waitBusy: Boolean,
    ): JsonElement {
        var session = stored(key) ?: throw noSession()
        if (session.refreshDue(now())) session = refresh(key, session)
        try {
            return client(session).send(method, path, session.accessToken, acting, body, waitBusy)
        } catch (e: SiloError) {
            if (e.failure != SiloFailure.Refused || session.refreshToken.isNullOrEmpty()) throw e
        }
        session = refresh(key, session)
        return client(session).send(method, path, session.accessToken, acting, body, waitBusy)
    }

    /**
     * The account's new pair after [used]: one refresh at a time. A caller that finds the session already refreshed
     * since [used] takes it; one that finds a refresh running waits for it. The refresh itself runs in [scope], so a
     * cancelled caller stops only its own wait.
     */
    internal suspend fun refresh(key: String, used: StoredSiloSession): StoredSiloSession {
        val running = lock.withLock {
            inFlight[key]?.let { return@withLock it }
            val current = stored(key) ?: throw noSession()
            if (!current.samePair(used)) return current // refreshed meanwhile
            if (current.refreshToken.isNullOrEmpty()) throw noSession()
            scope.async { refreshNow(key, current) }.also { job ->
                inFlight[key] = job
                job.invokeOnCompletion { scope.launch { lock.withLock { inFlight.remove(key, job) } } }
            }
        }
        return running.await()
    }

    @Suppress("ThrowsCount") // a timeout, Silo's refusal, and a pair that came back to no one
    private suspend fun refreshNow(key: String, current: StoredSiloSession): StoredSiloSession {
        val tokens = try {
            withTimeout(refreshBoundMs) { SiloAuth(client(current)).refresh(current.refreshToken!!) }
        } catch (e: TimeoutCancellationException) {
            throw SiloError(SiloFailure.Unreachable, cause = e, code = "refresh_timeout")
        } catch (e: SiloError) {
            if (e.failure == SiloFailure.Refused) ended(key, current, e)
            throw e
        }
        val renewed = current.with(tokens, now())
        accounts.nixieUpdate { it.withSiloTokens(current, renewed) }
        if (stored(key)?.samePair(renewed) != true) {
            // signed out (or signed in again) meanwhile: the new pair is no one's, so it is ended
            endOnSilo(renewed)
            throw noSession()
        }
        Log.i(TAG, "The native session was refreshed")
        return renewed
    }

    // a refused refresh ends the session (the contract: only a refused refresh does): forgotten, and said
    private suspend fun ended(
        key: String,
        current: StoredSiloSession,
        e: SiloError,
    ): Nothing {
        accounts.nixieUpdate { state ->
            if (state.nixieSilo.any { it.key == key && it.samePair(current) }) {
                state.withoutSiloSession(key)
            } else {
                state
            }
        }
        Log.w(
            TAG,
            "Silo refused the native session's refresh (${e.code ?: e.status}): it ended; its profiles sign in again",
        )
        _ended.tryEmit(current.serverId)
        throw SiloError(SiloFailure.Refused, e.status, e.problem, code = "no_session")
    }

    private fun noSession() = SiloError(SiloFailure.Refused, 0, code = "no_session")

    companion object {
        /** Sessions with no app graph (Glacier's tests make a SessionManager by hand): a plain client, a relative folder. */
        internal fun standalone(accounts: AccountRepository) =
            SiloSessions(accounts, SiloClientFactory.plain()) { File("silo-ids") }

        private const val TAG = "SiloSessions"
        private const val REFRESH_BOUND_MS = 30_000L
        private const val LOGOUT_BOUND_MS = 5_000L
        private const val ENDED_BUFFER = 8
        private const val ID_FLUSH_MS = 5_000L
    }
}

/**
 * TV 1.1 (S0): a signed-in Silo profile ([Session.silo]): Silo's own API as that profile (Bearer, `X-Profile-Id`,
 * `X-Profile-Token`), through its account's one session ([SiloSessions]: refreshed when due, a 401 refreshed and
 * replayed once). The streams' code reads through [get] and writes through [send]; ids go through [ids].
 */
class SiloSession internal constructor(
    val serverId: String,
    /** Silo's own address (no trailing slash): images and streams it signs may be relative to it. */
    val siloUrl: String,
    val accountId: String,
    val acting: SiloActing,
    /** The server's id map: native ids to the UUIDs Glacier's models carry, and back. */
    val ids: SiloIdMap,
    private val owner: SiloSessions,
) {
    /** TV 1.5 (For you): where this session's For you rows showed their titles. */
    @Volatile
    internal var forYouPlaces = SiloForYouPlaces()

    /** The account's session key ([StoredSiloSession.key]). */
    val key: String get() = StoredSiloSession.keyOf(serverId, accountId)

    /** The UUID Glacier keys this profile by ([SiloIds.profileUser]). */
    val userId get() = SiloIds.profileUser(accountId, acting.profileId)

    /** A read (`GET /api/v2/...`): a short pause is waited out, at most [SiloClient.MOST_WAITS] times. */
    suspend fun get(path: String): JsonElement = owner.request(key, acting, "GET", path, null, waitBusy = true)

    /** Any request; a write waits out no pause (it is never sent twice by itself, but for a 401's one replay). */
    suspend fun send(
        method: String,
        path: String,
        body: JsonElement? = null,
        waitBusy: Boolean = method == "GET",
    ): JsonElement = owner.request(key, acting, method, path, body, waitBusy)

    /** An address Silo gave (absolute, or root-relative to [siloUrl]) as an absolute one; null for none. */
    fun resolve(url: String?): String? = SiloImages.resolve(siloUrl, url)

    override fun toString(): String = "SiloSession(server: $serverId, $acting)"
}
