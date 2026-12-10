// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

import io.github.glacier_jellyfin.androidtv.core.data.media.TrackChoices
import io.github.glacier_jellyfin.androidtv.core.data.settings.RememberedTracks
import io.github.glacier_jellyfin.androidtv.core.data.settings.ServerPreferences
import io.github.glacier_jellyfin.androidtv.core.data.settings.TrackKey
import io.github.glacier_jellyfin.androidtv.core.data.settings.closestTrack
import kotlinx.serialization.Serializable

/**
 * TV 1.1.1 (the owner, 2026-12-07: "save subtitles on/off between program restarts"; desktop 1.12.3's play stream):
 * the profile's subtitles on or off, as the viewer last turned them in the player or on a title's page, with the
 * subtitles last turned on ([track], kept when they are turned off). Kept in the profile's settings, so a restart keeps
 * it. A title whose show kept its own choice ([LastTracks][io.github.glacier_jellyfin.androidtv.core.data.settings.LastTracks])
 * follows that; any other plays with these: off when they were off, on in that language when the title has it, else the
 * profile's Subtitles mode as before. Changing the Subtitles mode in Settings forgets it. Jellyfin and Silo.
 */
@Serializable
data class KeptSubtitles(val on: Boolean, val track: TrackKey? = null)

/**
 * The subtitles to start a title with from the profile's kept choice: [RememberedTracks.SUBTITLES_OFF], a track's index
 * in [choices], or null (nothing kept, or no track in that language: the Subtitles mode decides).
 */
fun KeptSubtitles?.subtitleIn(choices: TrackChoices?): Int? = when {
    this == null || choices == null -> null
    !on -> RememberedTracks.SUBTITLES_OFF
    else -> track?.let { closestTrack(it, choices.subtitles) }?.index
}

/** The kept choice after the viewer picked subtitles [picked] (null: off); turning them off keeps the last language. */
fun KeptSubtitles?.afterPick(picked: TrackKey?): KeptSubtitles =
    KeptSubtitles(on = picked != null, track = picked ?: this?.track)

/**
 * The review (1.1.1, Major): the profile's kept subtitles follow "Remember subtitle choice" (the server's preferences,
 * Silo's own on a Silo profile) like a show's kept tracks: with it off, nothing kept is used and no pick is kept.
 * [preferences] not known (not loaded, the server not reached): its default, on.
 */
fun ServerPreferences?.keepsSubtitles(): Boolean = this?.rememberSubtitles != false

/** [this] kept choice while [preferences] keep subtitles ([keepsSubtitles]), else none. */
fun KeptSubtitles?.ifKept(preferences: ServerPreferences?): KeptSubtitles? = takeIf { preferences.keepsSubtitles() }
