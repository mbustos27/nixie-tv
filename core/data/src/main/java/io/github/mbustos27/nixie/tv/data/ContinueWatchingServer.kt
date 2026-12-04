// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data

import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.mbustos27.nixie.tv.silo.SiloHome
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.extensions.userDataApi
import org.jellyfin.sdk.model.api.UpdateUserItemDataDto
import org.jellyfin.sdk.model.api.UserItemDataDto

/**
 * Nixie: the signed-in profile's resume points on its server, for [ContinueWatchingRemovals]. TV 1.1 (B): on Silo,
 * its own API (SiloHome): a removal clears the resume point (`DELETE progress/{id}/position`, never a home
 * dismissal) and its Undo puts it back with one `sync/progress`.
 */
@Singleton
class ContinueWatchingServer @Inject constructor(private val sessions: SessionManager) : RemovalServer {

    override suspend fun snapshot(itemId: UUID): ResumeSnapshot = withContext(Dispatchers.IO) {
        silo()?.let { return@withContext SiloHome.snapshot(it, itemId) } // TV 1.1 (B)
        api().userDataApi.getItemUserData(itemId = itemId).content.toSnapshot()
    }

    override suspend fun setPosition(itemId: UUID, positionTicks: Long) {
        withContext(Dispatchers.IO) {
            silo()?.let { return@withContext SiloHome.setPosition(it, itemId, positionTicks) } // TV 1.1 (B)
            api().userDataApi.updateItemUserData(
                itemId = itemId,
                data = UpdateUserItemDataDto(playbackPositionTicks = positionTicks),
            )
        }
    }

    private fun api() = checkNotNull(sessions.session.value) { "No profile is signed in" }.api

    private fun silo() = checkNotNull(sessions.session.value) { "No profile is signed in" }.silo
}

internal fun UserItemDataDto.toSnapshot() = ResumeSnapshot(
    positionTicks = playbackPositionTicks,
    played = played,
    playCount = playCount,
    lastPlayed = lastPlayedDate,
)
