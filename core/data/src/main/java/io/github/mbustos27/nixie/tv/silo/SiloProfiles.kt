// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.Profile
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.pinLocked
import io.github.glacier_jellyfin.androidtv.core.data.profilesFor
import io.github.glacier_jellyfin.androidtv.core.jellyfin.PublicUser
import io.github.glacier_jellyfin.androidtv.core.log.Log
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** TV 1.1 (E): one of an account's household profiles as Silo lists it, for "Who's watching". */
data class SiloListed(
    val serverId: String,
    val accountId: String,
    val profile: SiloProfileInfo,
) {
    /** The id the profile is kept under on this TV ([SiloIds.profileUser]). */
    val userId: String get() = SiloIds.profileUser(accountId, profile.id).toString()
}

/** TV 1.1 (E): what Silo said of a PIN ([SiloProfiles.verifyPin]). [toString] never shows the proof. */
sealed interface SiloPinCheck {
    /** The right PIN: the profile's proof (`X-Profile-Token`) for this login session. */
    class Granted(val proof: String) : SiloPinCheck {
        override fun toString() = "Granted"
    }

    /** A wrong PIN (it counts toward the lockout). */
    data object Wrong : SiloPinCheck

    /** Too many wrong PINs: the profile is locked for [retryAfterMs] (Silo's Retry-After), null when it didn't say. */
    data class Locked(val retryAfterMs: Long?) : SiloPinCheck

    /** The account's session is gone (signed out, or ended by Silo): the profile needs a sign-in. */
    data object SignedOut : SiloPinCheck

    /** Anything else: Silo didn't answer, or answered something else ([failure]). */
    data class Failed(val failure: SiloFailure) : SiloPinCheck
}

/**
 * TV 1.1 (E): "Who's watching" on a Silo server (B9 on TV): the profiles of the accounts signed in here, listed with the
 * account's one session (no new sign-in), a PIN profile's PIN checked by Silo, and the picked profile kept beside its
 * account's session ([choose]). The rules, as desktop 1.11 learned them:
 * - **A PIN is checked once per press,** never repeated by itself, not even after a refresh: every check counts toward
 *   the lockout (five wrong ones lock that profile for five minutes, 429 with Retry-After). Its 429 holds nothing else
 *   (no pause for the account).
 * - Listing is a read of the account (no profile headers): refreshed when due, a 401 refreshed and replayed once.
 * No PIN, proof or token is ever logged.
 */
@Singleton
class SiloProfiles @Inject constructor(private val sessions: SiloSessions, private val accounts: AccountRepository) {
    /**
     * The profiles of every account with a stored session on [serverId], in Silo's order, account by account. An
     * account whose session is gone is passed by. Null when Silo couldn't be asked at all (no answer, or it refused
     * everything but a missing session); empty when no account here has a session.
     */
    suspend fun listed(serverId: String): List<SiloListed>? {
        val kept = accounts.current().nixieSilo.filter { it.serverId == serverId }
        if (kept.isEmpty()) return emptyList()
        var answered = false
        val listed = kept.flatMap { session ->
            try {
                list(session.key).also { answered = true }.map { SiloListed(serverId, session.accountId, it) }
            } catch (e: SiloError) {
                if (e.code == NO_SESSION) answered = true // signed out meanwhile: its profiles sign in again
                Log.i(TAG, "An account's profiles couldn't be listed (${e.failure} ${e.status})")
                emptyList()
            }
        }
        return listed.takeIf { answered }
    }

    /** listProfiles with the account [key]'s session. Throws [SiloError] (`no_session` when there is none). */
    suspend fun list(key: String): List<SiloProfileInfo> =
        asAccount(key, replay = true) { auth, token -> auth.profiles(token) }

