package com.northwoodsadv.ride.gen

import com.northwoodsadv.ride.terrain.Elevation
import com.northwoodsadv.ride.world.Noise
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The land around a [RoutePlan], as a height grid every [CELL] metres.
 *
 * Near the route the ground follows the route's planned profile (a Gaussian-weighted blend of
 * it, so roads climb at the grades the plan gave them); away from the roads it rises into hills
 * and ridges as high as the "hills" slider asks, or now and then falls away into a sidehill.
 * Brooks and rivers cut channels, the land drops away below overlooks, and ponds get a level
 * bed. Heights between grid points use Catmull-Rom interpolation so slopes are smooth, plus a
 * little fine relief away from the roads.
 */
class GeneratedTerrain(plan: RoutePlan, progress: (Float) -> Unit = {}) : Elevation {
    private val x0: Double; private val y0: Double
    private val nx: Int; private val ny: Int
    private val hgt: FloatArray
    /** Distance to the nearest road, capped at [FAR]. */
    private val near: FloatArray
    private val seed = (plan.params.seed xor (plan.params.seed ushr 32)).toInt() * 17 + 3
    private val hills = plan.params.hills

    init {
        // Extent: everything in the plan, plus a margin of hills.
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        fun grow(x: Double, y: Double) { minX = min(minX, x); minY = min(minY, y); maxX = max(maxX, x); maxY = max(maxY, y) }
        for (i in 0 until plan.route.size) grow(plan.route.xs[i], plan.route.ys[i])
        for (w in plan.ways) for (i in w.xs.indices) grow(w.xs[i], w.ys[i])
        for (pd in plan.ponds) { grow(pd.cx - pd.maxRadius, pd.cy - pd.maxRadius); grow(pd.cx + pd.maxRadius, pd.cy + pd.maxRadius) }
        x0 = minX - MARGIN; y0 = minY - MARGIN
        nx = ((maxX - minX + 2 * MARGIN) / CELL).toInt() + 2
        ny = ((maxY - minY + 2 * MARGIN) / CELL).toInt() + 2
        val n = nx * ny
        hgt = FloatArray(n)
        near = FloatArray(n) { FAR.toFloat() }

        // 1. The route's planned heights, spread out with Gaussian weights.
        val wsum = FloatArray(n); val hsum = FloatArray(n)
        val r = (3 * SIGMA / CELL).toInt()
        var s = 0.0
        var meanH = 0.0; var count = 0
        while (s <= plan.route.length) {
            val p = plan.route.pointAt(s, DoubleArray(3))
            val h = plan.heightAt(s)
            meanH += h; count++
            val ci = ((p[0] - x0) / CELL).toInt(); val cj = ((p[1] - y0) / CELL).toInt()
            for (j in max(0, cj - r)..min(ny - 1, cj + r)) for (i in max(0, ci - r)..min(nx - 1, ci + r)) {
                val dx = x0 + i * CELL - p[0]; val dy = y0 + j * CELL - p[1]
                val w = exp(-(dx * dx + dy * dy) / (SIGMA * SIGMA)).toFloat()
                wsum[j * nx + i] += w; hsum[j * nx + i] += w * h.toFloat()
            }
            s += 40.0
        }
        meanH /= count.coerceAtLeast(1)
        progress(0.3f)

        // 2. Distance to the nearest road (the hills stay back from every road, not just the route).
        val rr = (FAR / CELL).toInt() + 1
        fun splatNear(x: Double, y: Double) {
            val ci = ((x - x0) / CELL).toInt(); val cj = ((y - y0) / CELL).toInt()
            for (j in max(0, cj - rr)..min(ny - 1, cj + rr)) for (i in max(0, ci - rr)..min(nx - 1, ci + rr)) {
                val d = hypot(x0 + i * CELL - x, y0 + j * CELL - y).toFloat()
                if (d < near[j * nx + i]) near[j * nx + i] = d
            }
        }
        fun along(xs: DoubleArray, ys: DoubleArray, step: Double, f: (Double, Double) -> Unit) {
            for (k in 0 until xs.size - 1) {
                val l = hypot(xs[k + 1] - xs[k], ys[k + 1] - ys[k])
                val m = max(1, (l / step).toInt())
                for (q in 0 until m) f(xs[k] + (xs[k + 1] - xs[k]) * q / m, ys[k] + (ys[k + 1] - ys[k]) * q / m)
            }
            f(xs.last(), ys.last())
        }
        along(plan.route.xs, plan.route.ys, 25.0, ::splatNear)
        for (w in plan.ways) if (w.tags["highway"] != null) along(w.xs, w.ys, 25.0, ::splatNear)
        progress(0.6f)

        // 3. Channels where brooks and rivers run.
        val carve = FloatArray(n)
        for (w in plan.ways) {
            val ww = w.tags["waterway"] ?: continue
            val width = w.tags["width"]?.toDoubleOrNull() ?: 3.0
            val depth = if (ww == "river") 4.5 else 2.2
            val spread = width / 2 + 14
            val cr = (2.5 * spread / CELL).toInt() + 1
            along(w.xs, w.ys, 10.0) { x, y ->
                val ci = ((x - x0) / CELL).toInt(); val cj = ((y - y0) / CELL).toInt()
                for (j in max(0, cj - cr)..min(ny - 1, cj + cr)) for (i in max(0, ci - cr)..min(nx - 1, ci + cr)) {
                    val d = hypot(x0 + i * CELL - x, y0 + j * CELL - y)
                    val c = (depth * exp(-(d / spread) * (d / spread))).toFloat()
                    if (c > carve[j * nx + i]) carve[j * nx + i] = c
                }
            }
        }

        // 4. Put it together: the blended route profile, hills rising away from the roads, channels and hollows.
        for (j in 0 until ny) for (i in 0 until nx) {
            val k = j * nx + i
            val x = x0 + i * CELL; val y = y0 + j * CELL
            val regional = meanH + hills * 45 * (2 * fbm(x / 3200, y / 3200, seed + 1) - 1)
            val base = (hsum[k] + W0 * regional) / (wsum[k] + W0)
            val d = near[k].toDouble()
            val ridge = hills * (12 + 70 * (fbm(x / 700, y / 700, seed + 2) - 0.32)) * Noise.smoothstep(25.0, 480.0, d)
            val knolls = (2 + 9 * hills) * (2 * Noise.value2(x / 170, y / 170, seed + 3) - 1) * Noise.smoothstep(15.0, 130.0, d)
            var h = base + ridge + knolls - carve[k]
            for (dp in plan.dips) {
                val e = hypot(x - dp.x, y - dp.y) / dp.radius
                if (e < 3) h -= dp.depth * exp(-e * e) * Noise.smoothstep(30.0, 110.0, d)
            }
            hgt[k] = h.toFloat()
        }
        progress(0.85f)

        // 5. Ponds: a level bed at the lowest point of the shore, blending back over 35 m outside.
        for (pd in plan.ponds) {
            var level = Double.MAX_VALUE
            val reach = pd.maxRadius + 40
            val ci = ((pd.cx - x0) / CELL).toInt(); val cj = ((pd.cy - y0) / CELL).toInt(); val cr = (reach / CELL).toInt() + 1
            for (j in max(0, cj - cr)..min(ny - 1, cj + cr)) for (i in max(0, ci - cr)..min(nx - 1, ci + cr)) {
                val dx = x0 + i * CELL - pd.cx; val dy = y0 + j * CELL - pd.cy
                if (hypot(dx, dy) <= pd.radiusAt(atan2(dy, dx))) level = min(level, hgt[j * nx + i].toDouble())
            }
            if (level == Double.MAX_VALUE) continue
            for (j in max(0, cj - cr)..min(ny - 1, cj + cr)) for (i in max(0, ci - cr)..min(nx - 1, ci + cr)) {
                val dx = x0 + i * CELL - pd.cx; val dy = y0 + j * CELL - pd.cy
                val dist = hypot(dx, dy); val rad = pd.radiusAt(atan2(dy, dx))
                val k = j * nx + i
                if (dist <= rad) {
                    val q = dist / rad
                    hgt[k] = (level - 0.4 - 1.6 * (1 - q * q)).toFloat()
                } else if (dist < rad + 35) {
                    val t = Noise.smoothstep(0.0, 35.0, dist - rad)
                    hgt[k] = (level - 0.4 + (max(hgt[k].toDouble(), level - 0.4) - (level - 0.4)) * t).toFloat()
                }
            }
        }
        progress(1f)
    }

