// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

/**
 * TV 1.5.3: a picture subtitle (PGS, VobSub, DVB) of a title whose original file plays, which may be one of the
 * file's own streams. The player looks for it among the picture tracks it finds in the file; what the server says
 * about where the subtitle comes from is only a hint ([hinted]), since a real Silo's words for it are not known.
 */
data class NixieFilePicture(
    /** The subtitle's index, as [io.github.glacier_jellyfin.androidtv.core.data.media.Track.index]. */
    val index: Int,
    /** Its language as the server names it ("eng", "en"), null when it names none. */
    val language: String?,
    /** The plan's `stream_index` for it, when the plan gives one. */
    val streamIndex: Int?,
    /** The server says it is a stream of the file (the file's own track list, or the plan's entry). */
    val hinted: Boolean,
)
