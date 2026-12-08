// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

import io.github.glacier_jellyfin.androidtv.core.data.media.Track
import io.github.glacier_jellyfin.androidtv.core.data.media.TrackChoices
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.RememberedTracks
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferences
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsSerializer
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsState
import io.github.glacier_jellyfin.androidtv.core.data.settings.TrackKey
import io.github.glacier_jellyfin.androidtv.core.data.settings.toKey
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1.1 (the owner, 2026-12-07: "save subtitles on/off between program restarts"): the profile's subtitles on or off,
 * with the last language turned on, for titles whose show kept nothing.
 */
class KeptSubtitlesTest {

    private val english = Track(index = 3, language = "eng", codec = "srt", channels = null)
    private val englishSdh = Track(index = 4, language = "eng", codec = "srt", channels = null, hearingImpaired = true)
    private val spanish = Track(index = 5, language = "spa", codec = "srt", channels = null)
    private fun choices(vararg subtitles: Track) = TrackChoices(
        audio = emptyList(),
        subtitles = subtitles.toList(),
        defaultAudio = null,
        defaultSubtitle = null,
    )

    @Test
    fun `off stays off on the next title`() {
        assertEquals(
            RememberedTracks.SUBTITLES_OFF,
            KeptSubtitles(on = false, track = english.toKey()).subtitleIn(choices(english, spanish)),
        )
    }

    @Test
    fun `on comes back in the last language, the same kind first`() {
        val all = choices(spanish, english, englishSdh)
        assertEquals(3, KeptSubtitles(on = true, track = english.toKey()).subtitleIn(all))
        assertEquals(4, KeptSubtitles(on = true, track = englishSdh.toKey()).subtitleIn(all))
        // "en" and "eng" are one language.
        assertEquals(3, KeptSubtitles(on = true, track = TrackKey("en")).subtitleIn(choices(english)))
    }

    @Test
    fun `a title without that language leaves it to the Subtitles mode`() {
        assertNull(KeptSubtitles(on = true, track = english.toKey()).subtitleIn(choices(spanish)))
        assertNull(KeptSubtitles(on = true, track = null).subtitleIn(choices(spanish)))
    }

    @Test
    fun `nothing kept, or a title without track facts, changes nothing`() {
        val nothing: KeptSubtitles? = null
        assertNull(nothing.subtitleIn(choices(english)))
        assertNull(KeptSubtitles(on = false).subtitleIn(null))
    }

    @Test
    fun `a pick keeps on or off, and off keeps the last language for next time`() {
        val nothing: KeptSubtitles? = null
        val on = nothing.afterPick(spanish.toKey())
        assertEquals(KeptSubtitles(on = true, track = spanish.toKey()), on)
        val off = on.afterPick(null)
        assertEquals(KeptSubtitles(on = false, track = spanish.toKey()), off)
        assertEquals(KeptSubtitles(on = true, track = english.toKey()), off.afterPick(english.toKey()))
    }

    @Test
    fun `it survives a restart (the settings file), and a file from before 1_1_1 reads as nothing kept`() {
        runBlocking { restart() }
    }

    private suspend fun restart() {
        val kept = KeptSubtitles(on = false, track = spanish.toKey())
        val state = SettingsState(profiles = mapOf("s1/u1" to ProfileSettings(nixieSubtitles = kept)))
        val bytes = ByteArrayOutputStream().also { SettingsSerializer.writeTo(state, it) }.toByteArray()
        val read = SettingsSerializer.readFrom(ByteArrayInputStream(bytes))
        assertEquals(kept, read.profiles.getValue("s1/u1").nixieSubtitles)

        val before = """{"profiles":{"s1/u1":{"showTracks":{}}}}"""
        val old = SettingsSerializer.readFrom(ByteArrayInputStream(before.encodeToByteArray()))
        assertNull(old.profiles.getValue("s1/u1").nixieSubtitles)
    }

    @Test
    fun `the kept choice follows Remember subtitle choice, on when not known`() {
        // The review (1.1.1, Major): with the setting off the kept choice started titles all the same.
        val kept = KeptSubtitles(on = false, track = english.toKey())
        assertNull(kept.ifKept(ServerPreferences(rememberSubtitles = false)))
        assertFalse(ServerPreferences(rememberSubtitles = false).keepsSubtitles())
        assertEquals(kept, kept.ifKept(ServerPreferences()))
        assertTrue(ServerPreferences().keepsSubtitles())
        // Not loaded (or not reached): the setting's default, on.
        assertEquals(kept, kept.ifKept(null))
    }
}
