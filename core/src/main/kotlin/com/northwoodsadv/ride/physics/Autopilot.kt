package com.northwoodsadv.ride.physics

import com.northwoodsadv.ride.geo.Polyline
import com.northwoodsadv.ride.osm.RoadKind
import com.northwoodsadv.ride.world.Ground
import com.northwoodsadv.ride.world.GroundSample
import com.northwoodsadv.ride.world.Noise
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A sensible rider that follows the route. Used for the "ride it for me" demo mode and to test
 * the physics on real routes: it only uses the same controls the player has.
 */
class Autopilot(private val route: Polyline, private val ground: Ground) {
    /** Where it is along the route (m). */
    var along = 0.0; private set
    private val tmp = DoubleArray(3)
    private val tmp2 = DoubleArray(2)
    private val gs = GroundSample()
    var targetSpeed = 0.0; private set
    private var throttleTrim = 0.0
    /** How it rides: speeds for each kind of road, and how much grip it uses in corners and braking. */
    var style = RidingStyle.STEADY

    /** Group riding: never faster than this (m/s); 0 means stop and wait. */
    var speedCap = Double.MAX_VALUE
    /** Group riding: scales its own idea of a safe speed (a follower closing a gap rides a little quicker). */
    var pace = 1.0
    /** Group riding: metres left of the route line to ride (staggered formation on paved roads). */
    var lateral = 0.0
    private var lateralNow = 0.0

    /** Put back on the route at [s] (moved, not ridden there). */
    fun relocate(s: Double) { along = s; throttleTrim = 0.0; lateralNow = 0.0 }

    fun drive(bike: Motorcycle, assists: Assists, input: RiderInput) {
        route.project(bike.x, bike.y, along - 50, along + 150, tmp2)
        // Nowhere near where it was (a resumed ride, a reset after a crash): find it on the whole route.
        if (tmp2[1] > 30) route.project(bike.x, bike.y, 0.0, Double.MAX_VALUE, tmp2)
        along = tmp2[0]
        val u = bike.forwardSpeed

        // Pure pursuit on the route.
        val look = (4.0 + 1.6 * u).coerceIn(7.0, 35.0)
        route.pointAt(along + look, tmp)
        lateralNow += (lateral - lateralNow) * 0.01
        if (lateralNow != 0.0) { tmp[0] -= sin(tmp[2]) * lateralNow; tmp[1] += cos(tmp[2]) * lateralNow }
        val ang = wrap(atan2(tmp[1] - bike.y, tmp[0] - bike.x) - bike.yaw)
        val curvature = 2 * sin(ang) / look
        val maxLean = atan(0.6 * bike.sampleF.surface.mu)
        val lean = atan(u * u * curvature / Motorcycle.G).coerceIn(-maxLean, maxLean)
        // Same blend the bike uses: lean at speed, bars pointed directly at walking pace.
        val direct = -atan(curvature * bike.spec.wheelbase) / bike.spec.maxSteer
        val leaned = -lean / bike.leanAuthority(assists, u).coerceAtLeast(0.02)
        val w = 1 - Noise.smoothstep(Motorcycle.UPRIGHT_SPEED, Motorcycle.UPRIGHT_SPEED * 2, abs(u))
        input.steer = (leaned * (1 - w) + direct * w).coerceIn(-1.0, 1.0)

        // Speed: road type limit, then curvature and grip ahead with room to brake.
        var v = 30.0
        var d = 0.0
        while (d < 160) {
            val s = along + d
            route.pointAt(s, tmp)
            ground.sample(tmp[0], tmp[1], gs, false)
            val road = if (gs.road >= 0) ground.roads[gs.road] else null
            val mu = gs.surface.mu
            val st = style
            val kindMax = when (road?.spec?.kind) {
                RoadKind.HIGHWAY -> st.highway; RoadKind.MAJOR -> st.major; RoadKind.MINOR -> st.minor; RoadKind.SERVICE -> st.service
                RoadKind.GRAVEL -> st.gravel; RoadKind.CLASS_VI -> st.classVI + st.classVISmooth * (1 - road.spec.roughness); RoadKind.TRAIL -> st.trail
                null -> st.offRoad
            }
            // Picks its way through hero sections at a crawl.
            val hero = if (road != null && road.heroAt(gs.along) != null) st.hero else 99.0
            val k = curvatureAt(s)
            val corner = if (k > 1e-4) sqrt(st.cornerGrip * mu * Motorcycle.G / k) else 99.0
            val limit = minOf(kindMax, corner, hero)
            val brake = st.brakeGrip * mu * Motorcycle.G
            v = min(v, sqrt(limit * limit + 2 * brake * d))
            d += 10
        }
        // Reads the ground ahead on the rough stuff: a sharp ledge or water bar means slowing for it.
        bumpTimer -= 1
        if (bumpTimer <= 0) { bumpTimer = 6; bumpLimit = bumpSpeed(u) }
        v = min(v, bumpLimit)
        targetSpeed = min(max(v * pace, 2.5), speedCap.coerceAtLeast(0.0))
        if (targetSpeed < 0.6 && u < 1.2) {
            // Waiting for the group: stopped on the brakes, feet down.
            throttleTrim = 0.0
            input.throttle = 0.0; input.frontBrake = 0.35; input.rearBrake = 0.2; input.standing = false
            return
        }
        val err = targetSpeed - u
        // Proportional plus a slow integral trim (per call, ~60 Hz), so a small single holds
        // speed on a climb as well as a big twin does.
        // Only while holding a speed: pulling away from a stop it would wind up and overshoot.
        if (abs(err) < 2) throttleTrim = (throttleTrim + err * 0.004).coerceIn(-0.2, 0.6)
        else if (err < 0) throttleTrim = (throttleTrim - 0.01).coerceAtLeast(-0.2)
        input.throttle = (0.2 + throttleTrim + err * 0.25).coerceIn(0.0, 1.0)
        // Rolls off when the front goes light at speed: a floating front wheel can't steer.
        if (u > 8 && bike.fzF < LIGHT_FRONT) input.throttle *= 0.4
        // In the air: off the gas, or the spinning rear wheel lifts the nose.
        if (bike.airborne) input.throttle *= 0.15
        input.frontBrake = if (err < -1.2) ((-err - 1.2) * 0.17).coerceIn(0.0, 0.75) else 0.0
        input.rearBrake = input.frontBrake * 0.5
        val rough = ground.roads.getOrNull(bike.sampleF.road)?.spec?.isClassVI == true || !bike.sampleF.onRoad
        input.standing = rough
    }

