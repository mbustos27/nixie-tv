// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * TV 1.1 (C): stream C's reads against the local Silo QA server, from the PC (native `127.0.0.1:8290` only). Opt-in:
 * `NIXIE_LIVE_SILO=1` (it signs in once, as S0's LiveSiloTest, and signs out at the end). It walks a film's page, a
 * show's seasons and episodes, the next episode and an episode's neighbours, a person, similar titles, the search page,
 * Glacier's search and suggestions, the trailer files and the skip markers, all through Glacier's repositories on the
 * Silo session, and checks that nothing reached the Jellyfin client. The accounts file is read, never printed; no token
 * is printed.
 */
class LiveSiloDetailsTest {

    @Test
    fun `stream C on the QA server - pages, seasons, episodes, people, search, trailers and markers`() = runBlocking {
        assumeTrue("set NIXIE_LIVE_SILO=1 to run against the local QA Silo", System.getenv("NIXIE_LIVE_SILO") == "1")
        SiloDetailsBed(live = ::signIn).use { bed ->
            try {
                walk(bed)
            } finally {
                bed.manager.signOut()
            }
        }
    }

    private suspend fun walk(bed: SiloDetailsBed) {
        val titles = bed.session.get("/api/v2/catalog?type=video&limit=50&skip_total=true")
            .siloAs(SiloPage.serializer(SiloCard.serializer())).items
        say("catalog: ${titles.size} films and shows")
        val film = film(bed, titles.first { it.contentId == "movie-tmdb-603" })
        show(bed, titles.first { it.contentId == "series-tvdb-73587" })
        people(bed, film)
        search(bed, film)
        collections(bed)
        say("Jellyfin client calls: ${SiloTripwire.trips}")
        assertEquals(emptyList<String>(), bed.trips())
    }

    // a film's page, its trailer files and similar titles
    private suspend fun film(bed: SiloDetailsBed, film: SiloCard): ItemDetails {
        val page = bed.details.details(bed.id(SiloIdKind.Item, film.contentId))
        val audio = page.tracks?.audio?.map { it.index }
        val subtitles = page.tracks?.subtitles?.map { it.index }
        val trailers = page.trailers
        say("a film's page: '${page.item.title}', ${page.cast.size} cast, ${page.directors.size} directors")
        say("versions ${page.versions.size}, chapters ${page.chapters.size}, audio $audio, subtitles $subtitles")
        say("${trailers.youTube.size} site trailers, ${trailers.localCount} trailer files, TMDB ${trailers.nixieTmdb}")
        assertEquals(ItemKind.Movie, page.item.kind)
        assertTrue("the cast is named", page.cast.isNotEmpty())
        assertTrue("the trailer button has something", trailers.any || trailers.nixieTmdb != null)
        say("trailer files: ${bed.details.localTrailers(page.item.id).size}")
        say("similar titles: ${bed.details.similar(page.item.id).size}")
        return page
    }

    // a show's seasons, a season's episodes, the next episode, an episode's neighbours and markers
    private suspend fun show(bed: SiloDetailsBed, show: SiloCard) {
        val showId = bed.id(SiloIdKind.Item, show.contentId)
        val showPage = bed.details.details(showId)
        val seasons = bed.details.seasons(showId)
        val numbers = seasons.map { it.number }
        say("a show: '${showPage.item.title}', ${showPage.seasonCount} seasons said, listed $numbers")
        say("its episodes: ${showPage.episodeCount}")
        val regular = seasons.first { it.number == 1 }
        val episodes = bed.details.episodes(showId, regular.id)
        val resume = episodes.map { it.resumePositionMs }
        say("season 1: ${episodes.size} episodes of '${episodes.firstOrNull()?.parentTitle}', resume at $resume")
        assertTrue(episodes.isNotEmpty())
        val next = bed.details.nextEpisode(showId)
        say("next episode: S${next?.seasonNumber}E${next?.episodeNumber} '${next?.title}'")
        val second = episodes.getOrNull(1) ?: episodes.first()
        val around = bed.details.neighbours(showId, second.id)
        val before = around.previous?.let { "S${it.seasonNumber}E${it.episodeNumber}" }
        val after = around.next?.let { "S${it.seasonNumber}E${it.episodeNumber}" }
        say("around S1E${second.episodeNumber}: before $before, after $after")
        val episodePage = bed.details.details(second.id)
        assertEquals("an episode's season is the season list's", regular.id, episodePage.seasonId)
        val markers = SiloSkips.markers(bed.session, episodePage).map { "${it.kind} ${it.startMs}-${it.endMs}" }
        say("an episode's markers (watch): $markers, chapters ${episodePage.chapters.size}")
    }

    // a cast member's page, and the same person found by their TMDB id
    private suspend fun people(bed: SiloDetailsBed, film: ItemDetails) {
        val castMember = film.cast.first()
        val person = bed.details.person(castMember.id)
        val credits = person.credits.map { it.item.title }
        say("a person: '${person.name}', TMDB ${person.tmdbId}, born ${person.born}, titles here: $credits")
        assertTrue(person.credits.isNotEmpty())
        val found = person.tmdbId?.let { bed.details.findPerson(it, person.name) }
        assertEquals("a TMDB cast member is found again", castMember.id, found)
    }

    // the search page, Glacier's search and its suggestions
    private suspend fun search(bed: SiloDetailsBed, film: ItemDetails) {
        val search = bed.nixieSearch.search("matrix").items.map { it.item }
        say("the search page for 'matrix': ${search.map { "${it.kind}:${it.title}" }}")
        assertTrue(search.any { it.id == film.item.id })
        val firstName = film.cast.first().name.substringBefore(' ')
        val people = bed.nixieSearch.search(firstName).items.filter { it.item.kind == ItemKind.Person }
        say("people for '$firstName': ${people.size}")
        say("Glacier's search for 'matrix': ${bed.search.search("matrix").map { it.title }}")
        val suggestions = bed.search.suggestions()
        say("suggestions (added last): ${suggestions.map { it.title }}")
        assertTrue(suggestions.isNotEmpty())
    }

    // a personal collection and a library's open as pages (the review's Minor 5)
    private suspend fun collections(bed: SiloDetailsBed) {
        val own = bed.session.get("/api/v2/collections").siloAs(SiloPage.serializer(SiloCollection.serializer())).items
        val shelf = bed.session.get("/api/v2/library/1/collections").siloAs(SiloLibraryCollections.serializer())
        for (id in (own + shelf.collections).map { it.id }) {
            val page = bed.details.details(bed.id(SiloIdKind.Collection, id)).item
            say("a collection: '${page.title}', ${page.childCount} titles")
            assertEquals(ItemKind.Collection, page.kind)
        }
    }

    // a password sign-in of the QA account's user, kept as the account's session for its primary profile
    private suspend fun signIn(sessions: SiloSessions): Pair<String, String> {
        val (username, password) = credentials()
        val deviceId = "nixie-tv-c-live-" + UUID.randomUUID().toString().take(8)
        val auth = SiloAuth(sessions.clients.create(NATIVE, deviceId))
        val serverId = auth.serverId()
        val tokens = auth.login(username, password)
        val account = auth.account(tokens.accessToken)
        val profiles = auth.profiles(tokens.accessToken)
        val profile = profiles.firstOrNull { it.isPrimary && !it.hasPin } ?: profiles.first { !it.hasPin }
        val user = sessions.signIn(ServerInfo(serverId, "QA", NATIVE, null), tokens, account, deviceId, profile, null)
        say("signed in: ${profiles.size} profile(s)")
        return serverId to user.userId
    }

    // the accounts file's "user" (a parse failure would quote the file: it is said in words only)
    private fun credentials(): Pair<String, String> {
        val file = File(System.getenv("NIXIE_LIVE_SILO_CREDENTIALS") ?: "F:\\Dev\\silo-qa\\qa-credentials.json")
        val root = runCatching { Json.parseToJsonElement(file.readText().removePrefix("\uFEFF")).jsonObject }
            .getOrElse { throw IllegalStateException("the QA accounts file couldn't be read as JSON") }
        val user = root.getValue("user").jsonObject
        return user.getValue("username").jsonPrimitive.content to user.getValue("password").jsonPrimitive.content
    }

    private fun say(line: String) = println("[live silo C] $line")

    private companion object {
        const val NATIVE = "http://127.0.0.1:8290"
    }
}
