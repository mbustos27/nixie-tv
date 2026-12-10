// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import android.content.Context

/**
 * TV 1.1.1 (QOL pass 2): the player's info panel (the title, Technical, Server) opens on the tab last looked at, kept on
 * this device across plays and restarts; the first tab until one was switched to.
 */
object NixieInfoTab {
    private const val PREFS = "nixie-player"
    private const val KEY = "info-tab"

    fun read(context: Context): Int = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, 0)

    fun write(context: Context, tab: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, tab).apply()
    }
}
