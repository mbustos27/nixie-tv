// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import io.github.glacier_jellyfin.androidtv.R
import io.github.mbustos27.nixie.tv.silo.SiloPlayRefused
import io.github.mbustos27.nixie.tv.silo.SiloRefusal
import org.junit.Assert.assertEquals
import org.junit.Test

/** TV 1.1 (D): Silo's refusals and reasons in the player's words. */
class SiloPlayNotesTest {
    @Test
    fun `each refusal has its words, and a busy Silo says how long to wait`() {
        assertEquals(
            R.string.nixie_silo_play_admin_ended to emptyList<Any>(),
            SiloPlayNotes.note(SiloPlayRefused(SiloRefusal.AdminEnded, "x")),
        )
        assertEquals(
            R.string.nixie_silo_play_other to emptyList<Any>(),
            SiloPlayNotes.note(SiloPlayRefused(SiloRefusal.of("no_compatible_route"), "x")),
        )
        assertEquals(
            R.string.nixie_server_busy_seconds to listOf<Any>(8),
            SiloPlayNotes.note(SiloPlayRefused(SiloRefusal.Busy, "busy", 7_200)),
        )
        assertEquals(
            R.string.nixie_server_busy_minutes to listOf<Any>(3),
            SiloPlayNotes.note(SiloPlayRefused(SiloRefusal.Busy, "busy", 180_000)),
        )
        assertEquals(
            R.string.nixie_server_busy to emptyList<Any>(),
            SiloPlayNotes.note(SiloPlayRefused(SiloRefusal.Busy, "busy")),
        )
    }

    @Test
    fun `Silo's reasons read as words, Jellyfin's stay as they are`() {
        assertEquals("Codec transcode", SiloPlayNotes.reasonWords("codec_transcode"))
        assertEquals("Video to h264", SiloPlayNotes.reasonWords("video_to_h264"))
        assertEquals("remux", SiloPlayNotes.reasonWords("remux"))
        assertEquals("ContainerNotSupported", SiloPlayNotes.reasonWords("ContainerNotSupported"))
    }
}
