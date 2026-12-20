package com.northwoodsadv.ride.gen

import com.badlogic.gdx.utils.GdxNativesLoader
import com.northwoodsadv.ride.world.WorldBuilder
import org.junit.Test

/** Env-gated scans of long routes. NWADV_LONG=miles[,seed[,loop]]: times planning and building one, prints memory. */
class LongRouteScan {
    /** NWADV_LOOPS=miles,miles,...: closure, length and self-crossing over 20 seeds each, loops and one-way. */
    @Test fun loops() {
        val spec = System.getenv("NWADV_LOOPS") ?: return
        if (System.getenv("NWADV_GEN_DEBUG") != null) System.setProperty("nwadv.genDebug", "1")
        for (miles in spec.split(",").map { it.toDouble() }) for (loop in listOf(true, false)) {
            var worstEnd = 0.0; var crossings = 0; var minL = 9.0; var maxL = 0.0; var ms = 0.0
            for (seed in 1L..(System.getenv("NWADV_SEEDS")?.toLong() ?: 20L)) {
                val p = RouteParams(seed * 37, miles, loop = loop, twists = (seed % 5) / 4.0, classVI = (seed % 4) / 3.0)
                val t0 = System.nanoTime()
                val plan = RouteGenerator.plan(p)
                ms = maxOf(ms, (System.nanoTime() - t0) / 1e6)
                val r = plan.route
                if (loop) worstEnd = maxOf(worstEnd, Math.hypot(r.xs.last() - r.xs[0], r.ys.last() - r.ys[0]))
                minL = minOf(minL, r.length / p.meters); maxL = maxOf(maxL, r.length / p.meters)
                // Self-crossing: points far apart along the route but close on the ground (not the loop's ends).
                val grid = HashMap<Long, MutableList<Int>>()
                for (i in 0 until r.size step 2) grid.getOrPut((Math.floor(r.xs[i] / 30).toLong() shl 32) or (Math.floor(r.ys[i] / 30).toLong() and 0xffffffffL)) { ArrayList() } += i
                var close = false
                loop@ for (i in 0 until r.size step 2) {
                    val cx = Math.floor(r.xs[i] / 30).toLong(); val cy = Math.floor(r.ys[i] / 30).toLong()
                    for (a in -1..1) for (b in -1..1) for (j in grid[((cx + a) shl 32) or ((cy + b) and 0xffffffffL)] ?: continue) {
                        if (j <= i + 80) continue
                        if (loop && (r.cum[i] < 600 && r.length - r.cum[j] < 600)) continue
                        if (Math.hypot(r.xs[i] - r.xs[j], r.ys[i] - r.ys[j]) < 25) { close = true; println("    at %.0f / %.0f of %.0f".format(r.cum[i], r.cum[j], r.length)); break@loop }
                    }
                }
                if (close) { crossings++; println("  crossing: seed ${seed * 37} %.0f mi loop=$loop".format(miles)) }
            }
            println("%.0f mi loop=%s: worst end %.1f m, length x%.3f..%.3f, crossings %d/20, slowest %.0f ms".format(miles, loop, worstEnd, minL, maxL, crossings, ms))
        }
    }

    @Test fun scan() {
        val spec = System.getenv("NWADV_LONG") ?: return
        val f = spec.split(",")
        val p = RouteParams(f.getOrNull(1)?.toLong() ?: 48213, miles = f[0].toDouble(), loop = f.getOrNull(2) == "loop")
        val t0 = System.nanoTime()
        val plan = RouteGenerator.plan(p)
        val t1 = System.nanoTime()
        var minX = 0.0; var maxX = 0.0; var minY = 0.0; var maxY = 0.0
        for (i in 0 until plan.route.size) { minX = minOf(minX, plan.route.xs[i]); maxX = maxOf(maxX, plan.route.xs[i]); minY = minOf(minY, plan.route.ys[i]); maxY = maxOf(maxY, plan.route.ys[i]) }
        println("plan %.0f mi: %.0f ms, %.1f km, legs %d ways %d nodes %d ponds %d, bbox %.0f x %.0f km, end %.0f m from start".format(
            p.miles, (t1 - t0) / 1e6, plan.route.length / 1000, plan.legs.size, plan.ways.size, plan.nodes.size, plan.ponds.size,
            (maxX - minX) / 1000, (maxY - minY) / 1000, Math.hypot(plan.route.xs.last(), plan.route.ys.last())))
        if (System.getenv("NWADV_LONG_PLAN_ONLY") != null) return
        GdxNativesLoader.load()
        var last = System.nanoTime(); var lastStage = ""
        val w = WorldBuilder().build(plan) { st, _ -> if (st != lastStage) { val n = System.nanoTime(); println("  %-30s %.0f ms".format(lastStage, (n - last) / 1e6)); last = n; lastStage = st } }
        println("  %-30s %.0f ms".format(lastStage, (System.nanoTime() - last) / 1e6))
        val t2 = System.nanoTime()
        val rt = Runtime.getRuntime(); System.gc()
        println("world: %.0f ms, heap used %d MB, roads %d, props %d, landmarks %d".format((t2 - t1) / 1e6, (rt.totalMemory() - rt.freeMemory()) shr 20,
            w.roads.size, w.ground.scenery?.props?.size ?: -1, w.ground.scenery?.landmarks?.size ?: -1))
    }
}
