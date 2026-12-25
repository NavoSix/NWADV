package com.northwoodsadv.ride.group

import com.northwoodsadv.ride.geo.Polyline
import com.northwoodsadv.ride.physics.RidingStyle
import com.northwoodsadv.ride.world.Landmark
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RideStopsTest {
    /** 300 km of route with a sight every 2 km, alternating kinds, some too far from the road. */
    private val route = Polyline(DoubleArray(301) { it * 1000.0 }, DoubleArray(301))
    private val kinds = listOf("Scenic view", "Village", "Summit", "Town", "Waterfall", "Boulder", "Scenic view", "Attraction")
    private val sights = (1..149).map { k -> Landmark("Sight $k", kinds[k % kinds.size], k * 2000.0, if (k % 9 == 0) 900.0 else 60.0) }

    @Test fun calmerPacesStopMoreOften() {
        val leisurely = RideStops.plan(route, sights, RidingStyle.LEISURELY, 7)
        val spirited = RideStops.plan(route, sights, RidingStyle.SPIRITED, 7)
        val quick = RideStops.plan(route, sights, RidingStyle.QUICK, 7)
        println("stops in 300 km: leisurely ${leisurely.size}, spirited ${spirited.size}, quick ${quick.size}")
        assertTrue(leisurely.size > 2 * spirited.size && spirited.size > quick.size && quick.isNotEmpty())
        assertTrue(RideStops.plan(route, sights, RidingStyle.STEADY, 7).isEmpty())
        // Quick: scenic views only, and only after a long stretch.
        assertTrue(quick.all { it.kind == "Scenic view" } && quick.first().along >= 60_000)
        assertTrue(spirited.all { it.kind in setOf("Scenic view", "Summit", "Waterfall") })
        for (plan in listOf(leisurely, spirited, quick)) {
            assertTrue(plan.zipWithNext().all { (a, b) -> b.along - a.along >= 4_000 })
            assertTrue(plan.none { it.name.removePrefix("Sight ").toInt() % 9 == 0 }, "too far from the road")
        }
        // Fixed for a route, pace and seed.
        assertEquals(leisurely.map { it.along }, RideStops.plan(route, sights, RidingStyle.LEISURELY, 7).map { it.along })
        // Somewhere unsuitable is skipped.
        assertTrue(RideStops.plan(route, sights, RidingStyle.LEISURELY, 7) { it > 100_000 }.all { it.along > 100_000 })
    }
}
