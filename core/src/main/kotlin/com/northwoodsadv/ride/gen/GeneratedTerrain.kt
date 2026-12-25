package com.northwoodsadv.ride.gen

import com.northwoodsadv.ride.terrain.Elevation
import com.northwoodsadv.ride.world.Noise
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The land around a [RoutePlan], as heights every [CELL] metres.
 *
 * Near the route the ground follows the route's planned profile (a Gaussian-weighted blend of
 * it, so roads climb at the grades the plan gave them); away from the roads it rises into hills
 * and ridges as high as the "hills" slider asks, or now and then falls away into a sidehill.
 * Brooks and rivers cut channels, the land drops away below overlooks, and ponds get a level
 * bed. Heights between grid points use Catmull-Rom interpolation so slopes are smooth, plus a
 * little fine relief away from the roads.
 *
 * The grid is made a kilometre-square tile at a time, when something first asks for a height
 * there, and only the tiles in use are kept: a 500-mile route covers too much country to hold
 * all of it. Each tile depends only on the plan, so a tile made again comes out the same.
 */
class GeneratedTerrain(plan: RoutePlan, progress: (Float) -> Unit = {}) : Elevation {
    private val seed = (plan.params.seed xor (plan.params.seed ushr 32)).toInt() * 17 + 3
    private val hills = plan.params.hills

    /** Route samples every 40 m: x, y, planned height. */
    private val routePts: Buckets
    /** Points along every road every 25 m: x, y. */
    private val roadPts: Buckets
    /** Points along the roads other than the route every 15 m: x, y (the overlooks' valleys keep clear of them). */
    private val sidePts: Buckets
    /** Points along brooks and rivers every 10 m: x, y, depth, spread. */
    private val waterPts: Buckets
    /** Hollows below overlooks: x, y, radius, depth. */
    private val dipPts: Buckets
    private val maxDipReach: Double
    private val meanH: Double
    private val vistas = plan.vistas
    private val peaks = plan.peaks
    /** Falls: x, y, cos(up), sin(up), height, half width. */
    private val falls = DoubleArray(plan.falls.size * 6) { k -> val f = plan.falls[k / 6]
        when (k % 6) { 0 -> f.x; 1 -> f.y; 2 -> kotlin.math.cos(f.up); 3 -> kotlin.math.sin(f.up); 4 -> f.height; else -> f.width / 2 } }
    private val ponds = plan.ponds
    /** Ponds by tile they touch, and the level of each (the lowest point of its shore). */
    private val pondIdx = HashMap<Long, MutableList<Int>>()
    private val pondLevel: DoubleArray

    init {
        val rp = ArrayList<Double>()
        var s = 0.0; var sum = 0.0; var count = 0
        val p = DoubleArray(3)
        while (s <= plan.route.length) {
            plan.route.pointAt(s, p)
            val h = plan.heightAt(s)
            rp += p[0]; rp += p[1]; rp += h
            sum += h; count++
            s += 40.0
        }
        meanH = sum / count.coerceAtLeast(1)
        routePts = Buckets(3, rp.toDoubleArray())

        val road = ArrayList<Double>()
        along(plan.route.xs, plan.route.ys, 25.0) { x, y -> road += x; road += y }
        for (w in plan.ways) if (w.tags["highway"] != null) along(w.xs, w.ys, 25.0) { x, y -> road += x; road += y }
        roadPts = Buckets(2, road.toDoubleArray())
        val side = ArrayList<Double>()
        for (w in plan.ways) if (w.tags["highway"] != null) along(w.xs, w.ys, 15.0) { x, y -> side += x; side += y }
        sidePts = Buckets(2, side.toDoubleArray())

        val water = ArrayList<Double>()
        for (w in plan.ways) {
            val ww = w.tags["waterway"] ?: continue
            val width = w.tags["width"]?.toDoubleOrNull() ?: 3.0
            val depth = if (ww == "river") 4.5 else 2.2
            val spread = width / 2 + 14
            along(w.xs, w.ys, 10.0) { x, y -> water += x; water += y; water += depth; water += spread }
        }
        waterPts = Buckets(4, water.toDoubleArray())
        dipPts = Buckets(4, DoubleArray(plan.dips.size * 4) { k -> val d = plan.dips[k / 4]; when (k % 4) { 0 -> d.x; 1 -> d.y; 2 -> d.radius; else -> d.depth } })
        maxDipReach = (plan.dips.maxOfOrNull { it.radius } ?: 0.0) * 3
        progress(0.5f)

        // Pond levels come from the land before any pond is cut into it.
        pondLevel = DoubleArray(ponds.size) { Double.NaN }
        for ((k, pd) in ponds.withIndex()) {
            val reach = pd.maxRadius + 40
            val i0 = floor((pd.cx - reach) / CELL).toInt(); val i1 = floor((pd.cx + reach) / CELL).toInt() + 1
            val j0 = floor((pd.cy - reach) / CELL).toInt(); val j1 = floor((pd.cy + reach) / CELL).toInt() + 1
            for (tx in Math.floorDiv(i0 - 2, T)..Math.floorDiv(i1 + 2, T)) for (ty in Math.floorDiv(j0 - 2, T)..Math.floorDiv(j1 + 2, T))
                pondIdx.getOrPut(key(tx, ty)) { ArrayList(2) } += k
            var level = Double.MAX_VALUE
            for (tx in Math.floorDiv(i0, T)..Math.floorDiv(i1, T)) for (ty in Math.floorDiv(j0, T)..Math.floorDiv(j1, T)) {
                val t = rawTile(tx, ty)
                forCells(tx, ty, pd.cx, pd.cy, reach) { idx, x, y ->
                    val dx = x - pd.cx; val dy = y - pd.cy
                    if (hypot(dx, dy) <= pd.radiusAt(atan2(dy, dx))) level = min(level, t.hgt[idx].toDouble())
                }
            }
            if (level != Double.MAX_VALUE) pondLevel[k] = level
        }
        progress(1f)
    }

