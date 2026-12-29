// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import android.content.Context
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.settings.UiLocale
import io.github.mbustos27.nixie.tv.data.NixieHoliday
import io.github.mbustos27.nixie.tv.home.title
import io.github.mbustos27.nixie.tv.silo.NixieMadeKind
import io.github.mbustos27.nixie.tv.silo.NixieMadeWords
import io.github.mbustos27.nixie.tv.silo.SiloMade

/** The names of the "Made by Nixie" collections ([SiloMade]) in the app's language, whichever it is when one is made. */
class NixieMadeText(private val context: Context) : NixieMadeWords {
    override fun title(kind: NixieMadeKind, name: String): String = with(UiLocale.wrap(context)) {
        when (kind) {
            NixieMadeKind.NextIn -> getString(R.string.nixie_made_next, name)
            NixieMadeKind.MoreLike -> getString(R.string.nixie_made_like, name)
            NixieMadeKind.Seasonal -> NixieHoliday.ofKey(name)?.let { getString(it.title()) } ?: name
            NixieMadeKind.Acclaimed -> getString(R.string.nixie_made_acclaimed)
            NixieMadeKind.Short -> getString(R.string.nixie_made_short)
            NixieMadeKind.Unfinished -> getString(R.string.nixie_made_unfinished)
            NixieMadeKind.Category -> categories[name]?.let(::getString) ?: name
        }
    }

    override fun reason(kind: NixieMadeKind, name: String): String = with(UiLocale.wrap(context)) {
        when (kind) {
            NixieMadeKind.NextIn -> getString(R.string.nixie_made_next_why)
            NixieMadeKind.MoreLike -> getString(R.string.nixie_made_like_why, name)
            NixieMadeKind.Seasonal -> getString(R.string.nixie_made_season_why)
            NixieMadeKind.Acclaimed -> getString(R.string.nixie_made_acclaimed_why)
            NixieMadeKind.Short -> getString(R.string.nixie_made_short_why)
            NixieMadeKind.Unfinished -> getString(R.string.nixie_made_unfinished_why)
            NixieMadeKind.Category -> getString(R.string.nixie_made_category_why)
        }
    }

    companion object {
        /** Called once as the app starts (GlacierApplication). */
        fun install(context: Context) {
            SiloMade.words = NixieMadeText(context.applicationContext)
        }

        /** Each category's name, by its id in NixieMadeCatalog. */
        internal val categories: Map<String, Int> = mapOf(
            "crime_dramas_70s" to R.string.nixie_made_c_crime_dramas_70s,
            "crime_thrillers_80s" to R.string.nixie_made_c_crime_thrillers_80s,
            "crime_comedies_uk" to R.string.nixie_made_c_crime_comedies_uk,
            "crime_thrillers_nordic" to R.string.nixie_made_c_crime_thrillers_nordic,
            "thrillers_korea" to R.string.nixie_made_c_thrillers_korea,
            "horror_comedies_80s" to R.string.nixie_made_c_horror_comedies_80s,
            "horror_japan" to R.string.nixie_made_c_horror_japan,
            "horror_korea" to R.string.nixie_made_c_horror_korea,
            "scifi_50s" to R.string.nixie_made_c_scifi_50s,
            "scifi_dramas_10s" to R.string.nixie_made_c_scifi_dramas_10s,
            "scifi_action_80s" to R.string.nixie_made_c_scifi_action_80s,
            "fantasy_adventures_80s" to R.string.nixie_made_c_fantasy_adventures_80s,
            "action_hong_kong_80s" to R.string.nixie_made_c_action_hong_kong_80s,
            "action_thrillers_80s" to R.string.nixie_made_c_action_thrillers_80s,
            "action_comedies_80s" to R.string.nixie_made_c_action_comedies_80s,
            "war_comedies" to R.string.nixie_made_c_war_comedies,
            "westerns_50s" to R.string.nixie_made_c_westerns_50s,
            "spaghetti_westerns" to R.string.nixie_made_c_spaghetti_westerns,
            "romcoms_80s" to R.string.nixie_made_c_romcoms_80s,
            "comedies_uk_60s" to R.string.nixie_made_c_comedies_uk_60s,
            "comedies_france_70s" to R.string.nixie_made_c_comedies_france_70s,
            "romantic_dramas_40s" to R.string.nixie_made_c_romantic_dramas_40s,
            "historical_romances" to R.string.nixie_made_c_historical_romances,
            "docs_true_crime" to R.string.nixie_made_c_docs_true_crime,
            "docs_history" to R.string.nixie_made_c_docs_history,
            "animated_grown_ups" to R.string.nixie_made_c_animated_grown_ups,
            "disney_animation_90s" to R.string.nixie_made_c_disney_animation_90s,
            "anime_scifi" to R.string.nixie_made_c_anime_scifi,
            "anime_fantasy" to R.string.nixie_made_c_anime_fantasy,
            "tv_sitcoms_80s" to R.string.nixie_made_c_tv_sitcoms_80s,
            "tv_sitcoms_90s" to R.string.nixie_made_c_tv_sitcoms_90s,
            "tv_hbo_dramas_10s" to R.string.nixie_made_c_tv_hbo_dramas_10s,
            "tv_amc_dramas" to R.string.nixie_made_c_tv_amc_dramas,
            "tv_fx_dramas" to R.string.nixie_made_c_tv_fx_dramas,
            "tv_apple_dramas" to R.string.nixie_made_c_tv_apple_dramas,
            "tv_netflix_crime" to R.string.nixie_made_c_tv_netflix_crime,
            "tv_bbc_crime" to R.string.nixie_made_c_tv_bbc_crime,
            "tv_korean_dramas" to R.string.nixie_made_c_tv_korean_dramas,
            "tv_anime_mystery" to R.string.nixie_made_c_tv_anime_mystery,
            "tv_anime_horror_10s" to R.string.nixie_made_c_tv_anime_horror_10s,
            "tv_anime_sports" to R.string.nixie_made_c_tv_anime_sports,
            "tv_adult_swim" to R.string.nixie_made_c_tv_adult_swim,
            "tv_cartoons_80s" to R.string.nixie_made_c_tv_cartoons_80s,
            "tv_apple_scifi" to R.string.nixie_made_c_tv_apple_scifi,
            "tv_hbo_fantasy" to R.string.nixie_made_c_tv_hbo_fantasy,
            "tv_supernatural_horror" to R.string.nixie_made_c_tv_supernatural_horror,
            "tv_hbo_mini" to R.string.nixie_made_c_tv_hbo_mini,
            "tv_netflix_true_crime" to R.string.nixie_made_c_tv_netflix_true_crime,
        )
    }
}