    /**
     * [listed]'s PIN, checked by Silo on its account's kept session ([SiloSessions.verifyPin]: no new sign-in, sent once,
     * never replayed; a right PIN's proof is kept with the profile). A profile not yet kept here is kept first, with no
     * proof (it opens only after its PIN). Never throws but for a cancellation.
     */
    suspend fun verifyPin(listed: SiloListed, pin: String): SiloPinCheck = try {
        val key = StoredSiloSession.keyOf(listed.serverId, listed.accountId)
        if (accounts.current().nixieSilo.none { it.key == key }) return SiloPinCheck.SignedOut
        val kept = accounts.current().users.firstOrNull { it.serverId == listed.serverId && it.userId == listed.userId }
        if (kept?.nixieSilo?.accountId != listed.accountId) {
            val now = sessions.now()
            withContext(NonCancellable) { accounts.nixieUpdate { it.withSiloProfile(listed, null, now) } }
        }
        if (sessions.verifyPin(listed.serverId, listed.userId, pin)) {
            val user = accounts.current().users.first { it.serverId == listed.serverId && it.userId == listed.userId }
            SiloPinCheck.Granted(user.nixieSilo?.profileToken.orEmpty())
        } else {
            SiloPinCheck.Wrong
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: SiloError) {
        Log.i(TAG, "Silo didn't take the PIN check (${e.failure} ${e.status}${e.code?.let { ", $it" }.orEmpty()})")
        when {
            e.failure == SiloFailure.Busy && e.status == TOO_MANY -> SiloPinCheck.Locked(lockoutMs(e.retryAfterMs))
            e.code == NO_SESSION -> SiloPinCheck.SignedOut
            else -> SiloPinCheck.Failed(e.failure)
        }
    }

    /**
     * [listed] is the profile picked: kept as a Silo profile of its account's session (with a PIN profile's [proof]),
     * the PIN and parental control this TV keeps for it untouched. Returns it, ready for `SessionManager.open`.
     */
    suspend fun choose(listed: SiloListed, proof: String?): StoredUser {
        val now = sessions.now()
        withContext(NonCancellable) { accounts.nixieUpdate { it.withSiloProfile(listed, proof, now) } }
        return accounts.current().users.first { it.serverId == listed.serverId && it.userId == listed.userId }
    }

    // a read or write of the account itself (no profile headers): refreshed first when due; a 401 refreshed and
    // asked once more only when [replay] (a PIN check never is)
    private suspend fun <T> asAccount(
        key: String,
        replay: Boolean,
        call: suspend (SiloAuth, String) -> T,
    ): T {
        var session = sessions.stored(key) ?: throw SiloError(SiloFailure.Refused, 0, code = NO_SESSION)
        if (session.refreshDue(sessions.now())) session = sessions.refresh(key, session)
        try {
            return call(SiloAuth(sessions.client(session)), session.accessToken)
        } catch (e: SiloError) {
            if (!replay || e.failure != SiloFailure.Refused || session.refreshToken.isNullOrEmpty()) throw e
        }
        session = sessions.refresh(key, session)
        return call(SiloAuth(sessions.client(session)), session.accessToken)
    }

    internal companion object {
        private const val TAG = "SiloProfiles"
        private const val NO_SESSION = "no_session"
        private const val TOO_MANY = 429

        /** Silo locks a profile for five minutes after five wrong PINs (auth-api.md "Profile PINs"). */
        const val LOCKOUT_MS = 300_000L

        /** What SiloClient puts in [SiloError.retryAfterMs] for a 429 that carried no Retry-After. */
        private const val CLIENT_DEFAULT_429_MS = 5_000L

        /**
         * How long a lockout lasts: Silo's Retry-After (the seconds left); with none (SiloClient then says its own 5 s
         * default), Silo's five minutes.
         */
        fun lockoutMs(retryAfterMs: Long?): Long =
            retryAfterMs?.takeIf { it > 0 && it != CLIENT_DEFAULT_429_MS } ?: LOCKOUT_MS
    }
}

// ---- the state's part (pure, tested on their own)

/** TV 1.1 (E): a server reached through Silo's own API (added natively, or TV 1.0.2's handoff moved over). */
val StoredServer.nixieIsSilo: Boolean get() = siloUrl != null

/** Two addresses are the same server address (case and a trailing slash aside). */
internal fun sameAddress(a: String, b: String): Boolean = a.trim().trimEnd('/').equals(b.trim().trimEnd('/'), true)

/**
 * TV 1.1 (E): "Who's watching" of [serverId]. On Jellyfin, Glacier's own list ([profilesFor]). On Silo: the profiles
 * Silo listed for the accounts signed in here ([silo], signed in through their account's session, Silo's PIN profiles
 * locked until Silo checks the PIN), then the profiles kept here that Silo didn't list (newest first), each signed in
 * while its account has a session.
 */
fun AccountState.nixieProfilesFor(
    serverId: String,
    publicUsers: List<PublicUser>?,
    silo: List<SiloListed>?,
): List<Profile> {
    val server = servers.firstOrNull { it.id == serverId }
    if (server?.nixieIsSilo != true) return profilesFor(serverId, publicUsers)
    val local = users.filter { it.serverId == serverId }.associateBy { it.userId }
    val sessionsHere = nixieSilo.filter { it.serverId == serverId }.mapTo(HashSet()) { it.accountId }
    val listed = silo.orEmpty().filter { it.serverId == serverId && it.accountId in sessionsHere }
        .distinctBy { it.userId }
        .map { entry ->
            val stored = local[entry.userId]
            Profile(
                userId = entry.userId,
                name = entry.profile.name.ifBlank { stored?.name.orEmpty() },
                primaryImageTag = null,
                isSignedIn = true,
                pinLocked = stored?.pinLocked == true || needsPin(entry, stored),
                nixieSiloPin = needsPin(entry, stored),
                nixieImageUrl = server.siloUrl?.let { SiloImages.resolve(it, entry.profile.avatarUrl) }, // TV 1.1.1
            )
        }
    val shown = listed.mapTo(HashSet()) { it.userId }
    val localOnly = local.values.filterNot { it.userId in shown }.sortedByDescending { it.lastUsedAt }.map { user ->
        val pin = nixieSiloNeedsPin(user)
        Profile(user.userId, user.name, null, nixieSignedIn(user), user.pinLocked || pin, nixieSiloPin = pin)
    }
    return listed + localOnly
}

/**
 * A listed profile opens only after Silo checks its PIN: Silo says it has one and this TV keeps no proof of it for this
 * account's session ([nixieSiloNeedsPin]: a proof goes when another sign-in replaces the session).
 */
private fun needsPin(entry: SiloListed, stored: StoredUser?): Boolean {
    val link = stored?.nixieSilo?.takeIf { it.accountId == entry.accountId }
    return entry.profile.hasPin && link?.profileToken.isNullOrEmpty()
}

/**
 * [listed] picked on this TV: a [StoredUser] of its server kept as a profile of its account's session, with [proof]
 * for a PIN profile. A profile kept before keeps its PIN, parental control and settings; its Jellyfin token (if any,
 * from TV 1.0.2) goes.
 */
internal fun AccountState.withSiloProfile(
    listed: SiloListed,
    proof: String?,
    now: Long,
): AccountState {
    val link = StoredSiloProfile(
        accountId = listed.accountId,
        profileId = listed.profile.id,
        profileToken = proof?.takeIf { it.isNotEmpty() },
        primary = listed.profile.isPrimary,
        hasPin = listed.profile.hasPin || !proof.isNullOrEmpty(),
    )
    val existing = users.firstOrNull { it.serverId == listed.serverId && it.userId == listed.userId }
    val user = existing?.copy(
        name = listed.profile.name.ifBlank { existing.name },
        accessToken = null,
        lastUsedAt = now,
        nixieSilo = link,
    ) ?: StoredUser(
        serverId = listed.serverId,
        userId = listed.userId,
        name = listed.profile.name,
        primaryImageTag = null,
        accessToken = null,
        lastUsedAt = now,
        nixieSilo = link,
    )
    return copy(
        users = users.filterNot { it.serverId == listed.serverId && it.userId == listed.userId } + user,
        lastServerId = listed.serverId,
    )
}

// ---- TV 1.0.2's handoff users: the move-over

/**
 * TV 1.0.2 saved a Silo server added at Silo's address as its Jellyfin layer: the layer's address and id, Silo's own
 * address beside it ([StoredServer.siloUrl]), and its profiles signed in at the layer (their user ids are already
 * [SiloIds.profileUser]). The servers still in that shape.
 */
fun AccountState.nixieHandoffServers(): List<StoredServer> =
    servers.filter { s -> s.siloUrl?.let { !sameAddress(it, s.address) } == true }

/**
 * TV 1.1 (E): TV 1.0.2's handoff servers move to Silo's own API, once. Each keeps its id (so what this TV keyed by it,
 * settings, the saved Home, the start profile, carries over) and takes Silo's own address as its address; its profiles
 * stay listed with their PIN and parental control, but their layer tokens go: they are never sent again (Nixie never
 * contacts Silo's Jellyfin layer, not even to end them, so they stay valid on Silo, unused). Each profile signs in to
 * Silo once ("Who's watching" opens Silo's sign-in); the other profiles of its account then open from that session.
 */
fun AccountState.withHandoffMovedOver(): AccountState {
    val moving = nixieHandoffServers().associateBy { it.id }
    if (moving.isEmpty()) return this
    return copy(
        // the layer's Jellyfin version goes too: the server list shows Silo's build once Silo answers
        servers = servers.map { s -> moving[s.id]?.let { it.copy(address = it.siloUrl!!, version = null) } ?: s },
        users = users.map { u -> if (u.serverId in moving && u.nixieSilo == null) u.copy(accessToken = null) else u },
    )
}

/**
 * The id of the saved server whose Silo address is [siloAddress] (a server added natively, or one moved over from TV
 * 1.0.2, which keeps its old id); null when none is. A native sign-in at that address keeps that server ([TV 1.1, E]).
 */
fun AccountState.nixieSiloServerAt(siloAddress: String): String? =
    servers.firstOrNull { s -> s.siloUrl?.let { sameAddress(it, siloAddress) } == true }?.id

/**
 * TV 1.1 (E): moves TV 1.0.2's handoff servers over ([withHandoffMovedOver]) when the process starts
 * (GlacierApplication), and anything that could read a server before a screen opens waits for it ([run]: the home
 * screen's background job, the start): from then on no request goes to Silo's Jellyfin layer. Once per process; a
 * second caller waits for the first and moves nothing. Returns how many servers moved.
 *
 * TV 1.1 (F, the owner's "TV only"): the same step drops every Silo PIN profile's proof ([withPinProofsDropped],
 * [pinProofsDropped]), so a PIN profile asks its PIN after every app restart, before the start, a launcher row or the
 * background job can act as it.
 */
@Singleton
class SiloMoveOver @Inject constructor(private val accounts: AccountRepository) {
    private val lock = Mutex()

    @Volatile
    private var done = false

    /** How many PIN profiles' proofs this process start dropped (their launcher rows are cleared: [run]'s caller). */
    @Volatile
    var pinProofsDropped = 0
        private set

    suspend fun run(): Int {
        if (done) return 0
        return lock.withLock {
            if (done) return@withLock 0
            val moving = accounts.current().nixieHandoffServers().size
            if (moving > 0) {
                withContext(NonCancellable) { accounts.nixieUpdate { it.withHandoffMovedOver() } }
                Log.i(TAG, "$moving server(s) of TV 1.0.2 moved to Silo's own sign-in; each profile signs in once")
            }
            val proofs = accounts.current().nixiePinProofs()
            if (proofs > 0) {
                withContext(NonCancellable) { accounts.nixieUpdate { it.withPinProofsDropped() } }
                Log.i(TAG, "$proofs PIN profile(s) ask their PIN again after this restart")
            }
            pinProofsDropped = proofs
            done = true
            moving
        }
    }

    private companion object {
        const val TAG = "SiloMoveOver"
    }
}
