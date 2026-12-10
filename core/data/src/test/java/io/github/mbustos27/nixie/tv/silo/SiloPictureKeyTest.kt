// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * TV 1.1.1, the review (Minor): Who's watching remembered "the picture loaded" by the profile picture's signed URL, and
 * Silo signs it anew at every answer: the initial flashed over a picture already shown. The tile keys it by the picture.
 */
class SiloPictureKeyTest {
    private val base = "http://127.0.0.1:8290/api/v2/artwork/profile-avatars/p1/w256.webp"

    @Test
    fun `a new signature of the same picture is the same picture`() {
        assertEquals(
            SiloImages.pictureKey("$base?exp=100&sig=aaa"),
            SiloImages.pictureKey("$base?exp=200&sig=bbb"),
        )
    }

    @Test
    fun `another picture or size is another, and a plain URL is itself`() {
        assertNotEquals(
            SiloImages.pictureKey("$base?exp=100&sig=aaa"),
            SiloImages.pictureKey("${base.replace("w256", "w512")}?exp=100&sig=aaa"),
        )
        val jellyfin = "http://127.0.0.1:8096/Users/u1/Images/Primary?tag=abc"
        assertEquals(jellyfin, SiloImages.pictureKey(jellyfin))
        assertNotEquals(SiloImages.pictureKey(jellyfin), SiloImages.pictureKey(jellyfin.replace("abc", "def")))
        assertNull(SiloImages.pictureKey(null))
    }
}
