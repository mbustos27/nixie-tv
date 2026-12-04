// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.AccountState

/**
 * TV 1.1 (F, the owner's "TV only", 2026-12-04): on TV a PIN profile asks its PIN after every app restart. Every Silo
 * PIN profile's proof is dropped (and only the proof): the account's session, the profile list and the sign-in of the
 * profiles without a PIN stay. With no proof, [StoredSiloProfile.needsPin] holds: the start, a launcher row and "Who's
 * watching" ask the PIN, and nothing goes to Silo as that profile until it is given ([SiloSessions.session] is null).
 */
internal fun AccountState.withPinProofsDropped(): AccountState = copy(
    users = users.map { u ->
        val profile = u.nixieSilo
        if (profile != null && profile.hasPin && !profile.profileToken.isNullOrEmpty()) {
            u.copy(nixieSilo = profile.copy(profileToken = null))
        } else {
            u
        }
    },
)

/** How many Silo PIN profiles keep a proof (dropped at the app's start: [withPinProofsDropped]). */
internal fun AccountState.nixiePinProofs(): Int =
    users.count { it.nixieSilo?.let { p -> p.hasPin && !p.profileToken.isNullOrEmpty() } == true }
