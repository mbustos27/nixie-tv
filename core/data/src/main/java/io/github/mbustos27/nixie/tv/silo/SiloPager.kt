// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import java.net.URLEncoder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/**
 * What one read of a [SiloPager] brought: the items, the catalog's total when known, whether the list ended, and how many
 * of Silo's places it went through ([count]: the items and the cards left out).
 */
data class SiloRange<T>(
    val items: List<T>,
    val total: Int?,
    val totalExact: Boolean,
    val end: Boolean,
    val count: Int = items.size,
)

/**
 * TV 1.1 (A): offset ranges served from Silo's cursor pages (`GET /api/v2/catalog`), a port of desktop Nixie 1.11's
 * `SiloPager` (fluentfin-mpv `ui\FluentFin.Core\Services\SiloPager.cs`) with its review's fixes. Silo pages by cursor
 * only, and a cursor is signed over the whole query, its `limit` too (not `cursor`, `seek` or `skip_total`), so a pager
 * reads one [query] in pages of one [size] ([SCREEN_PAGE] for a grid, [BULK_PAGE] for bulk reads):
 * - **In order:** each page's `next_cursor` is kept under the offset it starts at, so the next range goes on from there.
 * - **A jump** (an offset no cursor starts at) sends the query's `window_cursor` back as `cursor=` with `seek=` the offset
 *   (Silo has no `window_cursor` parameter: a 422), or `seek=` alone before any window is known.
 * - **`invalid_cursor`** (a cursor of another query, or one the server no longer takes): every cursor is forgotten and
 *   the page asked again by `seek`, once a read; a second one fails the read.
 * - **The total** is the catalog's `total` (exact or Silo's estimate, [totalExact]), asked with the first page that wants
 *   it (later pages send `skip_total=true`); reaching the end makes it exact.
 * - **Three minutes at most** ([KEPT_FOR_MS]): the window carries Silo's insertion fence, so past that the cursors, the
 *   window and the total are dropped and the next page is sought afresh. A read from a list's start drops the query's
 *   pagers anyway (the owner's rule, [SiloLibrary]).
 * - The rest of a page a range didn't need is kept a minute ([REST_KEPT_MS]), so the next range from there asks nothing.
 * - A page that begins with the last page's first title again, somewhere else (a server that ignored the cursor), ends
 *   the read: never a loop.
 * One read at a time. Never logs a cursor. A failure (a long Retry-After included: [SiloClient] fails it at once) is
 * thrown to the caller as it came.
 */
