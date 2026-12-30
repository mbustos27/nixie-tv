// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import androidx.lifecycle.SavedStateHandle
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.DetailRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryPage
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.playback.PlaybackRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.ProfileSettings
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.library.BrowseMemory
import io.github.glacier_jellyfin.androidtv.library.LibraryViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** TV 1.5.4: the real LibraryViewModel over 210 films, whose next answers a test can make fail ([failures], in turn). */
internal class LibraryPauseBed {
    val failures = ArrayDeque<Exception>()

    /** A title marked watched, or its playback ended. */
    val played = MutableSharedFlow<UUID>(extraBufferCapacity = 8)

    /** Films the server no longer lists. */
    val gone = mutableSetOf<Int>()

    /** Where each page asked for started. */
    val asked = mutableListOf<Int>()

    /** How many titles each page was asked for. */
    val limits = mutableListOf<Int>()

    private fun answer(start: Int, limit: Int): LibraryPage {
        asked += start
        limits += limit
        failures.removeFirstOrNull()?.let { throw it }
        val listed = (0 until TOTAL) - gone
        return LibraryPage(listed.drop(start).take(limit).map(::film), listed.size, serverOrder = true)
    }

    fun model(dispatcher: CoroutineDispatcher): LibraryViewModel {
        val repository = mockk<LibraryRepository>(relaxed = true)
        coEvery { repository.firstPage(any(), any()) } answers { answer(0, secondArg()) }
        coEvery { repository.page(any(), any(), any(), any(), any(), any()) } answers {
            answer(secondArg(), thirdArg())
        }
        // a jump goes by the index: to the 141st title
        coEvery { repository.indexReady(any()) } returns true
        coEvery { repository.indexOfLetter(any(), any()) } returns 140
        coEvery { repository.rowStart(any(), any(), any()) } answers { secondArg() }
        coEvery { repository.availableLetters(any(), any()) } returns emptySet()
        coEvery { repository.knownLetters(any()) } returns emptySet()
        every { repository.progress } returns MutableStateFlow(null)
        val settings = mockk<SettingsRepository>(relaxed = true)
        every { settings.settings } returns MutableStateFlow(ProfileSettings())
        coEvery { settings.current() } returns ProfileSettings()
        val sessions = mockk<SessionManager>(relaxed = true)
        every { sessions.session } returns MutableStateFlow(null)
        val details = mockk<DetailRepository>(relaxed = true)
        every { details.playedChanged } returns played
        val playback = mockk<PlaybackRepository>(relaxed = true)
        every { playback.stopped } returns MutableSharedFlow()
        val home = mockk<HomeRepository>(relaxed = true)
        every { home.kinds } returns MutableStateFlow(listOf(LibraryKind.Movies))
        return LibraryViewModel(
            SavedStateHandle(mapOf("kind" to LibraryKind.Movies.name)),
            repository,
            sessions,
            settings,
            mockk(relaxed = true),
            mockk(relaxed = true),
            details,
            playback,
            home,
            mockk(relaxed = true),
            BrowseMemory(flowOf(null), dispatcher),
        )
    }

    companion object {
        const val TOTAL = 210

        fun name(n: Int) = "Film %05d".format(n)

        fun film(n: Int) = MediaItem(
            id = UUID.nameUUIDFromBytes("film-$n".toByteArray()), kind = ItemKind.Movie, title = name(n),
            sortName = null, year = 2000, communityRating = null, officialRating = null, runtimeMinutes = null,
            genres = emptyList(), overview = null, parentTitle = null, seasonNumber = null, episodeNumber = null,
            progress = null, remainingMinutes = null, unwatchedCount = null, isFavorite = false, played = false,
            childCount = null, quality = null, posterUrl = null, thumbUrl = null, backdropUrl = null,
        )
    }
}
