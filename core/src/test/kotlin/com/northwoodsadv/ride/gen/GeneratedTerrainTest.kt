package com.northwoodsadv.ride.gen

import java.util.Random
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeneratedTerrainTest {
    private val plan = RouteGenerator.plan(RouteParams(2718, miles = 12.0, water = 1.0, hills = 0.8))

    /** Land made a tile at a time comes out the same whichever order it's asked for in. */
    @Test fun tilesAreTheSameWhicheverWayYouGetThere() {
        val a = GeneratedTerrain(plan); val b = GeneratedTerrain(plan)
        val rng = Random(3)
        val pts = List(3000) { val k = rng.nextInt(plan.route.size); doubleArrayOf(plan.route.xs[k] + rng.nextGaussian() * 900, plan.route.ys[k] + rng.nextGaussian() * 900) }
        val ha = pts.map { a.height(it[0], it[1]) }
        val hb = pts.reversed().map { b.height(it[0], it[1]) }.reversed()
        for (i in pts.indices) assertEquals(ha[i], hb[i], 1e-9)
    }

    /** No steps where one tile meets the next. */
    @Test fun noSeamsBetweenTiles() {
        val t = GeneratedTerrain(plan)
        val edge = 1000.0 // tiles are a kilometre square, from the origin
        var worst = 0.0
        for (k in -6..6) for (j in 0 until 200) {
            val y = j * 7.3 - 700
            val x = k * edge
            val step = abs(t.height(x + 0.01, y) - t.height(x - 0.01, y))
            worst = maxOf(worst, step)
            val stepY = abs(t.height(y, x + 0.01) - t.height(y, x - 0.01))
            worst = maxOf(worst, stepY)
        }
        assertTrue(worst < 0.05, "a %.3f m step at a tile edge".format(worst))
    }
}
