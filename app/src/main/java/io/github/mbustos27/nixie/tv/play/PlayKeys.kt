// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import androidx.compose.ui.input.key.Key

/**
 * Nixie (TV 1.2.0, parity with desktop 1.12.4's "one click is one pause or play"): what the remote's keys do to pause and
 * play in the player. One press is one pause or play:
 * - A held key's repeats do nothing. A remote repeats OK and Play/Pause while it is held; with the controls up and the
 *   seek bar chosen, each repeat paused or played again, so the video flipped until the key was let go.
 * - Play only plays and Pause only pauses; both used to toggle like Play/Pause.
 * - With the audio, subtitles, chapters or info panel open, the media keys still pause and play the video (they went to
 *   the music player).
 *
 * Each pause or play the user asks for gets one log line with where it came from ([asked]), never a title.
 */
object PlayKeys {

    /** Where a pause or play came from, as the log line names it. */
    enum class Source(val word: String) {
        /** OK with the controls hidden, as a click on the picture. */
        Ok("OK on the picture"),
        SeekBarOk("OK on the seek bar"),
        Button("the Play/Pause button"),
        PlayPauseKey("the Play/Pause key"),
        PlayKey("the Play key"),
        PauseKey("the Pause key"),
    }

    /** What a media key asks for: [Source] and the way it wants, null to toggle. */
    data class MediaPress(val source: Source, val play: Boolean?)

    /** The remote's media key [key] as a pause or play, null for any other key. */
    fun mediaPress(key: Key): MediaPress? = when (key) {
        Key.MediaPlayPause -> MediaPress(Source.PlayPauseKey, play = null)
        Key.MediaPlay -> MediaPress(Source.PlayKey, play = true)
        Key.MediaPause -> MediaPress(Source.PauseKey, play = false)
        else -> null
    }

    /** OK in any of its forms. */
    fun isOk(key: Key): Boolean = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter

    /** A key held down: Android sends its press again with a [repeatCount] above 0. */
    fun isRepeat(repeatCount: Int): Boolean = repeatCount > 0

    /**
     * Whether a press pauses (true) or plays (false) a player that is [playing]; null when it changes nothing: Play while
     * it plays, Pause while it is paused. [play] is what the press wants, null to toggle.
     */
    fun pauses(playing: Boolean, play: Boolean?): Boolean? = when (play) {
        null -> playing
        true -> if (playing) null else false
        false -> if (playing) true else null
    }

    /** The log line: "pause asked by the Play/Pause key". */
    fun asked(pause: Boolean, source: Source): String = "${if (pause) "Pause" else "Play"} asked by ${source.word}"
}