    private var bumpTimer = 0
    private var bumpLimit = 99.0
    private val hs = DoubleArray(64)

    /**
     * Speed (m/s) to take the sharpest kick in the ground over the next stretch at: the biggest
     * rise or drop over a metre, less the grade, sets it (a 40 cm water bar at about a walking-plus
     * 3.5 m/s, a 13 cm ledge at 6), with room to brake for it. Paved roads are left alone.
     */
    private fun bumpSpeed(u: Double): Double {
        ground.sample(tmp.also { route.pointAt(along, it) }[0], tmp[1], gs, false)
        val kind = ground.roads.getOrNull(gs.road)?.spec?.kind
        if (kind == RoadKind.HIGHWAY || kind == RoadKind.MAJOR || kind == RoadKind.MINOR) return 99.0
        val step = 0.5
        val n = hs.size
        for (i in 0 until n) { route.pointAt(along + 2 + i * step, tmp); hs[i] = ground.height(tmp[0], tmp[1]) }
        var limit = 99.0
        for (i in 4 until n - 2) {
            val grade = (hs[i] - hs[i - 4]) / 4 // per sample, from the 2 m before
            val kick = abs(hs[i + 2] - hs[i] - 2 * grade) - 0.03
            if (kick <= 0) continue
            val vk = style.bumps * 2.2 / sqrt(kick)
            val dist = 2 + i * step
            limit = min(limit, sqrt(vk * vk + 2 * 0.25 * Motorcycle.G * max(0.0, dist - 3)))
        }
        return limit
    }

    private val pa = DoubleArray(3); private val pb = DoubleArray(3); private val pc = DoubleArray(3)

    /** Curvature (1/m) of the circle through route points 8 m either side of s. */
    private fun curvatureAt(s: Double): Double {
        route.pointAt(s - 8, pa); route.pointAt(s, pb); route.pointAt(s + 8, pc)
        val ax = pb[0] - pa[0]; val ay = pb[1] - pa[1]
        val bx = pc[0] - pb[0]; val by = pc[1] - pb[1]
        val cx = pc[0] - pa[0]; val cy = pc[1] - pa[1]
        val cross = abs(ax * by - ay * bx)
        val den = sqrt((ax * ax + ay * ay) * (bx * bx + by * by) * (cx * cx + cy * cy))
        return if (den < 1e-9) 0.0 else 2 * cross / den
    }

    private fun wrap(a: Double): Double { var d = a; while (d > PI) d -= 2 * PI; while (d < -PI) d += 2 * PI; return d }

    private companion object {
        /** Front wheel load (N) below which the front is all but off the ground. */
        const val LIGHT_FRONT = 350.0
    }
}

/**
 * How briskly the autopilot rides: top speeds (m/s) by kind of road (Class VI from [classVI] on
 * the roughest up to [classVI] + [classVISmooth] on the smoothest), its crawl through hero
 * sections, and the share of the tyres' grip it uses to corner and to brake.
 */
enum class RidingStyle(
    val label: String,
    val highway: Double, val major: Double, val minor: Double, val service: Double, val gravel: Double,
    val classVI: Double, val classVISmooth: Double, val trail: Double, val offRoad: Double, val hero: Double,
    val cornerGrip: Double, val brakeGrip: Double,
    /** How hard it hits ledges and water bars (multiplies the speed it takes them at). */
    val bumps: Double,
) {
    /** The autopilot's own pace (the demo ride and tests). */
    STEADY("Steady", 27.0, 23.0, 19.0, 8.0, 15.0, 3.5, 4.0, 4.0, 6.0, 2.8, 0.3, 0.25, 1.0),
    /** At the speed limits (55, 45, 40 mph), easy in the corners, picking a way through the rough. */
    LEISURELY("Leisurely", 24.6, 20.1, 17.9, 7.0, 12.5, 3.0, 3.0, 3.5, 5.0, 2.4, 0.24, 0.22, 0.75),
    /** Quicker on the straights and the long sweepers, and a good clip on Class VI. */
    SPIRITED("Spirited", 29.0, 26.0, 22.4, 9.0, 17.5, 4.5, 5.0, 5.0, 7.0, 3.2, 0.3, 0.3, 1.0),
    /** Well over the limits, and the Class VI as fast as it goes without falling. */
    QUICK("Quick", 32.5, 29.0, 25.0, 10.0, 19.5, 5.5, 6.5, 6.0, 8.0, 3.6, 0.36, 0.32, 1.12),
}
