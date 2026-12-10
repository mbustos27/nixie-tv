// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Nixie (tv-1.0.1): the clock of "Ends at" (the player's controls and the item page) in the TV's own 12- or 24-hour
 * setting; it was always 24-hour.
 */
@Composable
fun rememberEndsAtClock(): DateTimeFormatter {
    val twentyFour = DateFormat.is24HourFormat(LocalContext.current)
    val locale = LocalConfiguration.current.locales[0]
    return remember(twentyFour, locale) { endsAtClock(twentyFour, locale) }
}

/** 19:05 as "19:05" with [twentyFour], else "7:05 PM" in [locale]'s words. */
internal fun endsAtClock(twentyFour: Boolean, locale: Locale): DateTimeFormatter =
    DateTimeFormatter.ofPattern(if (twentyFour) "HH:mm" else "h:mm a", locale)

/**
 * Nixie (TV 1.1.1): the clocks that are not composables (Live TV's, the radio's and the music player's) in the TV's
 * 12- or 24-hour setting, read at each call so a change in the TV's settings shows at the next tick; they were always
 * 24-hour. Before [install] (a test, the playback check's process) they stay 24-hour.
 */
object NixieClock {
    @Volatile
    private var app: Context? = null

    @Volatile
    private var cached: Pair<Pair<Boolean, Locale>, Pair<DateTimeFormatter, DateTimeFormatter>>? = null

    fun install(context: Context) {
        app = context.applicationContext
    }

    /** Back to 24-hour, as before [install]: for tests, whose app goes with each test. */
    internal fun uninstall() {
        app = null
        cached = null
    }

    /** "19:05" or "7:05 PM", as the TV is set. */
    fun format(): DateTimeFormatter = formats().first

    /** "19:05:40" or "7:05:40 PM": a step of a few seconds still shows. */
    fun seconds(): DateTimeFormatter = formats().second

    private fun formats(): Pair<DateTimeFormatter, DateTimeFormatter> {
        val key = (app?.let { DateFormat.is24HourFormat(it) } ?: true) to Locale.getDefault()
        cached?.let { (at, formats) -> if (at == key) return formats }
        return clocks(key.first, key.second).also { cached = key to it }
    }
}

/** The minutes clock and the seconds clock in one hour setting. */
internal fun clocks(twentyFour: Boolean, locale: Locale): Pair<DateTimeFormatter, DateTimeFormatter> =
    endsAtClock(twentyFour, locale) to DateTimeFormatter.ofPattern(if (twentyFour) "HH:mm:ss" else "h:mm:ss a", locale)
