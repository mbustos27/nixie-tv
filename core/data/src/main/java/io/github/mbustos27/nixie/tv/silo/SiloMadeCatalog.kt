// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// MagicNumber: the categories' years are the years.
@file:Suppress("MagicNumber")

package io.github.mbustos27.nixie.tv.silo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One "Made by Nixie" category (desktop's `micro-genres.json`), as rules Silo's catalog answers itself: genres, years,
 * countries (Silo's two-letter codes), studios and networks. Its name is a string of the app's, by [id].
 */
class NixieMadeCategory internal constructor(
    val id: String,
    /** Shows, else films. */
    val shows: Boolean,
    /** Categories alike: the lineup takes one of each family. */
    val family: String,
    internal val all: List<String>,
    internal val any: List<String> = emptyList(),
    internal val none: List<String> = emptyList(),
    internal val years: IntRange? = null,
    internal val countries: List<String> = emptyList(),
    /** A film's studios, a show's networks. */
    internal val makers: List<String> = emptyList(),
) {
    /** Whether a title of these [genres] is this category's taste. */
    internal fun likes(genres: List<String>): Boolean =
        all.all { it in genres } && (any.isEmpty() || any.any { it in genres }) && none.none { it in genres }

    /** This category as Silo's rule groups (each group `all` or `any`, the groups all at once). */
    internal fun groups(): JsonArray = buildJsonArray {
        val must = buildList {
            all.forEach { add(SiloMadeRules.rule("genre", "contains", it)) }
            none.forEach { add(SiloMadeRules.rule("genre", "is_not", it)) }
            years?.let {
                add(SiloMadeRules.rule("year", "gte", it.first))
                add(SiloMadeRules.rule("year", "lte", it.last))
            }
            add(SiloMadeRules.rule("rating_tmdb", "gte", SiloMadeRules.RATED))
        }
        add(SiloMadeRules.group("all", must))
        listOf("genre" to any, "country" to countries, (if (shows) "network" else "studio") to makers)
            .filter { it.second.isNotEmpty() }
            .forEach { (field, values) ->
                val op = if (field == "genre") "contains" else "is"
                add(SiloMadeRules.group("any", values.map { SiloMadeRules.rule(field, op, it) }))
            }
    }
}

/** Silo's rules as JSON. */
internal object SiloMadeRules {
    /** A title with any rating at all (Silo sorts one with none wherever it likes). */
    const val RATED = 0.1

    fun rule(
        field: String,
        op: String,
        value: Any,
    ): JsonObject = buildJsonObject {
        put("field", field)
        put("op", op)
        put(
            "value",
            when (value) {
                is Boolean -> JsonPrimitive(value)
                is Number -> JsonPrimitive(value)
                else -> JsonPrimitive(value.toString())
            },
        )
    }

    fun group(match: String, rules: List<JsonObject>): JsonObject = buildJsonObject {
        put("match", match)
        put("rules", JsonArray(rules))
    }
}

/**
 * The categories the TV makes: those of desktop's that need no keyword, no overview text and no index of the library.
 * A category whose rule Silo refuses, or with too few titles, is left out.
 */
object NixieMadeCatalog {
    private const val SCI_FI = "Science Fiction"
    private const val DOCUMENTARY = "Documentary"
    private const val ANIMATION = "Animation"
    private val drawn = listOf(ANIMATION, "Anime")
    private val kids = listOf("Children", "Kids", "Family")
    private val fantastic = listOf("Fantasy", "Sci-Fi & Fantasy")
    private val sciFi = listOf(SCI_FI, "Sci-Fi & Fantasy")
    private val talk = listOf("Talk Show", "Talk", "Game Show", "Drama") + kids
    private val nordic = listOf("DK", "SE", "NO", "FI", "IS")

    private fun films(
        id: String,
        family: String,
        vararg all: String,
        any: List<String> = emptyList(),
        none: List<String> = emptyList(),
        years: IntRange? = null,
        countries: List<String> = emptyList(),
        makers: List<String> = emptyList(),
    ) = NixieMadeCategory(id, shows = false, family, all.toList(), any, none, years, countries, makers)

    private fun shows(
        id: String,
        family: String,
        vararg all: String,
        any: List<String> = emptyList(),
        none: List<String> = emptyList(),
        years: IntRange? = null,
        makers: List<String> = emptyList(),
    ) = NixieMadeCategory(id, shows = true, family, all.toList(), any, none, years, makers = makers)

    val categories: List<NixieMadeCategory> = listOf(
        films("crime_dramas_70s", "crime", "Crime", "Drama", none = listOf(DOCUMENTARY, ANIMATION), years = 1970..1979),
        films("crime_thrillers_80s", "crime", "Crime", "Thriller", none = listOf(ANIMATION), years = 1980..1989),
        films("crime_comedies_uk", "crime", "Crime", "Comedy", countries = listOf("GB")),
        films("crime_thrillers_nordic", "crime", "Crime", "Thriller", countries = nordic),
        films("thrillers_korea", "thriller", "Thriller", countries = listOf("KR")),
        films("horror_comedies_80s", "horror", "Horror", "Comedy", years = 1980..1989),
        films("horror_japan", "horror", "Horror", none = listOf(ANIMATION), countries = listOf("JP")),
        films("horror_korea", "horror", "Horror", countries = listOf("KR")),
        films("scifi_50s", "sci-fi", SCI_FI, none = listOf(ANIMATION), years = 1950..1959),
        films("scifi_dramas_10s", "sci-fi", SCI_FI, "Drama", none = listOf(ANIMATION), years = 2010..2019),
        films("scifi_action_80s", "sci-fi", SCI_FI, "Action", years = 1980..1989),
        films("fantasy_adventures_80s", "fantasy", "Fantasy", "Adventure", years = 1980..1989),
        films("action_hong_kong_80s", "action", "Action", years = 1980..1989, countries = listOf("HK")),
        films("action_thrillers_80s", "action", "Action", "Thriller", years = 1980..1989),
        films("action_comedies_80s", "action", "Action", "Comedy", none = listOf(ANIMATION), years = 1980..1989),
        films("war_comedies", "war", "War", "Comedy"),
        films("westerns_50s", "western", "Western", years = 1950..1959),
        films("spaghetti_westerns", "western", "Western", countries = listOf("IT")),
        films("romcoms_80s", "romance", "Comedy", "Romance", years = 1980..1989),
        films(
            "comedies_uk_60s",
            "comedy",
            "Comedy",
            none = listOf(ANIMATION),
            years = 1960..1969,
            countries = listOf("GB"),
        ),
        films("comedies_france_70s", "comedy", "Comedy", years = 1970..1979, countries = listOf("FR")),
        films("romantic_dramas_40s", "romance", "Drama", "Romance", years = 1940..1949),
        films("historical_romances", "romance", "Romance", "History"),
        films("docs_true_crime", "documentary", DOCUMENTARY, "Crime"),
        films("docs_history", "documentary", DOCUMENTARY, "History"),
        films(
            "animated_grown_ups",
            "animation",
            ANIMATION,
            any = listOf("Crime", "Thriller", "Horror", "War"),
            none = listOf("Family"),
        ),
        films(
            "disney_animation_90s",
            "animation",
            ANIMATION,
            years = 1990..1999,
            makers = listOf(
                "Walt Disney Pictures",
                "Walt Disney Animation Studios",
                "Walt Disney Feature Animation",
                "Walt Disney Productions",
            ),
        ),
        films("anime_scifi", "anime", ANIMATION, SCI_FI, countries = listOf("JP")),
        films("anime_fantasy", "anime", ANIMATION, "Fantasy", countries = listOf("JP")),
        shows("tv_sitcoms_80s", "sitcom", "Comedy", none = drawn + talk, years = 1980..1989),
        shows("tv_sitcoms_90s", "sitcom", "Comedy", none = drawn + talk, years = 1990..1999),
        shows(
            "tv_hbo_dramas_10s",
            "prestige",
            "Drama",
            none = drawn + DOCUMENTARY,
            years = 2010..2019,
            makers = listOf("HBO"),
        ),
        shows("tv_amc_dramas", "prestige", "Drama", none = drawn + DOCUMENTARY, makers = listOf("AMC", "AMC+")),
        shows("tv_fx_dramas", "prestige", "Drama", none = drawn + DOCUMENTARY, makers = listOf("FX", "FX on Hulu")),
        shows(
            "tv_apple_dramas",
            "prestige",
            "Drama",
            none = drawn + DOCUMENTARY,
            makers = listOf("Apple TV", "Apple TV+"),
        ),
        shows("tv_netflix_crime", "tv-crime", "Crime", "Drama", none = drawn + DOCUMENTARY, makers = listOf("Netflix")),
        shows(
            "tv_bbc_crime",
            "tv-crime",
            "Crime",
            "Drama",
            none = drawn + DOCUMENTARY,
            makers = listOf("BBC One", "BBC Two", "BBC Three", "BBC Four", "BBC"),
        ),
        shows(
            "tv_korean_dramas",
            "tv-world",
            "Drama",
            none = drawn + "Reality",
            makers = listOf("tvN", "JTBC", "KBS 2", "KBS2", "MBC", "ENA", "TVING", "Coupang Play"),
        ),
        shows("tv_anime_mystery", "tv-anime", "Anime", "Mystery", "Thriller"),
        shows("tv_anime_horror_10s", "tv-anime", "Anime", "Horror", years = 2010..2019),
        shows("tv_anime_sports", "tv-anime", "Anime", "Sport", none = kids),
        shows("tv_adult_swim", "tv-animation", ANIMATION, "Comedy", makers = listOf("Adult Swim")),
        shows("tv_cartoons_80s", "tv-animation", ANIMATION, any = kids, none = listOf("Anime"), years = 1980..1989),
        shows("tv_apple_scifi", "tv-sci-fi", any = sciFi, makers = listOf("Apple TV", "Apple TV+")),
        shows("tv_hbo_fantasy", "tv-fantasy", any = fantastic, none = drawn, makers = listOf("HBO", "HBO Max", "Max")),
        shows("tv_supernatural_horror", "tv-horror", "Horror", "Drama", any = fantastic, none = drawn),
        shows(
            "tv_hbo_mini",
            "tv-mini",
            "Mini-Series",
            none = listOf(DOCUMENTARY),
            makers = listOf("HBO", "HBO Max", "Max"),
        ),
        shows("tv_netflix_true_crime", "tv-documentary", DOCUMENTARY, "Crime", makers = listOf("Netflix")),
    )

    fun of(id: String): NixieMadeCategory? = categories.firstOrNull { it.id == id }
}