    private fun fbm(x: Double, y: Double, s: Int) =
        (Noise.value2(x, y, s) * 0.55 + Noise.value2(x * 2.03, y * 2.03, s + 11) * 0.3 + Noise.value2(x * 4.1, y * 4.1, s + 23) * 0.15)

    private fun at(i: Int, j: Int): Double = hgt[j.coerceIn(0, ny - 1) * nx + i.coerceIn(0, nx - 1)].toDouble()

    private fun nearAt(fx: Double, fy: Double): Double {
        val i = floor(fx).toInt(); val j = floor(fy).toInt(); val tx = fx - i; val ty = fy - j
        fun n(a: Int, b: Int) = near[b.coerceIn(0, ny - 1) * nx + a.coerceIn(0, nx - 1)].toDouble()
        return (n(i, j) * (1 - tx) + n(i + 1, j) * tx) * (1 - ty) + (n(i, j + 1) * (1 - tx) + n(i + 1, j + 1) * tx) * ty
    }

    private val row = ThreadLocal.withInitial { DoubleArray(4) }

    override fun height(e: Double, n: Double): Double {
        val fx = (e - x0) / CELL; val fy = (n - y0) / CELL
        val i0 = floor(fx).toInt(); val j0 = floor(fy).toInt()
        val tx = fx - i0; val ty = fy - j0
        val r = row.get()
        for (j in -1..2) r[j + 1] = catmull(at(i0 - 1, j0 + j), at(i0, j0 + j), at(i0 + 1, j0 + j), at(i0 + 2, j0 + j), tx)
        val h = catmull(r[0], r[1], r[2], r[3], ty)
        // Fine relief off the roads (rock and root mounds the grid is too coarse for).
        val d = nearAt(fx, fy)
        if (d < 10) return h
        return h + (2 * Noise.value2(e / 33, n / 33, seed + 7) - 1) * (0.35 + 0.6 * hills) * Noise.smoothstep(10.0, 70.0, d)
    }

    /** Distance from (e, n) to the nearest road, roughly (capped at a few hundred metres). */
    fun roadDistance(e: Double, n: Double) = nearAt((e - x0) / CELL, (n - y0) / CELL)

    private fun catmull(p0: Double, p1: Double, p2: Double, p3: Double, t: Double): Double {
        val t2 = t * t; val t3 = t2 * t
        return 0.5 * ((2 * p1) + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t2 + (-p0 + 3 * p1 - 3 * p2 + p3) * t3)
    }

    companion object {
        const val CELL = 25.0
        private const val MARGIN = 1600.0
        private const val SIGMA = 210.0
        private const val FAR = 520.0
        /** Weight of the regional hills where the route's profile has no say. */
        private const val W0 = 1e-5f
    }
}
