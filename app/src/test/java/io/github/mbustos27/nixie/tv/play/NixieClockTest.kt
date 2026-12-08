// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import android.app.Application
import android.provider.Settings
import io.github.glacier_jellyfin.androidtv.livetv.clockText
import io.github.glacier_jellyfin.androidtv.music.ClockFormat
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.1.1 (feature review): the clocks of music and Live TV were 24-hour whatever the TV said (since 1.0.1, when
 * "Ends at" learned it). They follow the TV's setting, and a change in it shows at the next tick.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NixieClockTest {

    private val app = RuntimeEnvironment.getApplication()
    private val evening = LocalTime.of(19, 5, 40)
    private val eveningMs = LocalDateTime.of(2026, 12, 8, 19, 5).atZone(ZoneId.systemDefault()).toInstant()
        .toEpochMilli()
    private var locale: Locale = Locale.getDefault()

    @Before
    fun setUp() {
        locale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        NixieClock.install(app)
    }

    @After
    fun tearDown() {
        NixieClock.uninstall()
        Locale.setDefault(locale)
    }

    private fun hours(value: String) {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, value)
    }

    @Test
    fun `a 12-hour TV reads 7-05 PM in Live TV and in music`() {
        hours("12")
        assertEquals("7:05 PM", clockText(eveningMs))
        assertEquals("7:05 PM", evening.format(ClockFormat))
        assertEquals("7:05:40 PM", evening.format(NixieClock.seconds()))
    }

    @Test
    fun `a 24-hour TV keeps 19-05`() {
        hours("24")
        assertEquals("19:05", clockText(eveningMs))
        assertEquals("19:05", evening.format(ClockFormat))
        assertEquals("19:05:40", evening.format(NixieClock.seconds()))
    }

    @Test
    fun `a change in the TV's settings shows at the next call, without a restart`() {
        hours("24")
        assertEquals("19:05", clockText(eveningMs))
        hours("12")
        assertEquals("7:05 PM", clockText(eveningMs))
        hours("24")
        assertEquals("19:05", evening.format(ClockFormat))
    }

    @Test
    fun `before the app installs it, the clock stays 24-hour`() {
        hours("12")
        NixieClock.uninstall()
        assertEquals("19:05", clockText(eveningMs))
    }
}
