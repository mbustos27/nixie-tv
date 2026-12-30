// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import io.github.mbustos27.nixie.tv.data.play.NixieFilePicture
import io.github.mbustos27.nixie.tv.play.FilePictureSubtitles.Listed
import io.github.mbustos27.nixie.tv.play.FilePictureSubtitles.Match
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * TV 1.5.3 (the review, M1): a picture subtitle of the played file is matched to the picture tracks the player found
 * in the file, not to what the server says about the file. The player's list here is what Media3 gives for a Matroska
 * file: each track's number as its id, a two-letter language, and its MIME type.
 */
class FilePictureSubtitlesTest {
    private val pgs = "application/pgs"
    private val text = "application/x-subrip"

    @Test
    fun `a track the player parsed while reading the file is known by the format the file holds`() {
        // as the TV listed a file's PGS tracks: the player's cue format, the file's format in codecs
        assertEquals(pgs, FilePictureSubtitles.madeAs("application/x-media3-cues", pgs))
        assertEquals(text, FilePictureSubtitles.madeAs("application/x-media3-cues", text))
        assertEquals(pgs, FilePictureSubtitles.madeAs(pgs, null))
        assertEquals("application/x-media3-cues", FilePictureSubtitles.madeAs("application/x-media3-cues", null))
        assertEquals(null, FilePictureSubtitles.madeAs(null, null))
    }

    private fun picture(
        index: Int,
        language: String?,
        streamIndex: Int? = null,
        hinted: Boolean = false,
    ) = NixieFilePicture(index, language, streamIndex, hinted)

    @Test
    fun `the plan says nothing about the file, the player has the tracks - found by language and order`() {
        // the TV's log: one shown picture subtitle and two more, all "sidecar", among text ones
        val pictures = listOf(picture(3, "eng"), picture(7, "spa"), picture(9, "fre"))
        val player = listOf(
            Listed("3", "en", text),
            Listed("4", "en", pgs),
            Listed("5", "es", text),
            Listed("6", "es", pgs),
            Listed("7", "fr", pgs),
        )
        assertEquals(Match(1, "language and order"), FilePictureSubtitles.match(pictures, 3, player))
        assertEquals(Match(3, "language and order"), FilePictureSubtitles.match(pictures, 7, player))
        assertEquals(Match(4, "language and order"), FilePictureSubtitles.match(pictures, 9, player))
    }

    @Test
    fun `two picture tracks of one language - the right one by their order`() {
        val pictures = listOf(picture(4, "eng"), picture(5, "ger"), picture(6, "eng"))
        val player = listOf(Listed("2", "en", pgs), Listed("3", "de", pgs), Listed("4", "en", pgs))
        assertEquals(Match(0, "language and order"), FilePictureSubtitles.match(pictures, 4, player))
        assertEquals(Match(2, "language and order"), FilePictureSubtitles.match(pictures, 6, player))
        assertEquals(Match(1, "language and order"), FilePictureSubtitles.match(pictures, 5, player))
    }

    @Test
    fun `the plan's stream indexes win when they line up with the player's track numbers`() {
        // two English ones, listed by the server in another order than the file has them
        val pictures = listOf(picture(10, "eng", streamIndex = 5), picture(11, "eng", streamIndex = 3))
        val player = listOf(Listed("4", "en", pgs), Listed("5", "en", text), Listed("6", "en", pgs))
        assertEquals(Match(2, "stream_index"), FilePictureSubtitles.match(pictures, 10, player))
        assertEquals(Match(0, "stream_index"), FilePictureSubtitles.match(pictures, 11, player))
        // counted from 1 on both sides, and behind a source's prefix
        val prefixed = listOf(Listed("0:3", "en", pgs), Listed("0:5", "en", pgs))
        assertEquals(Match(1, "stream_index"), FilePictureSubtitles.match(pictures, 10, prefixed))
    }

    @Test
    fun `stream indexes that don't line up are not trusted`() {
        // they point at a text track and at nothing: language and order decide
        val pictures = listOf(picture(4, "eng", streamIndex = 0), picture(5, "ger", streamIndex = 1))
        val player = listOf(Listed("1", "en", text), Listed("2", "de", pgs), Listed("3", "en", pgs))
        assertEquals(Match(2, "language and order"), FilePictureSubtitles.match(pictures, 4, player))
        // they line up by number but a language disagrees
        val swapped = listOf(picture(4, "eng", streamIndex = 1), picture(5, "ger", streamIndex = 2))
        assertEquals(Match(2, "language and order"), FilePictureSubtitles.match(swapped, 4, player))
    }

