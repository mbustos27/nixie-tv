// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.MusicRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.SeerrRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * TV 1.1 (F, the emulator pass on the QA Silo): two calls of a title's page that nothing had rerouted reached the
 * tripwire, a theme song (`GET /Items/{id}/ThemeSongs`) and Seerr's status (`GET /JellyfinEnhanced/jellyseerr/
 * user-status`, a Jellyfin plugin). Silo has neither: on a Silo profile both answer none, with no request at all.
 */
class SiloQuietCornersTest {
    private val bed = SiloDetailsBed()

    @After
    fun tearDown() = bed.close()

    @Test
    fun `a title's theme song and Seerr ask nothing of a Silo profile and answer none`() = runBlocking {
        val title = bed.id(SiloIdKind.Item, "movie-tmdb-603")
        val before = bed.silo.seen.size
        assertNull(MusicRepository(bed.manager).themeSong(title))
        assertFalse(SeerrRepository(bed.manager).available())
        assertEquals("nothing reached the Jellyfin client", emptyList<String>(), bed.trips())
        assertEquals("nothing went to Silo either", before, bed.silo.seen.size)
    }
}
