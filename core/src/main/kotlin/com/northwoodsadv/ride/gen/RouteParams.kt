package com.northwoodsadv.ride.gen

import java.util.Locale

/**
 * Everything that decides a generated route: the [seed] and the slider settings. The same
 * parameters always give the same route, so a route can be shared as its seed and settings.
 *
 * Shares are of the route's length: [pavement] and [classVI], with gravel making up the rest
 * (if the two add up to more than all of it, they're scaled down). The 0..1 sliders: [hills]
 * (grades and relief), [twists] (how bendy), [water] (brooks, fords, bridges and ponds),
 * [heroes] (how many hero sections the Class VI roads get), [villages] (houses, farms, side
 * roads and landmarks). A [loop] comes back round to where it set out from.
 */
data class RouteParams(
    val seed: Long,
    val miles: Double = 10.0,
    val pavement: Double = 0.35,
    val classVI: Double = 0.30,
    val hills: Double = 0.5,
    val twists: Double = 0.5,
    val water: Double = 0.5,
    val heroes: Double = 0.5,
    val villages: Double = 0.5,
    /** Ends where it began instead of somewhere else. */
    val loop: Boolean = false,
    /** A named preset rather than the rider's own settings (doesn't count as "your own route"). */
    val preset: String? = null,
) {
    val meters get() = miles * MILE

    /** Shares of the route actually used: pavement, gravel, Class VI (adding up to 1). */
    val shares: DoubleArray get() {
        var p = pavement.coerceIn(0.0, 1.0); var c = classVI.coerceIn(0.0, 1.0)
        if (p + c > 1) { val k = 1 / (p + c); p *= k; c *= k }
        return doubleArrayOf(p, 1 - p - c, c)
    }

    /** "Northwoods Sampler", or "Route 48213" for the rider's own. */
    val title get() = preset ?: "Route $seed"

    /** A short summary: "12 mi loop, 30% Class VI". */
    fun summary(imperial: Boolean): String {
        val len = if (imperial) "%.0f mi".format(Locale.US, miles) else "%.0f km".format(Locale.US, meters / 1000)
        return "$len${if (loop) " loop" else ""}, ${(shares[2] * 100).toInt()}% Class VI"
    }

    /** Where rides on this route are saved, and what makes a saved ride still match it. */
    val saveKey get() = preset?.let { "preset-" + it.replace(Regex("[^A-Za-z0-9]"), "_") } ?: "gen-$seed-${identity.toUInt()}"

    /**
     * A number that changes whenever the settings do, or the generator lays routes out
     * differently ([GENERATOR]): a saved ride only carries on if this still matches, so it never
     * resumes somewhere that's no longer on the route.
     */
    val identity: Int get() = "$GENERATOR;${encode()}".hashCode()

    /** One line of text for the preferences; [decode] reads it back. */
    fun encode() = String.format(Locale.US, "2;%d;%.2f;%.3f;%.3f;%.3f;%.3f;%.3f;%.3f;%.3f;%d;%s",
        seed, miles, pavement, classVI, hills, twists, water, heroes, villages, if (loop) 1 else 0, preset ?: "")

    companion object {
        const val MILE = 1609.344
        const val MIN_MILES = 2.0
        const val MAX_MILES = 500.0
        /** Bumped when the same settings would make a different route (rides saved before then start afresh). */
        const val GENERATOR = 3

        /**
         * The ride that comes with the game: five miles over every kind of road, from a village
         * on the highway through gravel to a rough Class VI road with a hero section and a ford.
         */
        val SAMPLER = RouteParams(
            seed = 1904, miles = 5.0, pavement = 0.34, classVI = 0.38, hills = 0.55, twists = 0.6,
            water = 0.8, heroes = 1.0, villages = 0.7, preset = "Northwoods Sampler",
        )

        fun decode(s: String?): RouteParams? {
            val f = s?.split(";") ?: return null
            // Version 1 (before loops) had no loop field.
            val v2 = f.size == 12 && f[0] == "2"
            if (!v2 && (f.size != 11 || f[0] != "1")) return null
            return try {
                RouteParams(f[1].toLong(), f[2].toDouble(), f[3].toDouble(), f[4].toDouble(), f[5].toDouble(), f[6].toDouble(),
                    f[7].toDouble(), f[8].toDouble(), f[9].toDouble(), loop = v2 && f[10] == "1", preset = f.last().ifEmpty { null })
            } catch (_: NumberFormatException) { null }
        }

        /** A fresh random seed: five digits, easy to read out to a friend. */
        fun randomSeed(): Long = 10_000L + (Math.random() * 90_000).toLong()
    }
}