    // --- tiles -------------------------------------------------------------------------------

    /** Grid cells (i, j) at (i * CELL, j * CELL), i from tx*T - 1 to tx*T + T + 1, so interpolation never leaves the tile. */
    private class Tile(val tx: Int, val ty: Int) {
        val hgt = FloatArray(S * S)
        /** Distance to the nearest road, capped at [FAR]. */
        val near = FloatArray(S * S)
    }

    /**
     * Distance to the route (to [FAR_ROUTE]) at the corners of a [LATTICE]-metre lattice over the
     * tile, which is all the far-off mountains need.
     */
    private fun routeLattice(tx: Int, ty: Int): FloatArray {
        val n = LAT_N
        val out = FloatArray(n * n)
        val x0 = tx * T * CELL; val y0 = ty * T * CELL
        for (j in 0 until n) for (i in 0 until n) {
            val x = x0 + (i - 1) * LATTICE; val y = y0 + (j - 1) * LATTICE
            var best = FAR_ROUTE * FAR_ROUTE
            routePts.each(x - FAR_ROUTE, y - FAR_ROUTE, x + FAR_ROUTE, y + FAR_ROUTE) { d, o ->
                val dx = d[o] - x; val dy = d[o + 1] - y
                val q = dx * dx + dy * dy
                if (q < best) best = q
            }
            out[j * n + i] = sqrt(best).toFloat()
        }
        return out
    }

