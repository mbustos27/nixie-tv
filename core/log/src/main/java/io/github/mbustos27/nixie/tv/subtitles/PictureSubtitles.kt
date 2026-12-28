// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.subtitles

/**
 * Nixie (TV 1.5.2): the one rule for "this subtitle is pictures, not text" (PGS, VobSub, DVB, XSUB), for the player
 * (which file it side-loads) and for both servers' answers (how a track reaches the screen).
 *
 * Media3 draws these only from inside the played file. Its readers take the container's packets, not a `.sup` or an
 * `.idx`/`.sub` file, so a picture subtitle that comes as its own file can only be burned into the picture by the server.
 *
 * It lives in this module because it is the only one the player and the data layer share.
 */
object PictureSubtitles {
    private val NAMES = setOf(
        "pgs", "pgssub", "hdmv_pgs_subtitle", "sup",
        "dvdsub", "dvd_subtitle", "vobsub", "sub", "idx",
        "dvbsub", "dvb_subtitle", "xsub",
    )

    /** A codec as either server or the file names it, in any case ("PGSSUB", "hdmv_pgs_subtitle"). */
    fun isPictureCodec(codec: String?): Boolean = codec?.trim()?.lowercase() in NAMES

    /** The extension an address ends in, lower case and without its query; empty when it has none. */
    fun extensionOf(url: String?): String = url.orEmpty().substringBefore('?').substringBefore('#')
        .substringAfterLast('/').substringAfterLast('.', "").lowercase()

    /** A picture format by its codec or by what the file's address ends in: either one is enough. */
    fun isPicture(codec: String?, url: String? = null): Boolean = isPictureCodec(codec) || extensionOf(url) in NAMES
}
