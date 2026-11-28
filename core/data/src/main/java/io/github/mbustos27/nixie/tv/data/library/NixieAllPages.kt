// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.library

import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemDtoQueryResult

/**
 * Nixie (TV 1.0.2, Silo): every row of a list that has no page of its own on screen (a collection's members, a person's
 * credits, all collections). Jellyfin answers a request without a limit with everything; Silo answers 24 rows
 * (its default page) and never more than 1,000, and says how many there are. So the list is read page by page until
 * what came reaches the count the server gave, whatever size the server made each page.
 */
object NixieAllPages {
    /** Rows asked per request: under Silo's cap of 1,000, so a page is never cut short. */
    const val PAGE = 500

    /** The most rows read, so a wrong count cannot keep the loop going. */
    const val MOST = 5000

    suspend fun read(ask: suspend (start: Int, limit: Int) -> BaseItemDtoQueryResult): List<BaseItemDto> {
        val rows = ArrayList<BaseItemDto>()
        while (rows.size < MOST) {
            val page = ask(rows.size, PAGE)
            rows += page.items
            if (page.items.isEmpty() || rows.size >= page.totalRecordCount) break
        }
        return rows
    }
}
