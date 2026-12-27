package io.github.mbustos27.nixie.tv.data

/**
 * Nixie for TV 1.5 (the For you port, slice 2): what the viewer watched, as evidence a pool of titles is weighted by.
 * A port of desktop's `Taste` (FluentFin.Core.SmartCollections). The rules and the numbers must stay the same on both
 * apps: `testing/golden/taste-cases.json` is made by desktop's C# code, and `NixieTasteGoldenTest` checks this file
 * against it. Change a rule here only together with desktop, and make the cases again.
 *
 * Home doesn't use it yet: weighing the For you rows by it needs every title the profile watched, and the TV reads no
 * whole library for that (SiloForYou). Kept on this TV, counts only in the log, never sent anywhere.
 */
class NixieTaste private constructor(private val weights: Map<String, Double>, private val totals: Map<Kind, Double>) {
    enum class Kind { Movie, Series }

    /** One title as the evidence reads it: its id, its kind, and what the viewer did with it. */
    data class Title(
        val id: String,
        val kind: Kind,
        val played: Boolean = false,
        val favorite: Boolean = false,
        val playCount: Int = 0,
        /** A film started and not finished: it has a last-played time. */
        val startedWithoutFinish: Boolean = false,
        /** The most episodes played of any copy of a show. */
        val episodesPlayed: Int = 0,
    )

    /** The evidence's whole weight. */
    val total: Double = weights.values.sum()

    /** Whether there is any evidence. */
    val any: Boolean get() = total > 0

    /** The evidence's weight of one kind. */
    fun totalOf(kind: Kind): Double = totals[kind] ?: 0.0

    /** A title's weight; 0 for one not watched. */
    fun weightOf(id: String): Double = weights[id] ?: 0.0

    /** The lift of the titles [pool] among [titlesOfKind] titles of [kind] (null: of every kind). */
    fun liftOf(
        pool: Iterable<String>,
        kind: Kind?,
        titlesOfKind: Int,
    ): Double {
        var size = 0
        var hits = 0.0
        for (id in pool) {
            size++
            hits += weightOf(id)
        }
        return if (titlesOfKind <= 0 || size == 0) {
            1.0
        } else {
            lift(hits, if (kind != null) totalOf(kind) else total, size / titlesOfKind.toDouble())
        }
    }

    companion object {
        /** The weight both sides of the lift start from: a few titles' worth. */
        const val PRIOR = 2.0

        /** A film started and not finished. */
        const val STARTED = 0.25

        /** A show's weight at most. */
        const val SHOW_MOST = 3.0

        /** A show's weight grows by 1 for each this many episodes played. */
        const val EPISODES_PER_STEP = 10.0

        /** No evidence: every lift is 1. */
        val None = NixieTaste(emptyMap(), emptyMap())

        /** The evidence of [titles]. Copies of one title are already one entry here. */
        fun of(titles: List<Title>): NixieTaste {
            val weights = LinkedHashMap<String, Double>()
            val totals = HashMap<Kind, Double>()
            for (title in titles) {
                if (weights.containsKey(title.id)) continue
                val weight = if (title.kind == Kind.Series) showWeight(title) else filmWeight(title)
                if (weight > 0) {
                    weights[title.id] = weight
                    totals[title.kind] = (totals[title.kind] ?: 0.0) + weight
                }
            }
            return NixieTaste(weights, totals)
        }

        private fun filmWeight(film: Title): Double = when {
            film.played || film.favorite -> 1.0
            film.playCount > 0 || film.startedWithoutFinish -> STARTED
            else -> 0.0
        }

        private fun showWeight(show: Title): Double {
            val weight = when {
                show.episodesPlayed > 0 -> minOf(SHOW_MOST, 1 + (show.episodesPlayed / EPISODES_PER_STEP))
                show.played -> SHOW_MOST
                else -> 0.0
            }
            return if (show.favorite) maxOf(1.0, weight) else weight
        }

        /**
         * `(hits + β) / (evidence·p + β)`: above 1 when the viewer watched more of a pool than the library's mix would
         * give, 1 with no evidence, never negative. [share] is the pool's share of the library, 0 to 1; 0 or less, or
         * not a number, is no lift (1).
         */
        fun lift(
            hits: Double,
            evidence: Double,
            share: Double,
        ): Double {
            if (share.isNaN() || share <= 0) return 1.0
            val p = minOf(share, 1.0)
            return (maxOf(0.0, hits) + PRIOR) / ((maxOf(0.0, evidence) * p) + PRIOR)
        }
    }
}