class SiloPager(
    private val get: suspend (String) -> JsonElement,
    /** The query, its path and filters, without `limit`, `cursor`, `seek` or `skip_total`. */
    val query: String,
    size: Int,
    /** Milliseconds of a clock that only goes forward; tests set their own. */
    private val now: () -> Long = { System.nanoTime() / NANOS_PER_MS },
) {
    /** The page's titles. TV 1.5.5: halved (to [LEAST_PAGE]) by Silo's second pause in a row, as desktop's pages. */
    var size: Int = size.coerceIn(1, BULK_PAGE)
        private set

    private var pauses = 0

    /** The catalog's total for the query, when an answer said it; null before. */
    var total: Int? = null
        private set

    /** Whether [total] is exact (else Silo's estimate). */
    var totalExact: Boolean = false
        private set

    /** The requests made (every try). */
    var requests: Int = 0
        private set

    /** How many reads started over after `invalid_cursor`. */
    var restarts: Int = 0
        private set

    private val gate = Mutex()
    private val cursorAt = HashMap<Int, String>()
    private var window: String? = null
    private var windowAt = 0L

    // the rest of the last page: its items from [Rest.offset] on, and whether more followed it
    private class Rest(
        val offset: Int,
        val items: List<JsonElement>,
        val hasMore: Boolean,
        val at: Long,
    )

    private var rest: Rest? = null

    // the last page's first title and where it began
    private var lastFirst: Pair<String, Int>? = null

    /**
     * The items from [start], at most [count], each through [map] (a null is left out but counted: offsets are the
     * server's). [withTotal] asks the catalog's total with the first page that has none yet.
     */
    // desktop's read, rule for rule
    @Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth", "LoopWithTooManyJumpStatements")
    suspend fun <T : Any> read(
        start: Int,
        count: Int,
        withTotal: Boolean,
        map: (JsonElement) -> T?,
    ): SiloRange<T> = gate.withLock {
        val items = ArrayList<T>(count.coerceIn(0, MOST_AT_ONCE))
        var offset = start.coerceAtLeast(0)
        var taken = 0
        var restarted = false
        var end = false
        while (taken < count && !end) {
            val kept = restAt(offset)
            if (kept != null) {
                // this read goes on inside the last page: its rest first, then the page its cursor starts
                val used = take(kept.items, offset - kept.offset, count - taken, map, items)
                taken += used
                offset += used
                if (offset >= kept.offset + kept.items.size) {
                    rest = null
                    end = !kept.hasMore
                }
                continue
            }
            val root = try {
                pageAt(offset, withTotal && total == null)
            } catch (e: SiloError) {
                if (e.failure == SiloFailure.Busy) paused()
                if (e.code != INVALID_CURSOR || restarted) throw e
                restarted = true
                restarts++
                forget()
                continue
            }
            pauses = 0
            val page = (root["items"] as? JsonArray)?.toList().orEmpty()
            val paging = root["page"] as? JsonObject
            val next = paging?.text("next_cursor")?.takeIf { it.isNotEmpty() }
            val hasMore = (paging?.get("has_more") as? JsonPrimitive)?.booleanOrNull == true

            // a server that ignores the cursor answers its first page again: the read ends there, never a loop
            val first = (page.firstOrNull() as? JsonObject)?.text("content_id")
            if (first != null && cursorIgnored(first, offset)) {
                cursorAt.clear()
                end = true
                continue
            }
            if (first != null) lastFirst = first to offset
            if (hasMore && next != null && page.isNotEmpty()) keepCursor(offset + page.size, next)
            if (!hasMore && page.isNotEmpty()) {
                total = offset + page.size // the end: exact
                totalExact = true
            }
            val used = take(page, 0, count - taken, map, items)
            rest = if (used < page.size) Rest(offset + used, page.drop(used), hasMore, now()) else null
            taken += used
            offset += used
            end = page.isEmpty() || (!hasMore && used >= page.size)
        }
        SiloRange(items, total, totalExact, end, taken)
    }

    // a cursor is signed over its page's size: with another one the next page is sought
    private fun paused() {
        if (++pauses < 2 || size <= LEAST_PAGE) return
        size = maxOf(LEAST_PAGE, size / 2)
        forget()
    }

    // page[from..], at most [want] of them, mapped (a null is left out but counted); how many were used
    private fun <T : Any> take(
        page: List<JsonElement>,
        from: Int,
        want: Int,
        map: (JsonElement) -> T?,
        into: MutableList<T>,
    ): Int {
        var used = 0
        var i = from
        while (i < page.size && used < want) {
            map(page[i])?.let(into::add)
            i++
            used++
        }
        return used
    }

    // the kept rest of the last page when [offset] is in it and it is fresh; a read elsewhere lets it go
    private fun restAt(offset: Int): Rest? {
        val kept = rest ?: return null
        if (now() - kept.at > REST_KEPT_MS || offset < kept.offset || offset >= kept.offset + kept.items.size) {
            rest = null
            return null
        }
        return kept
    }

    private suspend fun pageAt(offset: Int, askTotal: Boolean): JsonObject {
        var withTotal = askTotal
        if (window != null && now() - windowAt > KEPT_FOR_MS) {
            forget() // too old: a new fence, and the total asked again with this page
            total = null
            totalExact = false
            withTotal = true
        }
        var path = param(query, "limit", size.toString())
        if (offset > 0) {
            val cursor = cursorAt[offset]
            if (cursor != null) {
                path = param(path, "cursor", cursor)
            } else {
                // the window goes back as cursor=, never window_cursor= (a 422)
                window?.let { path = param(path, "cursor", it) }
                path = param(path, "seek", offset.toString())
            }
        }
        if (!withTotal) path = param(path, "skip_total", "true")
        requests++
        val root = get(path).obj()
        root.text("window_cursor")?.takeIf { it.isNotEmpty() && window == null }?.let {
            window = it
            windowAt = now()
        }
        // a total only from an answer that counted (skip_total answers 0, not exact); past the end Silo answers 0 too
        val said = (root["total"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
            ?.takeIf { it in 0..Int.MAX_VALUE && (it > 0 || offset == 0) }
        if (withTotal && said != null) {
            total = said.toInt()
            totalExact = (root["total_exact"] as? JsonPrimitive)?.booleanOrNull == true
        }
        return root
    }

    // the page at [offset] begins with the title the last page began with, somewhere else
    private fun cursorIgnored(first: String, offset: Int): Boolean =
        lastFirst?.let { it.first == first && it.second != offset } == true

    private fun keepCursor(offset: Int, cursor: String) {
        if (cursorAt.size >= CURSORS_MOST) cursorAt.clear()
        cursorAt[offset] = cursor
    }

    /** Every cursor and the window are forgotten (after `invalid_cursor`): the next page is sought afresh. */
    fun forget() {
        cursorAt.clear()
        window = null
        rest = null
        lastFirst = null
    }

    companion object {
        /** A screen's page (a grid's; Moonfin reads 100 too). */
        const val SCREEN_PAGE = 100

        /** The least a page is halved to (desktop's MinPageSize). */
        const val LEAST_PAGE = 50

        /** A bulk read's page: the most Silo gives. */
        const val BULK_PAGE = 200

        /** The most cursors one pager keeps (a jump past them seeks). */
        const val CURSORS_MOST = 4096

        /** How long the rest of a page is kept for the next range. */
        const val REST_KEPT_MS = 60_000L

        /** How long the cursors, the window (Silo's insertion fence) and the total are kept (desktop's review). */
        const val KEPT_FOR_MS = 180_000L

        /** Silo's problem for a cursor it does not take. */
        const val INVALID_CURSOR = "invalid_cursor"

        private const val MOST_AT_ONCE = 1000
        private const val NANOS_PER_MS = 1_000_000L

        /** [query] with one more parameter, its value escaped. */
        fun param(
            query: String,
            name: String,
            value: String,
        ): String = query + (if ('?' in query) "&" else "?") + name + "=" + escape(value)

        /** A query value escaped for an address (spaces as %20, never '+'). */
        fun escape(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
