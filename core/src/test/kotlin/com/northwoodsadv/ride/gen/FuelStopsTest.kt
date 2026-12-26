package com.northwoodsadv.ride.gen

import com.badlogic.gdx.utils.GdxNativesLoader
import com.northwoodsadv.ride.world.WorldBuilder
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertTrue

class FuelStopsTest {
    private fun along(plan: RoutePlan, x: Double, y: Double): Double {
        val o = DoubleArray(2); plan.route.project(x, y, 0.0, Double.MAX_VALUE, o); return o[0]
    }

    @Test fun gasStationsOnlyOnPavedRoadsAndNeverTooFarApart() {
        var stations = 0
        for (seed in 1L..24L) {
            val plan = RouteGenerator.plan(RouteParams(seed * 37, miles = if (seed % 3 == 0L) 300.0 else 80.0, villages = 0.7, pavement = 0.5, classVI = 0.15, loop = seed % 2 == 0L))
            val fuel = plan.nodes.filter { it.tags["amenity"] == "fuel" }
            stations += fuel.size
            val at = fuel.map { along(plan, it.x, it.y) }.sorted()
            for ((k, n) in fuel.withIndex()) {
                val s = along(plan, n.x, n.y)
                val leg = plan.legs.first { s >= it.s0 - 1 && s <= it.s1 + 1 }
                assertTrue(leg.kind.paved, "seed $seed: ${n.tags["name"]} on ${leg.kind}")
                assertTrue(n.tags["name"]!!.isNotBlank())
            }
            // Never longer than the gap between stations where there was paved road to put one on.
            val paved = plan.legs.filter { it.kind.paved && it.length > 200 }
            val stops = listOf(0.0) + at + listOf(plan.route.length)
            for ((a, b) in stops.zipWithNext()) if (b - a > RouteGenerator.FUEL_GAP * 1.1)
                assertTrue(paved.none { it.s1 > a + 2000 && it.s0 < b - 2000 }, "seed $seed: %.0f km without fuel from %.0f km".format((b - a) / 1000, a / 1000))
            println("seed ${seed * 37}: %.0f km, %d stations at %s".format(plan.route.length / 1000, fuel.size, at.joinToString { "%.0f".format(it / 1000) }))
        }
        assertTrue(stations > 20)
    }

    @Test fun stationsAreBuiltWithPumpsToPullUpTo() {
        GdxNativesLoader.load()
        val p = RouteParams(4141, miles = 120.0, villages = 1.0, pavement = 1.0, classVI = 0.0)
        val world = WorldBuilder().build(p) { _, _ -> }
        val sc = world.ground.scenery
        println("fuel stops: " + sc.fuelStops.joinToString { "%s $%.2f".format(it.name, it.price) })
        assertTrue(sc.fuelStops.isNotEmpty())
        for (f in sc.fuelStops) {
            val o = DoubleArray(2); world.route.project(f.x, f.y, 0.0, Double.MAX_VALUE, o)
            assertTrue(o[1] < 40, "${f.name} is %.0f m off the route".format(o[1]))
            assertTrue(world.ground.scenery.solidAt(f.x, f.y, 0.4) == null, "${f.name}: the pull-up spot is blocked")
            val pumps = sc.props.count { it.kind == com.northwoodsadv.ride.world.PropKind.FUEL_PUMP && hypot(it.x - f.x, it.y - f.y) < 8 }
            assertTrue(pumps == 2, "${f.name}: $pumps pumps")
        }
    }
}
