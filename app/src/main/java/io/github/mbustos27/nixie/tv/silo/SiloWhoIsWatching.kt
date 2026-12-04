// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.Profile
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.navigation.SignInRoute
import io.github.glacier_jellyfin.androidtv.navigation.SiloSignInRoute
import javax.inject.Inject
import kotlin.math.ceil

/** TV 1.1 (E): what "Who's watching" says under a Silo profile's PIN. */
sealed interface SiloPinWords {
    data object Wrong : SiloPinWords

    /** Too many wrong PINs: locked for about [minutes] (null: Silo didn't say how long). */
    data class Locked(val minutes: Int?) : SiloPinWords

    data object Failed : SiloPinWords
}

/** TV 1.1 (E): the PIN sheet of a Silo PIN profile on "Who's watching": Silo checks the PIN, once per press. */
data class SiloPinAsk(
    val profile: Profile,
    /** Held only while the sheet is open; sent once per press, never saved or logged. */
    val pin: String = "",
    val words: SiloPinWords? = null,
    val busy: Boolean = false,
    val typing: Boolean = false,
) {
    override fun toString() = "SiloPinAsk(words: $words, busy: $busy)"
}

/** TV 1.1 (E): how opening a Silo profile ended. */
enum class SiloOpened { Home, SignIn }

/**
 * TV 1.1 (E): "Who's watching" on a Silo server (B9 on TV), for ProfilesViewModel's `// Nixie:` hooks. The accounts
 * signed in here list their profiles with their one session, so switching needs no new sign-in; a PIN profile's PIN
 * is Silo's to check ([SiloProfiles.verifyPin]); a profile whose account has no session signs in at Silo's own
 * address. Nothing here asks Silo's Jellyfin layer, or any Jellyfin path.
 */
class SiloWhoIsWatching @Inject constructor(
    private val profiles: SiloProfiles,
    private val accounts: AccountRepository,
    private val sessions: SessionManager,
) {
    /** The profiles Silo lists for the accounts signed in on [serverId] (null: Silo couldn't be asked). */
    suspend fun listed(serverId: String): List<SiloListed>? = profiles.listed(serverId)

    /** Whether any account has a session on [serverId] (else nothing could be asked, and nothing was). */
    suspend fun signedIn(serverId: String): Boolean = accounts.current().nixieSilo.any { it.serverId == serverId }

    /**
     * [profile] opens: kept beside its account's session (with a PIN profile's [proof]) and opened. [SiloOpened.SignIn]
     * when its account has no session (signed out, or Silo ended it).
     */
    suspend fun open(
        serverId: String,
        profile: Profile,
        listed: List<SiloListed>?,
        proof: String?,
    ): SiloOpened {
        val entry = entryOf(serverId, profile, listed) ?: return SiloOpened.SignIn
        val stored = accounts.current().users.firstOrNull { it.serverId == serverId && it.userId == profile.userId }
        // a PIN profile keeps the proof it has for the account's session (nixieSiloNeedsPin: none, the PIN first)
        val keep = proof ?: stored?.nixieSilo?.takeIf { it.accountId == entry.accountId }?.profileToken
        profiles.choose(entry, keep)
        return if (sessions.open(serverId, profile.userId)) SiloOpened.Home else SiloOpened.SignIn
    }

    /** The PIN checked by Silo for [profile]; [SiloPinCheck.SignedOut] when its account has no session. */
    suspend fun checkPin(
        serverId: String,
        profile: Profile,
        listed: List<SiloListed>?,
        pin: String,
    ): SiloPinCheck {
        val entry = entryOf(serverId, profile, listed) ?: return SiloPinCheck.SignedOut
        return profiles.verifyPin(entry, pin)
    }

    // the profile as Silo listed it, else as this TV kept it (its account and Silo's profile id); null with no session
    private suspend fun entryOf(
        serverId: String,
        profile: Profile,
        listed: List<SiloListed>?,
    ): SiloListed? {
        val state = accounts.current()
        val entry = listed?.firstOrNull { it.serverId == serverId && it.userId == profile.userId } ?: run {
            val link = state.users.firstOrNull { it.serverId == serverId && it.userId == profile.userId }?.nixieSilo
                ?: return null
            SiloListed(
                serverId,
                link.accountId,
                SiloProfileInfo(link.profileId, profile.name, profile.nixieSiloPin || link.hasPin, link.primary),
            )
        }
        return entry.takeIf { e -> state.nixieSilo.any { it.serverId == serverId && it.accountId == e.accountId } }
    }

    companion object {
        /** Where a profile of [server] signs in: Silo's own sign-in on a Silo server, else Glacier's [SignInRoute]. */
        fun signInRoute(
            server: StoredServer?,
            serverId: String,
            name: String? = null,
        ): Any = server?.siloUrl?.let(::SiloSignInRoute) ?: SignInRoute(serverId, name)

        /** The words of a PIN check that didn't open the profile; null when it did (or needs a sign-in). */
        fun wordsOf(check: SiloPinCheck): SiloPinWords? = when (check) {
            is SiloPinCheck.Granted, SiloPinCheck.SignedOut -> null
            SiloPinCheck.Wrong -> SiloPinWords.Wrong
            is SiloPinCheck.Locked -> SiloPinWords.Locked(check.retryAfterMs?.takeIf { it > 0 }?.let(::minutes))
            is SiloPinCheck.Failed -> SiloPinWords.Failed
        }

        /** A lockout's length in whole minutes, rounded up, at least 1. */
        fun minutes(ms: Long): Int = ceil(ms / MINUTE_MS).toInt().coerceAtLeast(1)

        private const val MINUTE_MS = 60_000.0
    }
}
