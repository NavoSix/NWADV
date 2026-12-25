package com.northwoodsadv.ride.group

import com.northwoodsadv.ride.geo.Polyline
import com.northwoodsadv.ride.world.Ground
import com.northwoodsadv.ride.world.GroundSample
import com.northwoodsadv.ride.world.Landmark
import com.northwoodsadv.ride.world.Obstacles
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Stopping to take in a sight or a place. Everyone parks in a line on the shoulder nearest it,
 * gets off and stands looking at it. For a photo, they line up their bikes side by side in front
 * of it and stand in a row before them, facing a camera that has the sight behind them.
 *
 * Index 0 is the player, then the computer riders in the order given. Works out only where
 * things go: the ride screen moves and draws everyone.
 */
class Gathering(
    route: Polyline,
    private val ground: Ground,
    val spot: Landmark,
    /** Where each bike is now: x, y, heading (the player's first). */
    starts: List<DoubleArray>,
    /** Each bike's place in the group, front to back (the same order as [starts]). */
    slots: List<Int>,
) {
    class Pose(val x: Double, val y: Double, val yaw: Double)

    val size = starts.size
    /** The thing to look at. */
    val focusX: Double
    val focusY: Double
    /** Parked in a line on the shoulder, and each rider standing by their bike looking at the sight. */
    val parkBikes: List<Pose>
    val parkRiders: List<Pose>
    /** Where the bikes start rolling in from (a rider a long way off arrives from down the road). */
    val startBikes: List<Pose>
    /** The photo: bikes side by side, riders standing in a row in front of them. */
    val photoBikes: List<Pose>
    val photoRiders: List<Pose>
    /** The photographer: x, y, height above the ground there, heading, pitch, field of view. */
    val camera: DoubleArray
    /** Development: how the photographer's spot was chosen. */
    var debug = ""; private set

    private val p = DoubleArray(3)
    private val gs = GroundSample()
    private val tree = Obstacles.Tree()
    /** The bits of scenery round about (signs, lamps and benches too, not only solid things). */
    private val propsNear = ground.scenery.props.filter { hypot(it.x - spot.x, it.y - spot.y) < 160 || hypot(it.x - starts[0][0], it.y - starts[0][1]) < 120 }

    init {
        require(size >= 1 && slots.size == size)
        val bx = starts[0][0]; val by = starts[0][1]
        val d = hypot(spot.x - bx, spot.y - by)
        // What everyone wants to see: out over the valley from an overlook or a summit, the green
        // (or down the main street) in town, otherwise the place itself.
        val far = when (spot.kind) {
            "Scenic view", "Summit" -> if (spot.view.isNaN()) 0.0 else 400.0
            "Town", "Village" -> if (spot.view.isNaN()) 0.0 else 45.0
            else -> 0.0
        }
        if (far > 0) { focusX = spot.x + cos(spot.view) * far; focusY = spot.y + sin(spot.view) * far }
        else if (d > 6) { focusX = spot.x; focusY = spot.y }
        else { focusX = bx + cos(starts[0][2]) * 30; focusY = by + sin(starts[0][2]) * 30 }

        // --- parked on the shoulder --------------------------------------------------------
        val s0 = route.project(bx, by)[0]
        route.pointAt(s0, p)
        val h0 = p[2]
        val lx = -sin(h0); val ly = cos(h0) // left of the route
        val side = if ((focusX - p[0]) * lx + (focusY - p[1]) * ly >= 0) 1 else -1
        ground.sample(p[0], p[1], gs, false)
        val half = ground.roads.getOrNull(gs.road)?.halfWidth ?: 2.0
        val me = slots[0]
        val bikes = ArrayList<Pose>(); val riders = ArrayList<Pose>(); val from = ArrayList<Pose>()
        val taken = ArrayList<DoubleArray>()
        for (i in 0 until size) {
            // In group order along the road, the player's place where they stopped.
            var s = (s0 + (me - slots[i]) * GAP).coerceIn(0.0, route.length)
            var x = 0.0; var y = 0.0; var hd = 0.0
            for (tries in 0 until 16) {
                route.pointAt(s, p)
                hd = p[2]
                x = p[0] - sin(hd) * side * (half + 0.7); y = p[1] + cos(hd) * side * (half + 0.7)
                // Off the tarmac, wherever the road edge really is here (a junction, a wider bit).
                var out = 0
                while (out < 12 && ground.roadClearance(x, y) < 0.4) { x -= sin(hd) * side * 0.25; y += cos(hd) * side * 0.25; out++ }
                // (Not across a side road at a junction, either.)
                if (ground.roadClearance(x, y) >= 0.2 && clear(x, y, 1.1) && taken.none { hypot(it[0] - x, it[1] - y) < GAP * 0.8 }) break
                s = (s - GAP * 0.5 * (tries + 1) * (if (tries % 2 == 0) 1 else -1)).coerceIn(0.0, route.length)
            }
            taken += doubleArrayOf(x, y)
            // Ridden in nose first, angled to the edge, leaning on its stand.
            val yaw = hd + side * 0.55
            bikes += Pose(x, y, yaw)
            // Off on the side away from the road, looking at the sight.
            val rx = x - sin(hd) * side * 1.0 + cos(hd) * 0.6; val ry = y + cos(hd) * side * 1.0 + sin(hd) * 0.6
            riders += Pose(rx, ry, atan2(focusY - ry, focusX - rx))
            val st = starts[i]
            from += if (hypot(st[0] - x, st[1] - y) < ARRIVE) Pose(st[0], st[1], st[2])
            else { route.pointAt((s - ARRIVE).coerceAtLeast(0.0), p); Pose(p[0], p[1], p[2]) }
        }
        parkBikes = bikes; parkRiders = riders; startBikes = from

        // --- the photo -----------------------------------------------------------------------
        val dir0: Double; val cx0: Double; val cy0: Double
        when (spot.kind) {
            "Scenic view" -> { dir0 = view(bx, by); cx0 = spot.x + cos(dir0) * 1.0; cy0 = spot.y + sin(dir0) * 1.0 }
            "Summit" -> { dir0 = view(bx, by); cx0 = spot.x + cos(dir0) * 24.0; cy0 = spot.y + sin(dir0) * 24.0 }
            "Waterfall" -> {
                dir0 = atan2(spot.y - by, spot.x - bx)
                val back = (d - 6).coerceIn(4.0, 16.0)
                cx0 = spot.x - cos(dir0) * back; cy0 = spot.y - sin(dir0) * back
            }
            "Town", "Village" -> { dir0 = view(bx, by); cx0 = spot.x + cos(dir0) * (half + 9); cy0 = spot.y + sin(dir0) * (half + 9) }
            else -> { dir0 = atan2(focusY - by, focusX - bx); cx0 = bx + cos(dir0) * 6; cy0 = by + sin(dir0) * 6 }
        }
        // Not in the road: off to the side where everyone parked, facing a little back across it.
        var cx = cx0; var cy = cy0
        var cdir = dir0
        if (ground.roadClearance(cx, cy) < 2.5) {
            val hit = DoubleArray(2)
            if (ground.nearestRoad(cx, cy, 30.0, hit)) {
                val nx = -sin(hit[1]); val ny = cos(hit[1])
                val sgn = if ((bikes[0].x - cx) * nx + (bikes[0].y - cy) * ny >= 0) 1 else -1
                var k = 0
                while (k < 14 && ground.roadClearance(cx, cy) < 3.5 + size * 0.6) { cx += nx * sgn; cy += ny * sgn; k++ }
                cdir = lerpAngle(dir0, atan2(-ny * sgn, -nx * sgn), 0.45)
            }
        }
        val dir = cdir
        val ax = -sin(dir); val ay = cos(dir) // along the row
        val order = (0 until size).sortedBy { slots[it] }
        val row = DoubleArray(size)
        for ((k, i) in order.withIndex()) row[i] = (k - (size - 1) / 2.0) * ROW
        val back = 8.5 + size * 1.1
        // The row slides along a little, and the photographer steps sideways or closer, so that no
        // lamp post, sign or tree is in among the group or stands between them and the camera.
        var bestCost = Int.MAX_VALUE
        var shiftAt = 0.0; var camX = 0.0; var camY = 0.0; var camYaw = dir
        val steps = doubleArrayOf(0.0, 2.0, -2.0, 4.0, -4.0, 6.0, -6.0, 8.0, -8.0, 10.0, -10.0, 12.0, -12.0)
        search@ for (shift in doubleArrayOf(0.0, 2.0, -2.0, 4.0, -4.0, 6.0, -6.0, 9.0, -9.0)) {
            val rx = cx + ax * shift; val ry = cy + ay * shift
            var busy = 0
            for (i in 0 until size) {
                val o = row[i]
                if (!clear(rx + ax * o + cos(dir) * 2.6, ry + ay * o + sin(dir) * 2.6, 1.1)) busy++
                if (!clear(rx + ax * o - cos(dir) * 1.1, ry + ay * o - sin(dir) * 1.1, 0.6)) busy++
            }
            if (busy * 8 >= bestCost) continue
            for (dist in doubleArrayOf(back, back * 0.8, back * 1.25, back * 0.65)) for (step in steps) {
                val x0 = rx - cos(dir) * dist + ax * step; val y0 = ry - sin(dir) * dist + ay * step
                val yaw = atan2(ry - y0, rx - x0)
                val n = busy * 8 + inPicture(x0, y0, yaw, hypot(rx - x0, ry - y0) + 0.5) + (if (clear(x0, y0, 0.8)) 0 else 5) +
                    (kotlin.math.abs(shift) * 0.3 + kotlin.math.abs(step) * 0.15).toInt()
                if (n < bestCost) { bestCost = n; shiftAt = shift; camX = x0; camY = y0; camYaw = yaw }
                if (n == 0) break@search
            }
        }
        cx += ax * shiftAt; cy += ay * shiftAt
        val pb = ArrayList<Pose>(); val pr = ArrayList<Pose>()
        for (i in 0 until size) {
            val o = row[i]
            // Bikes behind (towards the sight), noses angled out towards the camera.
            pb += Pose(cx + ax * o + cos(dir) * 2.6, cy + ay * o + sin(dir) * 2.6, dir + PI - 0.75)
            pr += Pose(cx + ax * o - cos(dir) * 1.1, cy + ay * o - sin(dir) * 1.1, dir + PI)
        }
        photoBikes = pb; photoRiders = pr
        val fewest = bestCost
        debug = "photo camera: %d in the picture, %.1f m from the row".format(fewest, hypot(cx - camX, cy - camY))
        // Falls are tall: look up a little and take in more.
        val pitch = if (spot.kind == "Waterfall") 0.12 else -0.05
        camera = doubleArrayOf(camX, camY, 1.6, camYaw, pitch, if (spot.kind == "Waterfall") 72.0 else 60.0)
    }

    /** Things standing within [reach] of a camera at (x, y) looking along [yaw], in its picture. */
    private fun inPicture(x: Double, y: Double, yaw: Double, reach: Double): Int {
        var n = 0
        // How much it spoils the picture: right in front of the lens is worst.
        fun seen(px: Double, py: Double): Int {
            val d = hypot(px - x, py - y)
            if (d < 0.5 || d > reach) return 0
            if (kotlin.math.abs(lerpAngle(yaw, atan2(py - y, px - x), 1.0) - yaw) >= HALF_VIEW) return 0
            return if (d < 8) 2 else 1
        }
        // A lamp post or a sign stands out more than one more tree.
        for (pr in propsNear) n += 6 * seen(pr.x, pr.y)
        Obstacles.forEachTree(ground, x - reach, y - reach, x + reach, y + reach, tree) { t -> n += seen(t.x, t.y) }
        return n
    }

    /** The direction of the view at the spot, or from the bike towards it. */
    private fun view(bx: Double, by: Double) = if (!spot.view.isNaN()) spot.view else atan2(spot.y - by, spot.x - bx)

    /** Nothing within [r] of (x, y): no building, sign, lamp post, bench, boulder or tree. */
    private fun clear(x: Double, y: Double, r: Double): Boolean {
        if (ground.scenery.solidAt(x, y, r) != null) return false
        if (propsNear.any { hypot(it.x - x, it.y - y) < r + maxOf(minOf(it.hx, it.hz), 0.3) }) return false
        var free = true
        Obstacles.forEachTree(ground, x - r - 1, y - r - 1, x + r + 1, y + r + 1, tree) { t ->
            if (hypot(t.x - x, t.y - y) < r + t.trunkR) free = false
        }
        return free
    }

    companion object {
        /** Between bikes parked along the road (m). */
        const val GAP = 2.6
        /** Between riders in the photo (m). */
        const val ROW = 2.2
        /** Further off than this (m) and a rider rolls in from down the road instead. */
        const val ARRIVE = 40.0
        /** Half the photo's width of view (radians), with a little to spare. */
        const val HALF_VIEW = 0.85

        /** Shortest turn from [a] to [b], [t] of the way. */
        fun lerpAngle(a: Double, b: Double, t: Double): Double {
            var d = (b - a) % (2 * PI)
            if (d > PI) d -= 2 * PI
            if (d < -PI) d += 2 * PI
            return a + d * t
        }
    }
}
