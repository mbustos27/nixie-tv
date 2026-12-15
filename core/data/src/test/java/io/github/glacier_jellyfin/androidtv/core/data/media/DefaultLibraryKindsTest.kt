package io.github.glacier_jellyfin.androidtv.core.data.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DefaultLibraryKindsTest {

    @Test
    fun `before the server answers the top bar has no Music tab to flash`() {
        assertFalse(LibraryKind.Music in DefaultLibraryKinds)
        assertFalse(LibraryKind.MusicVideos in DefaultLibraryKinds)
    }

    @Test
    fun `before the server answers the top bar has movies and shows`() {
        assertEquals(listOf(LibraryKind.Movies, LibraryKind.Shows), DefaultLibraryKinds)
    }
}
