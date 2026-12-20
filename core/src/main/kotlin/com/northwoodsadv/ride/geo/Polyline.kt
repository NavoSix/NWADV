package com.northwoodsadv.ride.geo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sqrt

/** A polyline in local ENU metres with cumulative distances. */
class Polyline(val xs: DoubleArray, val ys: DoubleArray) {
    val size get() = xs.size
    val cum = DoubleArray(xs.size)
    init {
        for (i in 1 until xs.size) cum[i] = cum[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
    }
    val length get() = if (cum.isEmpty()) 0.0 else cum.last()

    /** Point at distance [s] along the line, written into [out] (x, y, heading). */
    fun pointAt(s: Double, out: DoubleArray = DoubleArray(3)): DoubleArray {
        val d = s.coerceIn(0.0, length)
        var lo = 0; var hi = size - 1
        while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (cum[m] <= d) lo = m else hi = m }
        val segLen = cum[hi] - cum[lo]
        val t = if (segLen > 1e-9) (d - cum[lo]) / segLen else 0.0
        out[0] = xs[lo] + (xs[hi] - xs[lo]) * t
        out[1] = ys[lo] + (ys[hi] - ys[lo]) * t
        out[2] = atan2(ys[hi] - ys[lo], xs[hi] - xs[lo])
        return out
    }

    /**
     * Closest point on the polyline to (x, y), searching segments whose start lies within
     * [s0, s1] of distance. Returns (distanceAlong, lateralDistance) in [out].
     */
    fun project(x: Double, y: Double, s0: Double = 0.0, s1: Double = Double.MAX_VALUE, out: DoubleArray = DoubleArray(2)): DoubleArray {
        if (size < 2) { out[0] = 0.0; out[1] = if (size == 1) hypot(xs[0] - x, ys[0] - y) else Double.MAX_VALUE; return out }
        val lo = segAt(s0); val hi = segAt(s1)
        // A long range on a long line: look outward from the point through a grid of segments
        // instead of trying every one (a 500-mile route has 160,000 of them).
        if (hi - lo > GRID_MIN) return projectGrid(x, y, s0, s1, out)
        val acc = doubleArrayOf(Double.MAX_VALUE, 0.0)
        for (i in lo..hi) trySeg(i, x, y, s0, s1, acc)
        out[0] = acc[1]; out[1] = sqrt(acc[0])
        return out
    }

