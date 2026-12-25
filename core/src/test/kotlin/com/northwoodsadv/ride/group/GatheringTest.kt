package com.northwoodsadv.ride.group

import com.northwoodsadv.ride.bikes.Bikes
import com.northwoodsadv.ride.gen.RouteGenerator
import com.northwoodsadv.ride.gen.RouteParams
import com.northwoodsadv.ride.physics.Motorcycle
import com.northwoodsadv.ride.world.WorldBuilder
import org.junit.Test
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GatheringTest {
    private val world = WorldBuilder().build(RouteGenerator.plan(RouteParams.SAMPLER))
    private val ground = world.ground
    private val route = world.route

    @Test fun everyoneParksInALineAndLinesUpForThePhoto() {
        val marks = ground.scenery.landmarks
        assertTrue(marks.isNotEmpty())
        for (l in marks) {
            val s = route.project(l.x, l.y)[0]
            // The player stopped there, three riders strung out along the road around them.
            val starts = (0..3).map { k -> route.pointAt((s - k * 14.0 + 14).coerceIn(0.0, route.length)).let { doubleArrayOf(it[0], it[1], it[2]) } }
            val slots = listOf(1, 0, 2, 3)
            val g = Gathering(route, ground, l, starts, slots)
            assertEquals(4, g.size)
            for (set in listOf(g.parkBikes, g.photoBikes)) {
                for (i in 0 until 4) for (k in i + 1 until 4)
                    assertTrue(hypot(set[i].x - set[k].x, set[i].y - set[k].y) > 1.6, "${l.name}: bikes $i and $k on top of each other")
            }
            for (b in g.parkBikes) {
                // On the shoulder, not out in the road or off in the woods.
                val c = ground.roadClearance(b.x, b.y)
                assertTrue(c in -0.5..3.0, "${l.name}: parked %.1f m from the road edge".format(c))
                assertTrue(ground.scenery.solidAt(b.x, b.y, 0.8) == null, "${l.name}: parked in something")
            }
            for (r in g.photoRiders + g.photoBikes) assertTrue(ground.scenery.solidAt(r.x, r.y, 0.5) == null, "${l.name}: photo spot in something")
            // The photo is taken looking at the riders (and the sight behind them).
            val cam = g.camera
            val mx = g.photoRiders.map { it.x }.average(); val my = g.photoRiders.map { it.y }.average()
            val toRow = kotlin.math.atan2(my - cam[1], mx - cam[0])
            assertTrue(kotlin.math.abs(Gathering.lerpAngle(cam[3], toRow, 1.0) - cam[3]) < 0.3, "${l.name}: camera looks away from the group")
            println("${l.kind} ${l.name}: focus %.0f m off, photo %.0f m from the bike".format(hypot(g.focusX - l.x, g.focusY - l.y), hypot(mx - starts[0][0], my - starts[0][1])))
        }
    }

    @Test fun theGroupWaitsWhileParkedAndReformsAfter() {
        val start = 2000.0
        val p = route.pointAt(start)
        val me = Motorcycle(Bikes.all.first().spec, ground).apply { reset(p[0], p[1], p[2]) }
        val g = GroupRide(route, ground, Bikes.all.take(3).map { it to null }, 1, start)
        g.park()
        val before = g.riders.map { it.bike.x to it.bike.y }
        repeat(200) { me.update(0.02, com.northwoodsadv.ride.physics.RiderInput(), com.northwoodsadv.ride.physics.Assists()); g.update(0.02, me, start) }
        assertEquals(before, g.riders.map { it.bike.x to it.bike.y }, "nobody moves while parked")
        g.unpark(start)
        assertTrue(!g.parked)
        for (r in g.riders.filter { it.joined }) assertEquals(start + (1 - r.slot) * GroupRide.START_GAP, r.along, 8.0)
    }
}
