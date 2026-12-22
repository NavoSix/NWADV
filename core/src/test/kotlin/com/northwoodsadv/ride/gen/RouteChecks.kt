package com.northwoodsadv.ride.gen

import com.northwoodsadv.ride.geo.Polyline
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

/** Shape checks on generated routes, shared by the tests and the scans. */
object RouteChecks {
    /**
     * Somewhere the route comes within 25 m of itself other than at a crossroads it planned
     * (or a loop's two ends): "a m and b m" along it, or null.
     */
    fun strayContact(plan: RoutePlan): String? {
        val r = plan.route
        val loop = plan.params.loop
        val grid = HashMap<Long, MutableList<Int>>()
        fun k(cx: Long, cy: Long) = (cx shl 32) or (cy and 0xffffffffL)
        for (i in 0 until r.size step 2) grid.getOrPut(k(Math.floorDiv(r.xs[i].toLong(), 30L), Math.floorDiv(r.ys[i].toLong(), 30L))) { ArrayList() } += i
        fun atCrossing(a: Double, b: Double) = plan.crossings.any { (p, q) -> abs(p - a) < 90 && abs(q - b) < 90 }
        for (i in 0 until r.size step 2) {
            val cx = Math.floorDiv(r.xs[i].toLong(), 30L); val cy = Math.floorDiv(r.ys[i].toLong(), 30L)
            for (a in -1..1) for (b in -1..1) for (j in grid[k(cx + a, cy + b)] ?: continue) {
                if (r.cum[j] - r.cum[i] < 400) continue
                if (loop && r.cum[i] < 600 && r.length - r.cum[j] < 600) continue
                if (hypot(r.xs[i] - r.xs[j], r.ys[i] - r.ys[j]) < 25 && !atCrossing(r.cum[i], r.cum[j])) return "%.0f m and %.0f m".format(r.cum[i], r.cum[j])
            }
        }
        return null
    }

    /** At each planned crossing: how far apart the two passes are (m) and the angle between them (degrees). */
    fun crossingGeometry(plan: RoutePlan): List<Pair<Double, Double>> {
        val r = plan.route
        val p = DoubleArray(3); val q = DoubleArray(3)
        return plan.crossings.map { (a, b) ->
            r.pointAt(a, p); r.pointAt(b, q)
            val gap = hypot(p[0] - q[0], p[1] - q[1])
            var d = abs(p[2] - q[2]) % (2 * PI); if (d > PI) d = 2 * PI - d
            if (d > PI / 2) d = PI - d
            gap to Math.toDegrees(d)
        }
    }

    /** How round a loop is: 4 pi area / perimeter squared (1 for a circle). */
    fun roundness(r: Polyline): Double {
        var area = 0.0
        for (i in 0 until r.size) { val j = (i + 1) % r.size; area += r.xs[i] * r.ys[j] - r.xs[j] * r.ys[i] }
        return 4 * PI * abs(area / 2) / (r.length * r.length)
    }

}
