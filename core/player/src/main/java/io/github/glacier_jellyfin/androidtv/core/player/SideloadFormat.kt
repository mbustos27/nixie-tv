package io.github.glacier_jellyfin.androidtv.core.player

import androidx.media3.common.MimeTypes

/**
 * Nixie (TV 1.5.0): which reader a side-loaded subtitle file gets, or null when the file is not text and must not be
 * side-loaded at all.
 *
 * Media3 needs the format up front for side-loaded files. Before, anything not recognized was read as SubRip, so a
 * picture-based track (PGS, VobSub, DVB) sent as its own file went through the text reader line by line: a start that
 * stalled for minutes and a log flooded with rejected lines.
 */
internal object SideloadFormat {
    private val PICTURES = setOf(
        "pgs", "pgssub", "hdmv_pgs_subtitle", "sup",
        "dvdsub", "dvd_subtitle", "vobsub", "sub", "idx",
        "dvbsub", "dvb_subtitle", "xsub",
    )

    private fun text(format: String): String? = when (format) {
        "srt", "subrip" -> MimeTypes.APPLICATION_SUBRIP
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        "vtt", "webvtt" -> MimeTypes.TEXT_VTT
        "ttml" -> MimeTypes.APPLICATION_TTML
        else -> null
    }

    /**
     * The URL's extension decides when it names a format; else the codec. A picture format on either side means no
     * side-load. A file that names nothing known is read as SubRip, as before.
     */
    fun mimeType(url: String, codec: String?): String? {
        val extension = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
            .substringAfterLast('.', "").lowercase()
        val named = codec.orEmpty().lowercase()
        if (extension in PICTURES || named in PICTURES) return null
        return text(extension) ?: text(named) ?: MimeTypes.APPLICATION_SUBRIP
    }
}
