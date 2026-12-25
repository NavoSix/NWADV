package com.northwoodsadv.ride.group

import com.northwoodsadv.ride.geo.Polyline
import com.northwoodsadv.ride.physics.RidingStyle
import com.northwoodsadv.ride.world.Landmark

/** A place the leader pulls over at: where along the route, what it is, and for how long (s). */
class RideStop(val along: Double, val name: String, val kind: String, val seconds: Double)

/**
 * Where a computer leader stops on the way round: at the sights and places beside the route,
 * more of them the calmer the pace. Leisurely stops at most things worth a look, a few miles
 * apart at least; Spirited only at the best views, a dozen miles or more apart; Quick only at a
 * scenic view, and only after a long stretch in the saddle. Fixed for a route, pace and seed.
 */
object RideStops {
    private class Rule(val chance: Map<String, Double>, val minGap: Double, val firstAfter: Double, val seconds: Double)

    private val RULES = mapOf(
        RidingStyle.LEISURELY to Rule(
            mapOf("Scenic view" to 0.9, "Summit" to 0.8, "Waterfall" to 0.85, "Town" to 0.6, "Village" to 0.5, "Attraction" to 0.6, "Boulder" to 0.4),
            minGap = 4_000.0, firstAfter = 1_500.0, seconds = 75.0),
        RidingStyle.SPIRITED to Rule(
            mapOf("Scenic view" to 0.6, "Summit" to 0.45, "Waterfall" to 0.3),
            minGap = 20_000.0, firstAfter = 8_000.0, seconds = 50.0),
        RidingStyle.QUICK to Rule(
            mapOf("Scenic view" to 0.7),
            minGap = 60_000.0, firstAfter = 60_000.0, seconds = 35.0),
    )

    /** Furthest a landmark can be from the route (m) and still be stopped at. */
    const val REACH = 220.0
    /** No stop this close to the end of the route (m): they're nearly done. */
    const val END_ROOM = 1_000.0

    /**
     * The stops along [route] for a group riding at [style]. [ok] says whether a spot is fine to
     * pull over at (not in a hero section, say).
     */
    fun plan(route: Polyline, landmarks: List<Landmark>, style: RidingStyle, seed: Long, ok: (Double) -> Boolean = { true }): List<RideStop> {
        val rule = RULES[style] ?: return emptyList()
        val rnd = java.util.Random(seed * 31 + style.ordinal)
        val q = DoubleArray(2)
        val near = landmarks.mapNotNull { l ->
            route.project(l.x, l.y, 0.0, Double.MAX_VALUE, q)
            if (q[1] <= REACH) l to q[0] else null
        }.sortedBy { it.second }
        val out = ArrayList<RideStop>()
        var last = 0.0
        for ((l, s) in near) {
            val chance = rule.chance[l.kind] ?: continue
            val roll = rnd.nextDouble() // drawn for every candidate so one choice doesn't reshuffle the rest
            if (s < rule.firstAfter || s - last < rule.minGap || s > route.length - END_ROOM) continue
            if (roll >= chance || !ok(s)) continue
            out += RideStop(s, l.name, l.kind, rule.seconds)
            last = s
        }
        return out
    }
}
