// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.withServer
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import kotlinx.serialization.Serializable

/**
 * TV 1.1 (S0): one account's native Silo session, kept in [AccountState.nixieSilo] (the encrypted accounts file, as the
 * Jellyfin tokens are). **One per account**: the refresh token rotates at every refresh, so every profile of the account
 * acts through this one session ([StoredSiloProfile] says which profile). [toString] never shows a token.
 */
@Serializable
data class StoredSiloSession(
    /** The [StoredServer.id] it belongs to (Silo's own server id, `system/identity`, for a server added natively). */
    val serverId: String,
    /** The account the tokens authenticate (the token pair's `user.id`). */
    val accountId: String,
    /** Silo's own address the session was made at. */
    val siloUrl: String,
    val accessToken: String,
    val refreshToken: String? = null,
    /** When the access token runs out (epoch ms); null when Silo didn't say. */
    val accessExpiresAt: Long? = null,
    /** When the access token was issued (epoch ms), for the refresh at [REFRESH_AT] of its life. */
    val accessIssuedAt: Long? = null,
    /** The device id the login session was opened with ([SiloDevice]); every request of the session sends it. */
    val deviceId: String,
    /** The account's login name, for the words that name it; never a key. */
    val accountName: String? = null,
) {
    /** The key [SiloSessions] holds the session under: its server and account. */
    val key: String get() = keyOf(serverId, accountId)

    /**
     * Due for its refresh at [now]: [REFRESH_AT] of its life gone, or under [REFRESH_AHEAD_MS] left. Never without a
     * refresh token, nor when Silo didn't say how long it lives.
     */
    fun refreshDue(now: Long): Boolean {
        val expires = accessExpiresAt ?: return false
        if (refreshToken.isNullOrEmpty()) return false
        if (expires - now < REFRESH_AHEAD_MS) return true
        val issued = accessIssuedAt ?: return false
        return expires > issued && now >= issued + ((expires - issued) * REFRESH_AT).toLong()
    }

    /**
     * The same token pair. Both are compared: Silo's access token is a JWT of the session and the second it was issued,
     * so a refresh within the same second can hand out the same access token again (seen on the QA server), while the
     * refresh token always rotates.
     */
    fun samePair(other: StoredSiloSession): Boolean =
        accessToken == other.accessToken && refreshToken == other.refreshToken

    /** A refresh's new pair: the account and device stay; a pair without a refresh token keeps the old one. */
    fun with(tokens: SiloTokens, now: Long): StoredSiloSession = copy(
        accessToken = tokens.accessToken,
        refreshToken = tokens.refreshToken ?: refreshToken,
        accessExpiresAt = tokens.expiresIn.takeIf { it > 0 }?.let { now + it * MS },
        accessIssuedAt = now,
    )

    override fun toString(): String =
        "StoredSiloSession(server: $serverId, refresh: ${!refreshToken.isNullOrEmpty()}, expires: $accessExpiresAt)"

    companion object {
        /** The share of an access token's life after which it is refreshed before a request (desktop's and Moonfin's 80%). */
        const val REFRESH_AT = 0.8

        /** An access token this close to its end is refreshed before a request, not after its 401. */
        const val REFRESH_AHEAD_MS = 60_000L

        private const val MS = 1_000L

        fun keyOf(serverId: String, accountId: String): String = "$serverId|$accountId"

        /** A sign-in's pair, for the account it names. */
        fun from(
            serverId: String,
            siloUrl: String,
            tokens: SiloTokens,
            accountId: String,
            deviceId: String,
            now: Long,
        ) = StoredSiloSession(
            serverId = serverId,
            accountId = accountId,
            siloUrl = siloUrl.trim().trimEnd('/'),
            accessToken = tokens.accessToken,
            refreshToken = tokens.refreshToken,
            accessExpiresAt = tokens.expiresIn.takeIf { it > 0 }?.let { now + it * MS },
            accessIssuedAt = now,
            deviceId = deviceId,
            accountName = tokens.accountName,
        )
    }
}

/**
 * TV 1.1 (S0): the household profile a [StoredUser] of a Silo server is ([StoredUser.nixieSilo]). Its user id is
 * [SiloIds.profileUser] of the account and the profile: the id Silo's Jellyfin layer gives that profile, so what was
 * keyed by it carries over. [toString] never shows the PIN proof.
 */
@Serializable
data class StoredSiloProfile(
    val accountId: String,
    val profileId: String,
    /**
     * A PIN profile's proof (`verify-pin`), sent as `X-Profile-Token`; null for a profile without a PIN, or one whose
     * proof went with the login session it was bound to ([hasPin]: the PIN is asked again).
     */
    val profileToken: String? = null,
    /** The account's primary (household parent) profile. */
    val primary: Boolean = false,
    /** The profile has a PIN: with no [profileToken] it opens only after its PIN ([SiloSessions.verifyPin]). */
    val hasPin: Boolean = false,
) {
    /** A PIN profile whose proof is gone: Silo would refuse every request (`profile_verification_required`). */
    val needsPin: Boolean get() = hasPin && profileToken.isNullOrEmpty()

    val acting: SiloActing get() = SiloActing(profileId, profileToken)

    override fun toString(): String =
        "StoredSiloProfile(primary: $primary, pin proof: ${!profileToken.isNullOrEmpty()})"
}

