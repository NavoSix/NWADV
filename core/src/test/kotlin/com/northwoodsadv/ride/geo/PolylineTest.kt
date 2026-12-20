package com.northwoodsadv.ride.geo

import java.util.Random
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class PolylineTest {
    /** The grid used for long lines finds the same closest point as trying every segment. */
    @Test fun longProjectionsMatchAPlainScan() {
        val rng = Random(7)
        val n = 6000
        val xs = DoubleArray(n); val ys = DoubleArray(n)
        var th = 0.0
        for (i in 1 until n) { th += (rng.nextDouble() - 0.5) * 0.3; xs[i] = xs[i - 1] + cos(th) * 5; ys[i] = ys[i - 1] + sin(th) * 5 }
        val line = Polyline(xs, ys)
        val a = DoubleArray(2)
        repeat(400) {
            val k = rng.nextInt(n)
            val x = xs[k] + (rng.nextDouble() - 0.5) * 600; val y = ys[k] + (rng.nextDouble() - 0.5) * 600
            val s0 = if (it % 3 == 0) rng.nextDouble() * line.length / 2 else 0.0
            val s1 = if (it % 3 == 0) s0 + line.length / 3 else Double.MAX_VALUE
            line.project(x, y, s0, s1, a)
            // Brute force.
            var best = Double.MAX_VALUE
            for (i in 0 until n - 1) {
                if (line.cum[i + 1] < s0 || line.cum[i] > s1) continue
                val dx = xs[i + 1] - xs[i]; val dy = ys[i + 1] - ys[i]
                val t = (((x - xs[i]) * dx + (y - ys[i]) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
                best = minOf(best, Math.hypot(xs[i] + dx * t - x, ys[i] + dy * t - y))
            }
            assertEquals(best, a[1], 1e-6)
        }
    }
}