    @Test
    fun `a subtitle the file doesn't hold beside ones it does - the one track of its language, or none`() {
        // the server lists two English picture subtitles (one is a file of its own), the player finds one
        val pictures = listOf(picture(3, "eng", hinted = true), picture(8, "eng"), picture(9, "jpn"))
        val player = listOf(Listed("3", "en", pgs))
        assertEquals(
            "among the server's file streams",
            Match(0, "language and order"),
            FilePictureSubtitles.match(pictures, 3, player),
        )
        assertEquals(Match(0, "one of its language"), FilePictureSubtitles.match(pictures, 8, player))
        assertNull("no Japanese picture track in the file", FilePictureSubtitles.match(pictures, 9, player))
    }

    @Test
    fun `a language missing somewhere - by order when the counts agree and no pair names two languages`() {
        val pictures = listOf(picture(3, null), picture(4, "eng"), picture(5, null))
        val player = listOf(
            Listed("1", "fr", text),
            Listed("2", "fr", pgs),
            Listed("3", null, pgs),
            Listed("4", "it", pgs),
        )
        assertEquals(Match(1, "order"), FilePictureSubtitles.match(pictures, 3, player))
        assertEquals(Match(2, "order"), FilePictureSubtitles.match(pictures, 4, player))
        assertEquals(Match(3, "order"), FilePictureSubtitles.match(pictures, 5, player))
    }

    // TV 1.5.4 (the 1.5.3 review, S2): with languages missing, the counts can agree by chance.

    @Test
    fun `the counts agree but the order would show another language - no match`() {
        val pictures = listOf(picture(3, null), picture(4, "eng"))
        val player = listOf(Listed("1", null, pgs), Listed("2", "it", pgs))
        assertNull("the one at its place is Italian", FilePictureSubtitles.match(pictures, 4, player))
    }

    @Test
    fun `the server leaves a language out that the file has - its place counts, not the language alone`() {
        // the nameless one is English too: by language alone the second of the server's would be the file's first
        val pictures = listOf(picture(3, null), picture(4, "eng"), picture(5, "eng"))
        val player = listOf(Listed("1", "en", pgs), Listed("2", "en", pgs), Listed("3", null, pgs))
        assertEquals(Match(1, "order"), FilePictureSubtitles.match(pictures, 4, player))
        assertEquals(Match(2, "order"), FilePictureSubtitles.match(pictures, 5, player))
    }

    @Test
    fun `two subtitles without a language and one such track - which of them it is can't be known`() {
        val pictures = listOf(picture(3, null), picture(4, null))
        val player = listOf(Listed("1", null, pgs))
        assertNull(FilePictureSubtitles.match(pictures, 3, player))
        assertNull(FilePictureSubtitles.match(pictures, 4, player))
        assertEquals(
            "the only one without",
            Match(0, "language and order"),
            FilePictureSubtitles.match(listOf(picture(3, null), picture(4, "eng")), 3, player),
        )
    }

    @Test
    fun `a player that lists no picture track, or none that fits, has nothing to select`() {
        val pictures = listOf(picture(3, "eng"), picture(4, "eng"))
        assertNull(FilePictureSubtitles.match(pictures, 3, listOf(Listed("1", "en", text))))
        assertNull(FilePictureSubtitles.match(pictures, 3, emptyList()))
        assertNull(
            "three English tracks for two subtitles",
            FilePictureSubtitles.match(pictures, 3, List(3) { Listed("${it + 1}", "en", pgs) }),
        )
        assertNull(
            "not a subtitle looked for in the file",
            FilePictureSubtitles.match(pictures, 7, listOf(Listed("1", "en", pgs))),
        )
    }

    @Test
    fun `VobSub and DVB tracks count as pictures too`() {
        val pictures = listOf(picture(3, "eng"), picture(4, "ger"))
        val player = listOf(Listed("1", "en", "application/vobsub"), Listed("2", "de", "application/dvbsubs"))
        assertEquals(0, FilePictureSubtitles.match(pictures, 3, player)?.track)
        assertEquals(1, FilePictureSubtitles.match(pictures, 4, player)?.track)
    }

    @Test
    fun `languages compare across the ways they are written`() {
        assertEquals("en", FilePictureSubtitles.language("eng"))
        assertEquals("en", FilePictureSubtitles.language("en-US"))
        assertEquals("de", FilePictureSubtitles.language("ger"))
        assertEquals("de", FilePictureSubtitles.language("DEU"))
        assertEquals("fr", FilePictureSubtitles.language("fre"))
        assertEquals("he", FilePictureSubtitles.language("heb"))
        assertEquals("he", FilePictureSubtitles.language("iw"))
        assertEquals("", FilePictureSubtitles.language("und"))
        assertEquals("", FilePictureSubtitles.language(null))
        assertEquals("xyz", FilePictureSubtitles.language("xyz"))
    }
}
