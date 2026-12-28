package io.github.glacier_jellyfin.androidtv.core.player

import androidx.media3.common.MimeTypes
import io.github.mbustos27.nixie.tv.subtitles.PictureSubtitles

/**
 * Nixie (TV 1.5.0): which reader a side-loaded subtitle file gets, or null when the file is not text and must not be
 * side-loaded at all.
 *
 * Media3 needs the format up front for side-loaded files. Before, anything not recognized was read as SubRip, so a
 * picture-based track (PGS, VobSub, DVB) sent as its own file went through the text reader line by line: a start that
 * stalled for minutes and a log flooded with rejected lines.
 *
 * Nixie (TV 1.5.2): what counts as pictures is [PictureSubtitles], the rule the servers' answers are read with too, so a
 * track left out here is never offered as a separate file.
 */
internal object SideloadFormat {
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
        if (PictureSubtitles.isPicture(codec, url)) return null
        return text(PictureSubtitles.extensionOf(url)) ?: text(codec.orEmpty().trim().lowercase())
            ?: MimeTypes.APPLICATION_SUBRIP
    }
}
