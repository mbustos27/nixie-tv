// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.search

import android.app.SearchManager
import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.glacier_jellyfin.androidtv.navigation.HomeRoute
import io.github.glacier_jellyfin.androidtv.navigation.LiveTvPlayerRoute
import io.github.glacier_jellyfin.androidtv.navigation.PlayerRoute
import io.github.glacier_jellyfin.androidtv.navigation.SearchRoute
import io.github.glacier_jellyfin.androidtv.navigation.TrailerRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.getAndUpdate

/**
 * TV 1.2 (F6, "Nixie browsing with fewer clicks"): Nixie's search, asked for from outside its pages. The TV's search
 * intents (Android's `SEARCH` and Google's `SEARCH_ACTION`, declared on MainActivity with `res/xml/searchable.xml`) and
 * the remote's search key (MainActivity.onSearchRequested; on a TV Android calls the assistant for an app that has no
 * search) open the search page above Home, with the words the intent carries. Before a profile is open (setup, Who's
 * watching, a PIN) the search waits, and opens once Home does. Never logged: the words (DESIGN-RULES 10), their length
 * only.
 */
class SearchLaunches {
    private val _pending = MutableStateFlow<String?>(null)

    /** The search waiting for the page: its words ("" opens the page with none); null when none waits. */
    val pending: StateFlow<String?> = _pending.asStateFlow()

    /**
     * Whether the search key opens the page: a profile is open (Home is on the back stack) and the page shown is not a
     * player (a film, a trailer, Live TV: the page would end what plays) nor the search page itself (the TV's own
     * search key, such as its voice search, stays the TV's there).
     */
    @Volatile
    var ready: Boolean = false
        internal set

    /** Opens the search page with [query] as soon as a profile is open. */
    fun ask(query: String) {
        _pending.value = query
    }

    /**
     * The remote's search key: the search page when a profile is open (true), else nothing, so Android does what it
     * does for an app without search (false: the assistant, on a TV).
     */
    fun keyPressed(): Boolean {
        if (!ready) return false
        ask("")
        return true
    }

    /** The waiting search, taken: it is gone afterwards. */
    fun take(): String? = _pending.getAndUpdate { null }

    /**
     * TV 1.2 (the review): the app's navigation left (its activity closed, or the hook left the screen): the key is the
     * TV's until it is back, and when the activity [finished] a search that waits goes with it.
     */
    fun left(finished: Boolean) {
        ready = false
        if (finished) take()
    }

    companion object {
        /** The app's own (MainActivity's intents and key, and the hook beside its navigation). */
        val app = SearchLaunches()
    }
}

/** TV 1.2 (F6): what the TV's search intents carry. */
object NixieSearchIntent {
    /** Google's search in an app (the assistant's "search for … in Nixie"). */
    const val GMS_SEARCH_ACTION = "com.google.android.gms.actions.SEARCH_ACTION"

    /** The most characters taken from outside: the search field's words, not a page of text. */
    const val MOST = 100

    /**
     * The words [intent] searches for (cleaned, "" for none), or null when it is not a search intent, or when Recents
     * handed back the intent the app was first opened with (an old search, not a new one).
     */
    fun queryOf(intent: Intent?): String? {
        val action = intent?.action ?: return null
        if (action != Intent.ACTION_SEARCH && action != GMS_SEARCH_ACTION) return null
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        return clean(runCatching { intent.getStringExtra(SearchManager.QUERY) }.getOrNull())
    }

    /**
     * Any app can send these intents: control characters and runs of spaces become one space, at most [MOST]
     * characters are kept, and a broken surrogate at the cut goes.
     */
    fun clean(text: String?): String {
        val words = text.orEmpty()
            .map { if (it.isISOControl() || it.isWhitespace()) ' ' else it }
            .joinToString("")
            .split(' ')
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        val cut = words.take(MOST)
        return (if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut.dropLast(1) else cut).trim()
    }
}

/**
 * TV 1.2 (F6): beside the app's navigation (MainActivity): a search asked for from outside opens the search page above
 * Home, the pages between them closed, once Home is on the back stack; Back from it goes to Home as it was. The search
 * key opens it from any page but a player and the search page itself ([SearchLaunches.ready]).
 */
@Composable
fun NixieSearchLaunch(navController: NavHostController, launches: SearchLaunches = SearchLaunches.app) {
    val activity = LocalActivity.current
    DisposableEffect(launches) {
        onDispose { launches.left(finished = activity?.isFinishing != false) }
    }
    LaunchedEffect(navController, launches) {
        combine(launches.pending, navController.currentBackStackEntryFlow) { pending, entry -> pending to entry }
            .collect { (pending, entry) ->
                // Home itself, or below the page shown (a Home that just opened may not be found as an entry yet)
                val home = entry.destination.hasRoute<HomeRoute>() ||
                    runCatching { navController.getBackStackEntry<HomeRoute>() }.isSuccess
                launches.ready = home && !entry.destination.keepsSearchKey()
                if (pending == null || !home) return@collect
                val query = launches.take() ?: return@collect
                if (query.isEmpty() && entry.destination.hasRoute<SearchRoute>()) return@collect
                Log.i(TAG, "Search opened from outside the app (${query.length} characters)")
                navController.navigate(SearchRoute(query = query.ifEmpty { null })) { popUpTo<HomeRoute>() }
            }
    }
}

// TV 1.2 (the review): pages where the remote's search key stays the TV's: the players (opening the search page there
// would end what plays) and the search page itself
private fun NavDestination.keepsSearchKey(): Boolean =
    hasRoute<PlayerRoute>() || hasRoute<TrailerRoute>() || hasRoute<LiveTvPlayerRoute>() || hasRoute<SearchRoute>()

private const val TAG = "Search"