    /** Index of the segment containing distance [s] (clamped to the line). */
    private fun segAt(s: Double): Int {
        if (s <= 0.0) return 0
        if (s >= length) return size - 2
        var lo = 0; var hi = size - 1
        while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (cum[m] <= s) lo = m else hi = m }
        return lo.coerceAtMost(size - 2)
    }

    /** Folds segment [i] into [acc] = (best squared distance, its distance along). */
    private fun trySeg(i: Int, x: Double, y: Double, s0: Double, s1: Double, acc: DoubleArray) {
        if (cum[i + 1] < s0 || cum[i] > s1) return
        val ax = xs[i]; val ay = ys[i]
        val dx = xs[i + 1] - ax; val dy = ys[i + 1] - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 > 0) (((x - ax) * dx + (y - ay) * dy) / l2).coerceIn(0.0, 1.0) else 0.0
        val px = ax + dx * t - x; val py = ay + dy * t - y
        val d2 = px * px + py * py
        // Ties go to the earlier segment, as a plain scan would.
        val along = cum[i] + sqrt(l2) * t
        if (d2 < acc[0] || (d2 == acc[0] && along < acc[1])) { acc[0] = d2; acc[1] = along }
    }

    /** Segments by grid cell, built the first time a long projection needs it. */
    private val grid: Map<Long, IntArray> by lazy {
        val tmp = HashMap<Long, MutableList<Int>>()
        for (i in 0 until size - 1) {
            val cx0 = floor(minOf(xs[i], xs[i + 1]) / GRID).toInt(); val cx1 = floor(maxOf(xs[i], xs[i + 1]) / GRID).toInt()
            val cy0 = floor(minOf(ys[i], ys[i + 1]) / GRID).toInt(); val cy1 = floor(maxOf(ys[i], ys[i + 1]) / GRID).toInt()
            for (cx in cx0..cx1) for (cy in cy0..cy1) tmp.getOrPut(cellKey(cx, cy)) { ArrayList(8) }.add(i)
        }
        val m = HashMap<Long, IntArray>(tmp.size * 2)
        for ((k, v) in tmp) m[k] = v.toIntArray()
        m
    }
    private val gridSpan by lazy {
        var a = Double.MAX_VALUE; var b = -Double.MAX_VALUE; var c = Double.MAX_VALUE; var d = -Double.MAX_VALUE
        for (i in 0 until size) { a = minOf(a, xs[i]); b = maxOf(b, xs[i]); c = minOf(c, ys[i]); d = maxOf(d, ys[i]) }
        doubleArrayOf(a, b, c, d)
    }

    private fun projectGrid(x: Double, y: Double, s0: Double, s1: Double, out: DoubleArray): DoubleArray {
        val g = grid; val span = gridSpan
        val acc = doubleArrayOf(Double.MAX_VALUE, 0.0)
        val cx = floor(x / GRID).toInt(); val cy = floor(y / GRID).toInt()
        // How many rings until every cell of the line has been looked at.
        val far = maxOf(abs(cx - floor(span[0] / GRID).toInt()), abs(cx - floor(span[1] / GRID).toInt()),
            abs(cy - floor(span[2] / GRID).toInt()), abs(cy - floor(span[3] / GRID).toInt())) + 1
        var r = 0
        while (r <= far) {
            for (i in -r..r) for (j in -r..r) {
                if (maxOf(abs(i), abs(j)) != r) continue
                val list = g[cellKey(cx + i, cy + j)] ?: continue
                for (k in list) trySeg(k, x, y, s0, s1, acc)
            }
            // Everything not yet looked at is at least r cells away.
            if (acc[0] < Double.MAX_VALUE && sqrt(acc[0]) <= r * GRID) break
            // Far from the line with nothing found yet in range: a plain scan is quicker than ever-wider rings.
            if (r > 40 && acc[0] == Double.MAX_VALUE) { for (k in segAt(s0)..segAt(s1)) trySeg(k, x, y, s0, s1, acc); break }
            r++
        }
        out[0] = acc[1]; out[1] = sqrt(acc[0])
        return out
    }

    private fun cellKey(cx: Int, cy: Int) = (cx.toLong() shl 32) or (cy.toLong() and 0xffffffffL)

    /** Resampled copy with points every [step] metres. */
    fun resample(step: Double): Polyline {
        val n = (length / step).toInt().coerceAtLeast(1) + 1
        val nx = DoubleArray(n); val ny = DoubleArray(n)
        val tmp = DoubleArray(3)
        for (i in 0 until n) { pointAt(length * i / (n - 1), tmp); nx[i] = tmp[0]; ny[i] = tmp[1] }
        return Polyline(nx, ny)
    }

    /**
     * Rounded copy: resampled every [step] m, then Chaikin corner cutting. Roads are built with
     * curves, not kinks; sharp vertices (from GPS jitter or sparse map nodes) would otherwise
     * make the road surface step on the inside of the bend. Endpoints are kept.
     */
    fun rounded(step: Double = 5.0, iterations: Int = 3): Polyline {
        if (size < 3) return this
        var xs = resample(step).let { it.xs }; var ys = resample(step).let { it.ys }
        repeat(iterations) {
            val n = xs.size
            if (n < 3) return@repeat
            val nx = DoubleArray(2 * (n - 1)); val ny = DoubleArray(2 * (n - 1))
            nx[0] = xs[0]; ny[0] = ys[0]
            var k = 1
            for (i in 0 until n - 1) {
                if (i > 0) { nx[k] = 0.75 * xs[i] + 0.25 * xs[i + 1]; ny[k] = 0.75 * ys[i] + 0.25 * ys[i + 1]; k++ }
                if (i < n - 2) { nx[k] = 0.25 * xs[i] + 0.75 * xs[i + 1]; ny[k] = 0.25 * ys[i] + 0.75 * ys[i + 1]; k++ }
            }
            nx[k] = xs[n - 1]; ny[k] = ys[n - 1]; k++
            xs = nx.copyOf(k); ys = ny.copyOf(k)
        }
        return Polyline(xs, ys).resample(step / 2)
    }

    companion object {
        private const val GRID = 50.0
        /** Ranges spanning more segments than this use the grid. */
        private const val GRID_MIN = 400

        fun from(points: List<GeoPoint>, proj: LocalProjection): Polyline {
            val xs = DoubleArray(points.size); val ys = DoubleArray(points.size)
            points.forEachIndexed { i, p -> xs[i] = proj.east(p.lon); ys[i] = proj.north(p.lat) }
            return Polyline(xs, ys)
        }
    }
}

/** Douglas-Peucker simplification on lat/lon (tolerance in metres). */
fun simplify(points: List<GeoPoint>, toleranceM: Double): List<GeoPoint> {
    if (points.size < 3) return points
    val proj = LocalProjection(points[0])
    val xs = DoubleArray(points.size) { proj.east(points[it].lon) }
    val ys = DoubleArray(points.size) { proj.north(points[it].lat) }
    val keep = BooleanArray(points.size)
    keep[0] = true; keep[points.size - 1] = true
    val stack = ArrayDeque<IntArray>()
    stack.addLast(intArrayOf(0, points.size - 1))
    while (stack.isNotEmpty()) {
        val (a, b) = stack.removeLast()
        var maxD = 0.0; var idx = -1
        val dx = xs[b] - xs[a]; val dy = ys[b] - ys[a]
        val len = hypot(dx, dy)
        for (i in a + 1 until b) {
            val d = if (len < 1e-9) hypot(xs[i] - xs[a], ys[i] - ys[a])
            else kotlin.math.abs(dx * (ys[a] - ys[i]) - dy * (xs[a] - xs[i])) / len
            if (d > maxD) { maxD = d; idx = i }
        }
        if (idx >= 0 && maxD > toleranceM) {
            keep[idx] = true
            stack.addLast(intArrayOf(a, idx)); stack.addLast(intArrayOf(idx, b))
        }
    }
    return points.filterIndexed { i, _ -> keep[i] }
}
