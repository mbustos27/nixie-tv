// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.Protection
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.log.Log
import java.util.UUID
import java.util.WeakHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/**
 * TV 1.1 (E): this TV's age limit ([Protection]) on a Silo profile, with no Jellyfin request. Silo itself hides what the
 * Silo profile's own limits exclude (`max_content_rating`, `max_advisory_age`) from every request made as the profile,
 * so this is only the TV's own limit on top, judged as Jellyfin judges it (AgeFilter's `blockedTitles`):
 * - **A title's age** comes from its content rating ([ageOf]), noted from the lists AgeFilter screens; a title no list
 *   showed is read once (`catalog/items/{id}`).
 * - **An episode or a season without a rating of its own takes its series'** (Silo leaves `content_rating` out for
 *   episodes), as Jellyfin's `filterRated` does: the series from the list ([MediaItem.seriesId]) or the title's page,
 *   its rating read once per sign-in.
 * - **Unrated, or a rating this TV can't read:** hidden only with [Protection.blockUnrated], as on Jellyfin.
 * - **A check that fails hides nothing**, as on Jellyfin (the next list asks again).
 */
@Singleton
class SiloAgeFilter @Inject constructor() {
    private class Seen(
        val rating: String?,
        val kind: ItemKind?,
        val seriesId: UUID?,
    )

    private val seen = WeakHashMap<SiloSession, MutableMap<UUID, Seen>>()

    /** The titles' ratings, kinds and series of a list about to be screened (no request). */
    fun note(silo: SiloSession, items: List<MediaItem>) {
        synchronized(seen) {
            val known = seen.getOrPut(silo) { HashMap() }
            items.forEach { known[it.id] = Seen(it.officialRating, it.kind, it.seriesId) }
        }
    }

    /** Of [ids], the titles over [protection]'s limit; one whose check failed is not among them. */
    suspend fun blocked(
        silo: SiloSession,
        ids: List<UUID>,
        protection: Protection,
    ): Set<UUID> = ids.filterTo(HashSet()) { id ->
        val rating = try {
            ratingOf(silo, id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SiloError) {
            Log.i(TAG, "A title's rating couldn't be read (${e.failure} ${e.status}); it isn't hidden")
            return@filterTo false
        }
        over(rating, protection.maxAge.age, protection.blockUnrated)
    }

    // the title's own rating; an episode's or a season's without one, its series' (Jellyfin's filterRated)
    private suspend fun ratingOf(silo: SiloSession, id: UUID): String? {
        val title = known(silo, id) ?: read(silo, id)
        if (ageOf(title.rating) != null || title.kind !in INHERITS) return title.rating
        val series = title.seriesId ?: return title.rating
        return (known(silo, series) ?: read(silo, series)).rating
    }

    private fun known(silo: SiloSession, id: UUID): Seen? = synchronized(seen) { seen[silo]?.get(id) }

    // the title's page, read once: its rating, its kind and its series
    private suspend fun read(silo: SiloSession, id: UUID): Seen {
        val native = silo.ids.toNative(id)?.second ?: return Seen(null, null, null)
        val page = silo.get("/api/v2/catalog/items/${segment(native)}").obj()
        val kind = when (page.text("type")) {
            "episode" -> ItemKind.Episode
            "season" -> ItemKind.Season
            "series" -> ItemKind.Series
            else -> ItemKind.Movie
        }
        val series = page.text("series_id")?.takeIf { it.isNotEmpty() }?.let { silo.ids.remember(SiloIdKind.Item, it) }
        return Seen(page.text("content_rating"), kind, series).also {
            synchronized(seen) { seen.getOrPut(silo) { HashMap() }[id] = it }
        }
    }

    companion object {
        private const val TAG = "SiloAgeFilter"
        private val INHERITS = setOf(ItemKind.Episode, ItemKind.Season)

        /**
         * Whether a title rated [rating] is over [limit] (null: no age limit); unrated, or rated in a way this TV can't
         * read, it is hidden only with [blockUnrated] (as on Jellyfin).
         */
        fun over(
            rating: String?,
            limit: Int?,
            blockUnrated: Boolean,
        ): Boolean {
            val age = ageOf(rating) ?: return blockUnrated
            return limit != null && age > limit
        }

        /**
         * The minimum age a content rating says; null for unrated (none, NR, TV-NR, Unrated...) and for a rating this
         * TV can't read. Silo's country prefix goes first (`GB:PG`, `KR:ALL`, `IN:UA`, `JP:PG12`), and so does the
         * German "FSK" / "DE" as the TV's badges read it. Then the number in it ("PG-13", "TV-14", "12A", "16+",
         * "MA15+", "PG12", "R18+"), else the letters of the common systems ([LETTERS]).
         */
        fun ageOf(rating: String?): Int? {
            var text = rating?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null
            text = text.replace(Regex("^[A-Z]{2}[:/]\\s*"), "") // Silo's country prefix
            text = text.replace(Regex("^(?:FSK|DE)[\\s-]*"), "")
            text = text.removePrefix("TV-").removePrefix("TV ").trim()
            if (text in UNRATED) return null
            Regex("\\d{1,2}").find(text)?.let { return it.value.toInt() }
            return LETTERS[text]
        }

        private val UNRATED = setOf("", "NR", "N/A", "NA", "UNRATED", "NOT RATED", "E", "EXEMPT", "RP", "PENDING")

        /** Ratings without a number, as Jellyfin's tables score them (US film and TV, GB, IN, KR, FR, BR, AU, NL...). */
        private val LETTERS = mapOf(
            // everyone
            "G" to 0, "Y" to 0, "U" to 0, "UC" to 0, "ALL" to 0, "L" to 0, "AL" to 0, "TP" to 0, "APPROVED" to 0,
            "PASSED" to 0, "GA" to 0,
            // with parents
            "PG" to 10, "GP" to 10, "M/PG" to 10,
            // teenagers and up
            "UA" to 12, "M" to 15, "R" to 17, "MA" to 17, "A" to 18, "S" to 18, "X" to 18, "XXX" to 18, "AO" to 18,
        )
    }
}
