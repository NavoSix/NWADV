package com.northwoodsadv.ride.world

import com.badlogic.gdx.utils.GdxNativesLoader
import com.northwoodsadv.ride.bikes.Bikes
import com.northwoodsadv.ride.group.GroupRide
import com.northwoodsadv.ride.physics.Assists
import com.northwoodsadv.ride.physics.Autopilot
import com.northwoodsadv.ride.physics.Motorcycle
import com.northwoodsadv.ride.physics.RiderInput
import com.northwoodsadv.ride.route.RouteTracker
import org.junit.Test
import kotlin.test.assertTrue

/**
 * A group ride with the autopilot standing in for the player. Slow (builds a world), so it only
 * runs with NWADV_GROUP_TEST=<route>; NWADV_GROUP=<riders>:<player's place>, NWADV_PLAYER_PACE
 * (below 1 for a slow player the leaders must wait for), NWADV_RIDE_SECONDS.
 */
class GroupRideTest {
    @Test fun groupRidesTogether() {
        val routeName = System.getenv("NWADV_GROUP_TEST") ?: return
        GdxNativesLoader.load()
        val world = WorldBuilder().build(TestRoutes.params(routeName)) { _, _ -> }
        System.getenv("NWADV_PROFILE")?.split(",")?.map { it.toDouble() }?.let { (a, b) ->
            val q = DoubleArray(3); var s = a
            while (s < b) { world.route.pointAt(s, q); println("  prof %.2f h=%.3f".format(s, world.ground.height(q[0], q[1]))); s += 0.25 }
            return
        }
        val (n, slot) = (System.getenv("NWADV_GROUP") ?: "4:2").split(":").map { it.toInt() }
        val bike = Motorcycle(Bikes.byId(System.getenv("NWADV_BIKE")).spec, world.ground)
        bike.reset(world.spawnX, world.spawnY, world.spawnHeading)
        val auto = Autopilot(world.route, world.ground).apply { pace = System.getenv("NWADV_PLAYER_PACE")?.toDouble() ?: 1.0 }
        val tracker = RouteTracker(world.route)
        val assists = Assists(); val input = RiderInput()
        val models = (0 until n).map { (if (it % 2 == 0) Bikes.R1250GS else Bikes.HIMALAYAN_411) to null }
        val style = com.northwoodsadv.ride.physics.RidingStyle.valueOf(System.getenv("NWADV_PACE") ?: "LEISURELY")
        auto.style = style
        val group = GroupRide(world.route, world.ground, models, slot, 0.0, style = style, landmarks = world.ground.scenery.landmarks)
        println("route %.1f mi, %d landmarks; %d stops planned: %s".format(world.route.length / 1609.344, world.ground.scenery.landmarks.size, group.stops.size,
            group.stops.joinToString { "%s %s at %.1f mi".format(it.kind, it.name, it.along / 1609.344) }))
        val dt = 1 / 60.0
        var t = 0.0
        group.log = { println("  [%.0f s, player at %.0f] %s".format(t, tracker.along, it)) }
        val maxT = (System.getenv("NWADV_RIDE_SECONDS") ?: "900").toDouble()
        var crashTimer = 0.0; var playerCrashes = 0; var stuck = 0.0; var playerStuck = 0
        val minGap = DoubleArray(n) { Double.MAX_VALUE }; val maxGap = DoubleArray(n)
        val sumGap = DoubleArray(n); val cnt = IntArray(n)
        var nextLog = 0.0
        while (t < maxT && !tracker.finished) {
            // Rides like a person in a group would: holding back from the rider in front.
            auto.speedCap = group.playerCap(tracker.along, bike.forwardSpeed)
            auto.drive(bike, assists, input)
            bike.update(dt, input, assists)
            tracker.update(bike.x, bike.y, dt)
            if (bike.crash != null) {
                crashTimer += dt
                if (crashTimer > 2) {
                    playerCrashes++; crashTimer = 0.0
                    val p = DoubleArray(3); val q = DoubleArray(3)
                    world.route.pointAt((tracker.along - 12).coerceAtLeast(0.0), p); world.route.pointAt(tracker.along - 6, q)
                    bike.reset(p[0], p[1], kotlin.math.atan2(q[1] - p[1], q[0] - p[0]))
                    group.playerRespawned(tracker.along - 12)
                }
            }
            // Stalled on a ledge with nobody holding it up (a person would walk it over): a hop on.
            if (bike.crash == null && bike.speed < 0.4 && auto.speedCap > 2) stuck += dt else stuck = 0.0
            if (stuck > 8) {
                stuck = 0.0; playerStuck++
                val p = DoubleArray(3); val q = DoubleArray(3)
                world.route.pointAt(tracker.along + 6, p); world.route.pointAt(tracker.along + 10, q)
                bike.reset(p[0], p[1], kotlin.math.atan2(q[1] - p[1], q[0] - p[0]))
            }
            group.update(dt, bike, tracker.along)
            System.getenv("NWADV_DEBUG_ALONG")?.split(",")?.map { it.toDouble() }?.let { w ->
                if ((t * 60).toInt() % 6 == 0) for (r in group.riders) if (r.along >= w[0] && r.along < w[1])
                    println("    dbg slot %d s=%.1f u=%.2f cap=%.2f tgt=%.2f thr=%.2f fb=%.2f air=%b pitch=%.3f fzF=%.0f %s %s".format(r.slot, r.along, r.bike.forwardSpeed,
                        r.pilot.speedCap.coerceAtMost(99.0), r.pilot.targetSpeed, r.input.throttle, r.input.frontBrake, r.bike.airborne, r.bike.pitch, r.bike.fzF, r.bike.surfaceF, r.bike.crash ?: ""))
            }
            val g = group.gaps()
            if (t > 30) for ((i, v) in g.withIndex()) if (v != null) {
                minGap[i] = minOf(minGap[i], v); maxGap[i] = maxOf(maxGap[i], v); sumGap[i] += v; cnt[i]++
            }
            if (t >= nextLog) {
                nextLog += 30
                if (System.getenv("NWADV_GROUP_STATE") != null) {
                    println("    player slot %d at %.1f cap %.2f".format(group.playerSlot, tracker.along, auto.speedCap.coerceAtMost(99.0)))
                    for (r in group.riders) println("    slot %d at %.1f u=%.2f cap=%.2f tgt=%.2f %s".format(r.slot, r.along, r.bike.forwardSpeed, r.pilot.speedCap.coerceAtMost(99.0), r.pilot.targetSpeed, r.bike.crash ?: ""))
                }
                println("  t=%4.0f along=%6.0f %5.1f km/h  gaps=%s  speeds=%s".format(t, tracker.along, bike.forwardSpeed * 3.6,
                    g.joinToString(" ") { it?.let { "%.0f".format(it) } ?: "-" },
                    group.riders.joinToString(" ") { "%.0f".format(it.bike.forwardSpeed * 3.6) }))
            }
            t += dt
        }
        println("rode %.0f m in %.0f s; player crashes %d".format(tracker.along, t, playerCrashes))
        for (i in 0 until n) println("  gap %d-%d: min %.1f  mean %.1f  max %.1f m".format(i, i + 1, minGap[i], sumGap[i] / cnt[i].coerceAtLeast(1), maxGap[i]))
        println("average %.1f km/h, player stalled %d, contacts %d".format(tracker.along / t * 3.6, playerStuck, group.contacts))
        for (r in group.riders) println("  rider slot %d (%s): crashes %d, put back %d".format(r.slot, r.model.shortName, r.crashes, r.resets))
        assertTrue(group.riders.all { it.joined }, "everyone rolled out")
    }
}
