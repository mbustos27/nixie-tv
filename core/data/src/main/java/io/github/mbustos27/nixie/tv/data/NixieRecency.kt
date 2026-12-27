// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data

import java.time.LocalDate
import java.time.Month
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.pow

/**
 * Nixie for TV 1.5: newer titles rank a little higher, and old ones don't fill a row. A port of desktop's `Recency`
 * (FluentFin.Core.SmartCollections) and of the line of `QualityScore.Ranking` that applies it. The rules and the numbers
 * must stay the same on both apps: `testing/golden/recency-cases.json` is made by desktop's C# code, and
 * `NixieRecencyGoldenTest` checks this file against it.
 */
object NixieRecency {
    const val HALF_LIFE_YEARS = 8.0
    const val FLOOR = 0.8
    const val OLD_YEARS = 25
    const val OLD_SHARE = 0.3

    private const val DAYS_A_YEAR = 365.25
    private const val PERCENT = 100
    private const val ISO_DAY = 10
    private const val LAST_YEAR = 9999

    private val classics = Regex("""\bclassics?\b|\b(19\d0|[2-9]0)['’]?s\b""", RegexOption.IGNORE_CASE)

    /**
     * What a score's part above the mean is multiplied by: 1 for a title of today, one with no date (missing data isn't
     * a decision) or not out yet; never under [FLOOR].
     */
    fun weight(released: LocalDate?, today: LocalDate): Double {
        if (released == null) return 1.0
        val age = max(0L, ChronoUnit.DAYS.between(released, today)) / DAYS_A_YEAR
        return FLOOR + (1 - FLOOR) * 2.0.pow(-age / HALF_LIFE_YEARS)
    }

    /** A title's release day: its [date] ("2026-10-02"), else 1 July of its [year] (desktop); null for neither. */
    fun releaseOf(date: String?, year: Int?): LocalDate? =
        date?.take(ISO_DAY)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: year?.takeIf { it in 1..LAST_YEAR }?.let { LocalDate.of(it, Month.JULY, 1) }

    /** A title released this many months before the day, or dated up to as many after it, is new (desktop 1.9). */
    const val NEW_MONTHS = 12L

    fun isNew(released: LocalDate?, today: LocalDate): Boolean =
        released != null && released > today.minusMonths(NEW_MONTHS) && released <= today.plusMonths(NEW_MONTHS)

    /**
     * What a list is ordered by: [score], with what it has above its kind's [mean] weighed by its age. A new title gets
     * no lift from its age (its rating is from few voters): it is weighed at [FLOOR].
     */
    fun ranking(
        score: Double,
        mean: Double,
        released: LocalDate?,
        today: LocalDate,
    ): Double {
        if (score <= mean) return score
        val weight = if (isNew(released, today)) FLOOR else weight(released, today)
        return mean + (score - mean) * weight
    }

    /** Whether a title is more than [OLD_YEARS] years old. */
    fun isOld(released: LocalDate?, today: LocalDate): Boolean =
        released != null && today.year > OLD_YEARS && released < today.minusYears(OLD_YEARS.toLong())

    /**
     * The same titles, old and newer each in their own order, with the old ones past the cap moved later: of the first n,
     * at most ⌈30 %·n⌉ are old while newer ones are left. Nothing is left out.
     */
    fun <T> capOld(titles: List<T>, isOld: (T) -> Boolean): List<T> {
        val old = ArrayDeque<IndexedValue<T>>()
        val recent = ArrayDeque<IndexedValue<T>>()
        titles.withIndex().forEach { (if (isOld(it.value)) old else recent).addLast(it) }
        val made = ArrayList<T>(titles.size)
        var olds = 0
        while (old.isNotEmpty() || recent.isNotEmpty()) {
            // (olds + 1) within ⌈share·n⌉, in whole numbers (0.3·10 isn't 3 as a double)
            val allowed = ((made.size + 1) * (OLD_SHARE * PERCENT).toInt() + PERCENT - 1) / PERCENT
            val takeOld = old.isNotEmpty() &&
                (recent.isEmpty() || (olds < allowed && old.first().index < recent.first().index))
            made += if (takeOld) old.removeFirst().value else recent.removeFirst().value
            if (takeOld) olds++
        }
        return made
    }

    /** Whether a row says it is of old titles (classics, a decade): the cap leaves it alone. */
    fun isClassicsRow(title: String): Boolean = classics.containsMatchIn(title)
}