    private val cache = object : LinkedHashMap<Long, Tile>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Tile>?) = size > MAX_TILES
    }
    /** Each thread's last tile, so most lookups skip the shared cache. */
    private val last = ThreadLocal<Tile?>()

    private fun tile(tx: Int, ty: Int): Tile {
        val l = last.get()
        if (l != null && l.tx == tx && l.ty == ty) return l
        val k = key(tx, ty)
        var t = synchronized(cache) { cache[k] }
        if (t == null) {
            t = rawTile(tx, ty).also { addPonds(it) }
            synchronized(cache) { cache[k] = t }
        }
        last.set(t)
        return t
    }

    /** Visits the cells of tile (tx, ty) within [r] of (cx, cy) (as a square): index into the tile, and the cell's position. */
    private inline fun forCells(tx: Int, ty: Int, cx: Double, cy: Double, r: Double, f: (Int, Double, Double) -> Unit) {
        val bi = tx * T - 1; val bj = ty * T - 1
        val a0 = max(0, floor((cx - r) / CELL).toInt() - bi); val a1 = min(S - 1, floor((cx + r) / CELL).toInt() + 1 - bi)
        val b0 = max(0, floor((cy - r) / CELL).toInt() - bj); val b1 = min(S - 1, floor((cy + r) / CELL).toInt() + 1 - bj)
        for (b in b0..b1) for (a in a0..a1) f(b * S + a, (bi + a) * CELL, (bj + b) * CELL)
    }

    /** A tile of the land without ponds. */
    private fun rawTile(tx: Int, ty: Int): Tile {
        val t = Tile(tx, ty)
        val bi = tx * T - 1; val bj = ty * T - 1
        val x0 = bi * CELL; val y0 = bj * CELL; val x1 = x0 + (S - 1) * CELL; val y1 = y0 + (S - 1) * CELL
        val n = S * S

        // 1. The route's planned heights, spread out with Gaussian weights (separable, so a row
        //    and a column of weights per sample).
        val wsum = FloatArray(n); val hsum = FloatArray(n)
        val wx = DoubleArray(S); val wy = DoubleArray(S)
        val reach = 3 * SIGMA
        routePts.each(x0 - reach, y0 - reach, x1 + reach, y1 + reach) { d, o ->
            val px = d[o]; val py = d[o + 1]; val h = d[o + 2].toFloat()
            for (a in 0 until S) { val dx = x0 + a * CELL - px; wx[a] = if (dx * dx < reach * reach) exp(-dx * dx / (SIGMA * SIGMA)) else 0.0 }
            for (b in 0 until S) { val dy = y0 + b * CELL - py; wy[b] = if (dy * dy < reach * reach) exp(-dy * dy / (SIGMA * SIGMA)) else 0.0 }
            for (b in 0 until S) {
                val yb = wy[b]; if (yb == 0.0) continue
                val row = b * S
                for (a in 0 until S) { val w = (wx[a] * yb).toFloat(); if (w == 0f) continue; wsum[row + a] += w; hsum[row + a] += w * h }
            }
        }

        // 2. Distance to the nearest road (the hills stay back from every road, not just the route).
        val near2 = FloatArray(n) { (FAR * FAR).toFloat() }
        roadPts.each(x0 - FAR, y0 - FAR, x1 + FAR, y1 + FAR) { d, o ->
            val px = d[o]; val py = d[o + 1]
            forCells(tx, ty, px, py, FAR) { idx, x, y ->
                val dx = x - px; val dy = y - py
                val q = (dx * dx + dy * dy).toFloat()
                if (q < near2[idx]) near2[idx] = q
            }
        }
        for (k in 0 until n) t.near[k] = sqrt(near2[k])

        // 3. Channels where brooks and rivers run.
        val carve = FloatArray(n)
        waterPts.each(x0 - 60, y0 - 60, x1 + 60, y1 + 60) { d, o ->
            val px = d[o]; val py = d[o + 1]; val depth = d[o + 2]; val spread = d[o + 3]
            forCells(tx, ty, px, py, 2.5 * spread) { idx, x, y ->
                val dd = hypot(x - px, y - py) / spread
                val c = (depth * exp(-dd * dd)).toFloat()
                if (c > carve[idx]) carve[idx] = c
            }
        }
        val lat = routeLattice(tx, ty)
        val lx0 = tx * T * CELL - LATTICE; val ly0 = ty * T * CELL - LATTICE
        fun routeDist(x: Double, y: Double): Double {
            val fx = ((x - lx0) / LATTICE).coerceIn(0.0, LAT_N - 1.001); val fy = ((y - ly0) / LATTICE).coerceIn(0.0, LAT_N - 1.001)
            val i = fx.toInt(); val j = fy.toInt(); val ax = fx - i; val by = fy - j
            val o = j * LAT_N + i
            return (lat[o] * (1 - ax) + lat[o + 1] * ax) * (1 - by) + (lat[o + LAT_N] * (1 - ax) + lat[o + LAT_N + 1] * ax) * by
        }
        val cx = x0 + (S - 1) * CELL / 2; val cy = y0 + (S - 1) * CELL / 2
        val myVistas = vistas.filter { hypot(it.x - cx, it.y - cy) < VISTA_REACH + 800 }
        val myPeaks = peaks.filter { hypot(it.x - cx, it.y - cy) < it.radius * 1.6 + 800 }
        val dips = ArrayList<Int>()
        val dipData = dipPts.data
        dipPts.each(x0 - maxDipReach, y0 - maxDipReach, x1 + maxDipReach, y1 + maxDipReach) { _, o -> dips += o }

        // 4. Put it together: the blended route profile, hills rising away from the roads, channels and hollows.
        for (b in 0 until S) for (a in 0 until S) {
            val k = b * S + a
            val x = x0 + a * CELL; val y = y0 + b * CELL
            val regional = meanH + hills * 45 * (2 * fbm(x / 3200, y / 3200, seed + 1) - 1)
            val base = (hsum[k] + W0 * regional) / (wsum[k] + W0)
            val d = t.near[k].toDouble()
            val ridge = hills * (12 + 70 * (fbm(x / 700, y / 700, seed + 2) - 0.32)) * Noise.smoothstep(25.0, 480.0, d)
            val knolls = (2 + 9 * hills) * (2 * Noise.value2(x / 170, y / 170, seed + 3) - 1) * Noise.smoothstep(15.0, 130.0, d)
            var h = base + ridge + knolls - carve[k]
            // Mountains off in the distance, rising where the route keeps well away.
            // (Side roads keep the grades they were given: mountains stand back from every road.)
            val rd = minOf(routeDist(x, y), if (d < FAR - 1) RANGE_FROM + d else Double.MAX_VALUE)
            if (rd > RANGE_FROM) {
                val mask = 0.3 + 0.7 * Noise.smoothstep(0.3, 0.68, Noise.value2(x / 11000, y / 11000, seed + 40))
                h += (90 + 330 * hills) * mask * ridged(x / 2600, y / 2600, seed + 41) * Noise.smoothstep(RANGE_FROM, RANGE_FULL, rd)
            }
            for (pk in myPeaks) {
                val e = hypot(x - pk.x, y - pk.y) / pk.radius
                if (e >= 1.6) continue
                val craggy = 0.85 + 0.3 * Noise.value2(x / 400, y / 400, seed + 43)
                h += pk.height * kotlin.math.exp(-2.6 * e * e) * craggy * Noise.smoothstep(350.0, 1300.0, rd) * Noise.smoothstep(40.0, 400.0, d)
            }
            // Below an overlook the land drops away into a valley, opening out from the brink.
            for (v in myVistas) {
                val dx = x - v.x; val dy = y - v.y
                val r = hypot(dx, dy)
                if (r < 30 || r > VISTA_REACH) continue
                var a = atan2(dy, dx) - v.dir
                while (a > Math.PI) a -= 2 * Math.PI
                while (a < -Math.PI) a += 2 * Math.PI
                val fan = v.halfAngle + 0.45 * Noise.smoothstep(300.0, 2500.0, r)
                val across = 1 - Noise.smoothstep(fan * 0.7, fan + 0.3, kotlin.math.abs(a))
                if (across <= 0) continue
                // A brink close in (the first few tens of metres fall steeply), then the long slope down.
                val drop = v.depth * (0.3 * Noise.smoothstep(10.0, 70.0, r) + 0.7 * Noise.smoothstep(40.0, 700.0, r)) * (1 - Noise.smoothstep(2600.0, VISTA_REACH, r))
                // Side roads keep their grades: the valley stands back from them.
                var ds2 = SIDE_CLEAR * SIDE_CLEAR
                sidePts.each(x - SIDE_CLEAR, y - SIDE_CLEAR, x + SIDE_CLEAR, y + SIDE_CLEAR) { sd, so ->
                    val q = (sd[so] - x) * (sd[so] - x) + (sd[so + 1] - y) * (sd[so + 1] - y)
                    if (q < ds2) ds2 = q
                }
                val keep = Noise.smoothstep(14.0, 40.0, d) * Noise.smoothstep(40.0, SIDE_CLEAR, sqrt(ds2))
                // Also smooth the valley floor: less ridge and knoll there.
                h -= (drop + (ridge + knolls) * 0.6 * Noise.smoothstep(200.0, 900.0, r)) * across * keep
            }
            for (o in dips) {
                val e = hypot(x - dipData[o], y - dipData[o + 1]) / dipData[o + 2]
                if (e < 3) h -= dipData[o + 3] * exp(-e * e) * Noise.smoothstep(30.0, 110.0, d)
            }
            t.hgt[k] = h.toFloat()
        }
        return t
    }

    /** 5. Ponds: a level bed at the lowest point of the shore, blending back over 35 m outside. */
    private fun addPonds(t: Tile) {
        val list = pondIdx[key(t.tx, t.ty)] ?: return
        for (pk in list) {
            val pd = ponds[pk]; val level = pondLevel[pk]
            if (level.isNaN()) continue
            forCells(t.tx, t.ty, pd.cx, pd.cy, pd.maxRadius + 40) { k, x, y ->
                val dx = x - pd.cx; val dy = y - pd.cy
                val dist = hypot(dx, dy); val rad = pd.radiusAt(atan2(dy, dx))
                if (dist <= rad) {
                    val q = dist / rad
                    t.hgt[k] = (level - 0.4 - 1.6 * (1 - q * q)).toFloat()
                } else if (dist < rad + 35) {
                    val s = Noise.smoothstep(0.0, 35.0, dist - rad)
                    t.hgt[k] = (level - 0.4 + (max(t.hgt[k].toDouble(), level - 0.4) - (level - 0.4)) * s).toFloat()
                }
            }
        }
    }

    // --- lookups -----------------------------------------------------------------------------

    /** 0..1 ridged noise: sharp crests, broad valleys. */
    private fun ridged(x: Double, y: Double, s: Int): Double {
        var sum = 0.0; var amp = 0.6; var f = 1.0
        for (o in 0 until 3) {
            val n = 1 - kotlin.math.abs(2 * Noise.value2(x * f, y * f, s + o * 7) - 1)
            sum += amp * n * n; amp *= 0.45; f *= 2.1
        }
        return sum / 0.957
    }

        private fun fbm(x: Double, y: Double, s: Int) =
        (Noise.value2(x, y, s) * 0.55 + Noise.value2(x * 2.03, y * 2.03, s + 11) * 0.3 + Noise.value2(x * 4.1, y * 4.1, s + 23) * 0.15)

    override fun height(e: Double, n: Double): Double {
        val fx = e / CELL; val fy = n / CELL
        val i0 = floor(fx).toInt(); val j0 = floor(fy).toInt()
        val tx = Math.floorDiv(i0, T); val ty = Math.floorDiv(j0, T)
        val t = tile(tx, ty)
        val a = i0 - tx * T + 1; val b = j0 - ty * T + 1
        val ax = fx - i0; val by = fy - j0
        val g = t.hgt
        var o = (b - 1) * S + a
        val r0 = catmull(g[o - 1].toDouble(), g[o].toDouble(), g[o + 1].toDouble(), g[o + 2].toDouble(), ax); o += S
        val r1 = catmull(g[o - 1].toDouble(), g[o].toDouble(), g[o + 1].toDouble(), g[o + 2].toDouble(), ax); o += S
        val r2 = catmull(g[o - 1].toDouble(), g[o].toDouble(), g[o + 1].toDouble(), g[o + 2].toDouble(), ax); o += S
        val r3 = catmull(g[o - 1].toDouble(), g[o].toDouble(), g[o + 1].toDouble(), g[o + 2].toDouble(), ax)
        var h = catmull(r0, r1, r2, r3, by)
        // Fine relief off the roads (rock and root mounds the grid is too coarse for).
        val d = nearIn(t, a, b, ax, by)
        if (falls.isNotEmpty()) h += ledge(e, n, d)
        if (d < 10) return h
        return h + (2 * Noise.value2(e / 33, n / 33, seed + 7) - 1) * (0.35 + 0.6 * hills) * Noise.smoothstep(10.0, 70.0, d)
    }

    /**
     * The ledge a brook falls over: the ground upstream of the falls stands [GenFalls.height]
     * higher, behind an all-but-sheer face across the brook, then eases back down over a couple
     * of hundred metres. Kept off the roads.
     */
    private fun ledge(e: Double, n: Double, roadDist: Double): Double {
        var add = 0.0
        var o = 0
        while (o < falls.size) {
            val dx = e - falls[o]; val dy = n - falls[o + 1]
            if (kotlin.math.abs(dx) < 330 && kotlin.math.abs(dy) < 330) {
                val u = dx * falls[o + 2] + dy * falls[o + 3]
                val v = kotlin.math.abs(-dx * falls[o + 3] + dy * falls[o + 2])
                val hw = falls[o + 5]
                if (u > -3 && u < 300 && v < hw + 90) {
                    // The face bows out a little at the brook, like real falls cut back into the rock.
                    val face = 1.2 * (v / (hw + 6)).coerceAtMost(1.0).let { it * it }
                    add += falls[o + 4] * Noise.smoothstep(-0.9 + face, 0.9 + face, u) * (1 - Noise.smoothstep(150.0, 300.0, u)) *
                        (1 - Noise.smoothstep(hw + 18, hw + 90, v)) * Noise.smoothstep(16.0, 42.0, roadDist)
                }
            }
            o += 6
        }
        return add
    }

        private fun nearIn(t: Tile, a: Int, b: Int, ax: Double, by: Double): Double {
        val o = b * S + a; val nr = t.near
        return (nr[o] * (1 - ax) + nr[o + 1] * ax) * (1 - by) + (nr[o + S] * (1 - ax) + nr[o + S + 1] * ax) * by
    }

    /** Distance from (e, n) to the nearest road, roughly (capped at a few hundred metres). */
    fun roadDistance(e: Double, n: Double): Double {
        val fx = e / CELL; val fy = n / CELL
        val i0 = floor(fx).toInt(); val j0 = floor(fy).toInt()
        val tx = Math.floorDiv(i0, T); val ty = Math.floorDiv(j0, T)
        return nearIn(tile(tx, ty), i0 - tx * T + 1, j0 - ty * T + 1, fx - i0, fy - j0)
    }

    private fun catmull(p0: Double, p1: Double, p2: Double, p3: Double, t: Double): Double {
        val t2 = t * t; val t3 = t2 * t
        return 0.5 * ((2 * p1) + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t2 + (-p0 + 3 * p1 - 3 * p2 + p3) * t3)
    }

    /** Points of [stride] numbers each (x, y first), bucketed by [BUCKET]-metre squares. */
    private class Buckets(val stride: Int, val data: DoubleArray) {
        private val map = HashMap<Long, IntArray>()
        init {
            val tmp = HashMap<Long, MutableList<Int>>()
            var o = 0
            while (o < data.size) { tmp.getOrPut(key(floor(data[o] / BUCKET).toInt(), floor(data[o + 1] / BUCKET).toInt())) { ArrayList() } += o; o += stride }
            for ((k, v) in tmp) map[k] = v.toIntArray()
        }
        /** Calls [f] with (data, offset) for each point in the box. */
        fun each(x0: Double, y0: Double, x1: Double, y1: Double, f: (DoubleArray, Int) -> Unit) {
            if (data.isEmpty()) return
            for (j in floor(y0 / BUCKET).toInt()..floor(y1 / BUCKET).toInt()) for (i in floor(x0 / BUCKET).toInt()..floor(x1 / BUCKET).toInt()) {
                val list = map[key(i, j)] ?: continue
                for (o in list) { val x = data[o]; val y = data[o + 1]; if (x >= x0 && x <= x1 && y >= y0 && y <= y1) f(data, o) }
            }
        }
    }

    companion object {
        const val CELL = 25.0
        /** Cells along a tile (a kilometre); stored per side with the borders interpolation needs. */
        private const val T = 40
        private const val S = T + 3
        private const val MAX_TILES = 1500
        private const val BUCKET = 250.0
        /** Lattice for the route distance the far mountains go by (m), and its corners per tile side. */
        private const val LATTICE = 250.0
        private const val LAT_N = 7
        private const val FAR_ROUTE = 3400.0
        /** Mountain ranges begin this far from the route and stand full height from [RANGE_FULL]. */
        private const val RANGE_FROM = 700.0
        private const val RANGE_FULL = 3200.0
        /** How far an overlook's valley reaches (m). */
        private const val VISTA_REACH = 4200.0
        /** How far an overlook's valley keeps from side roads (m). */
        private const val SIDE_CLEAR = 160.0
        private const val SIGMA = 210.0
        private const val FAR = 520.0
        /** Weight of the regional hills where the route's profile has no say. */
        private const val W0 = 1e-5f

        private fun key(i: Int, j: Int) = (i.toLong() shl 32) or (j.toLong() and 0xffffffffL)

        private inline fun along(xs: DoubleArray, ys: DoubleArray, step: Double, f: (Double, Double) -> Unit) {
            if (xs.isEmpty()) return
            for (k in 0 until xs.size - 1) {
                val l = hypot(xs[k + 1] - xs[k], ys[k + 1] - ys[k])
                val m = max(1, (l / step).toInt())
                for (q in 0 until m) f(xs[k] + (xs[k + 1] - xs[k]) * q / m, ys[k] + (ys[k + 1] - ys[k]) * q / m)
            }
            f(xs.last(), ys.last())
        }
    }
}
