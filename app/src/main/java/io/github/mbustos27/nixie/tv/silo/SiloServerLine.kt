// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import androidx.annotation.StringRes
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer

/**
 * TV 1.1 (F, the emulator pass): the server line under "Who's watching" (address · server · Nixie). A Silo server's
 * names Silo and its build ("Silo 0a631fb9"), never "Jellyfin": on the Silo path nothing the viewer reads says Jellyfin.
 */
object SiloServerLine {
    /** The line's string for [server], formatted with its address, its version and Nixie's version. */
    @StringRes
    fun of(server: StoredServer): Int =
        if (server.nixieIsSilo) R.string.nixie_silo_profiles_server_line else R.string.profiles_server_line
}