/** The account's stored session of [user]; null for a Jellyfin profile, or when the account has none (signed out). */
fun AccountState.nixieSiloSessionOf(user: StoredUser): StoredSiloSession? {
    val profile = user.nixieSilo ?: return null
    return nixieSilo.firstOrNull { it.serverId == user.serverId && it.accountId == profile.accountId }
}

/**
 * TV 1.1 (S0): whether [user] opens without a password. A Jellyfin profile: it has a token (Glacier's rule). A Silo
 * profile: its account has a stored native session (its own [StoredUser.accessToken] is always null, so no Jellyfin
 * path ever sends one for it). Stream E's "Who's watching" and start check read this.
 */
fun AccountState.nixieSignedIn(user: StoredUser): Boolean =
    if (user.nixieSilo != null) nixieSiloSessionOf(user) != null else user.accessToken != null

/**
 * TV 1.1 (S0, the review's Major 1): a Silo profile signed in whose PIN must be given again before it opens: its proof
 * was bound to a login session that another sign-in of the account replaced. [SiloSessions.verifyPin] gives it a new
 * one on the account's current session (stream E's "Who's watching" asks for the PIN).
 */
fun AccountState.nixieSiloNeedsPin(user: StoredUser): Boolean = user.nixieSilo?.needsPin == true && nixieSignedIn(user)

/**
 * A native sign-in: [server] (Silo's own address and server id) is remembered as [ServerInfo] servers are, the
 * account's one session is [session] (in place of any it had), and [user] is the profile, with the PIN and parental
 * control this device kept for it.
 */
internal fun AccountState.withSiloSignIn(
    server: ServerInfo,
    session: StoredSiloSession,
    user: StoredUser,
    now: Long,
): AccountState {
    val withServer = withServer(server, now).let { s ->
        s.copy(servers = s.servers.map { if (it.id == server.id) it.copy(siloUrl = session.siloUrl) else it })
    }
    val existing = withServer.users.firstOrNull { it.serverId == user.serverId && it.userId == user.userId }
    val stored = existing?.copy(
        name = user.name,
        primaryImageTag = user.primaryImageTag,
        accessToken = null,
        lastUsedAt = now,
        nixieSilo = user.nixieSilo,
    ) ?: user.copy(accessToken = null, lastUsedAt = now)
    // the review's Major 1: a PIN proof is bound to the login session it was given in, and this sign-in replaces the
    // account's session: every other profile of the account loses its proof, so it asks for its PIN again
    val others = withServer.users.filterNot { it.serverId == user.serverId && it.userId == user.userId }.map {
        val profile = it.nixieSilo
        val sameAccount = it.serverId == session.serverId && profile?.accountId == session.accountId
        if (sameAccount && profile?.profileToken != null) it.copy(nixieSilo = profile.copy(profileToken = null)) else it
    }
    return withServer.copy(
        users = others + stored,
        nixieSilo = withServer.nixieSilo.filterNot { it.key == session.key } + session,
        lastServerId = server.id,
    )
}

/** A PIN profile's new proof, given on the account's current session. */
internal fun AccountState.withSiloProof(
    serverId: String,
    userId: String,
    proof: String,
): AccountState = copy(
    users = users.map { u ->
        val profile = u.nixieSilo
        if (u.serverId == serverId && u.userId == userId && profile != null) {
            u.copy(nixieSilo = profile.copy(profileToken = proof, hasPin = true))
        } else {
            u
        }
    },
)

/** A refresh's pair replaces [used], only while [used] is still the account's session (not signed out, not replaced). */
internal fun AccountState.withSiloTokens(used: StoredSiloSession, renewed: StoredSiloSession): AccountState =
    copy(nixieSilo = nixieSilo.map { if (it.key == used.key && it.samePair(used)) renewed else it })

/** The account's session is gone (signed out, or Silo refused its refresh); its profiles stay listed. */
internal fun AccountState.withoutSiloSession(key: String): AccountState = copy(
    nixieSilo = nixieSilo.filterNot { it.key == key },
)

/** The profile's link is dropped (signed out: it needs a sign-in again), the profile stays listed. */
internal fun AccountState.withoutSiloProfile(serverId: String, userId: String): AccountState =
    copy(users = users.map { if (it.serverId == serverId && it.userId == userId) it.copy(nixieSilo = null) else it })

/** Whether any profile of the account still signs in through its session. */
internal fun AccountState.siloAccountInUse(key: String): Boolean = users.any {
    val p = it.nixieSilo ?: return@any false
    StoredSiloSession.keyOf(it.serverId, p.accountId) == key
}

/** Sessions no profile uses any more are dropped (a server removed, a profile forgotten); what is dropped is returned. */
internal fun AccountState.unusedSiloSessions(): List<StoredSiloSession> =
    nixieSilo.filter { s -> servers.none { it.id == s.serverId } || !siloAccountInUse(s.key) }
