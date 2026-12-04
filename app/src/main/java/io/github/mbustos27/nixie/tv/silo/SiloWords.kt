// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import androidx.annotation.StringRes
import io.github.glacier_jellyfin.androidtv.R

/**
 * TV 1.1 (F): Settings' words that name the server's kind, on a Silo profile Silo's (on the Silo path nothing the
 * viewer reads says Jellyfin): System's server line, Account's "remove this profile" line and its confirm sheet, and
 * About's line on what Nixie is.
 */
object SiloWords {
    /** The server's kind under Settings › System's server version ("Jellyfin", or "Silo"). */
    @StringRes
    fun serverKind(onSilo: Boolean): Int =
        if (onSilo) R.string.nixie_silo_settings_server_kind else R.string.settings_server_version_sub

    /** Settings › Account's "remove this profile from this device" line: whose account stays. */
    @StringRes
    fun removeSub(onSilo: Boolean): Int =
        if (onSilo) R.string.nixie_silo_settings_remove_sub else R.string.settings_remove_sub

    /** The "remove this profile" confirm sheet's text ([hasCopy]: its settings are kept on the server too). */
    @StringRes
    fun removeBody(onSilo: Boolean, hasCopy: Boolean): Int = when {
        onSilo && hasCopy -> R.string.nixie_silo_settings_remove_body_copy
        onSilo -> R.string.nixie_silo_settings_remove_body
        hasCopy -> R.string.settings_remove_body_copy
        else -> R.string.settings_remove_body
    }

    /** Settings › About's line on what Nixie is: a media server client on Silo, Glacier's own words on Jellyfin. */
    @StringRes
    fun aboutSub(onSilo: Boolean): Int =
        if (onSilo) R.string.nixie_silo_settings_about_sub else R.string.settings_about_sub
}
