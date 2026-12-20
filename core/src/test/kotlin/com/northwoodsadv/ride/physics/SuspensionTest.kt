package com.northwoodsadv.ride.physics

import com.northwoodsadv.ride.bikes.Bikes
import com.northwoodsadv.ride.terrain.Elevation
import com.northwoodsadv.ride.world.Ground
import com.northwoodsadv.ride.world.Landcover
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The suspension soaks up hits instead of bouncing the bike off them, and the bikes can crawl
 * through rocks on a little throttle (both used to make technical sections near impossible).
 */
class SuspensionTest {
    private val bikes = listOf(Bikes.HIMALAYAN_411, Bikes.R1250GS)
    private val easy get() = Assists().apply { applyDifficulty(Difficulty.EASY) }

    /** Open grass (no road, no woods to throw boulders in the way) over [elev]. */
    private fun grass(elev: Elevation): Ground {
        val ring = doubleArrayOf(-500.0, 500.0, 500.0, -500.0, -500.0) to doubleArrayOf(-500.0, -500.0, 500.0, 500.0, -500.0)
        return Ground(elev, emptyList(), emptyList(), Landcover(listOf(Landcover.Area(Landcover.OPEN, listOf(ring)))))
    }
    private val flat = object : Elevation { override fun height(e: Double, n: Double) = 100.0 }

    @Test fun landingSettlesInsteadOfPogoing() {
        for (bike in bikes) {
            val b = Motorcycle(bike.spec, grass(flat))
            b.reset(0.0, 0.0, 0.0)
            val r = TestRider(b, easy)
            r.run(3.0)
            val rest = b.z
            b.vz = -2.2 // landing from a 25 cm drop
            var up = 0.0; var crossings = 0; var above = false
            r.run(3.0) {
                val d = b.z - rest
                up = maxOf(up, d)
                if ((d > 0.005) != above) { crossings++; above = d > 0.005 }
            }
            println("${bike.shortName} landing: rebound %.0f mm above rest, %d crossings".format(up * 1000, crossings))
            assertTrue(up < 0.07, "${bike.shortName} rebounds %.0f mm".format(up * 1000))
            assertTrue(crossings <= 3, "${bike.shortName} swings $crossings times")
        }
    }

    @Test fun aLittleThrottlePullsAwayAtWalkingPace() {
        for (bike in bikes) {
            val b = Motorcycle(bike.spec, grass(flat))
            b.reset(0.0, 0.0, 0.0)
            val r = TestRider(b, easy)
            r.run(4.0) { it.throttle = 0.2 }
            println("${bike.shortName} on 20%% throttle: %.1f m/s after 4 s at %.0f rpm".format(b.forwardSpeed, b.rpm))
            assertTrue(b.forwardSpeed > 1.5, "${bike.shortName} only %.2f m/s on a fifth of the throttle".format(b.forwardSpeed))
        }
    }

    @Test fun crawlsThroughARockGarden() {
        // Rounded rocks 12-22 cm high every 1.6 m for 25 m.
        val rocks = object : Elevation {
            override fun height(e: Double, n: Double): Double {
                if (e < 20 || e > 45) return 100.0
                val k = Math.floor((e - 20) / 1.6).toInt()
                val c = 20 + k * 1.6 + 0.8; val hgt = 0.12 + 0.10 * ((k * 7919) % 5) / 4.0
                val d = abs(e - c) / 0.35
                return 100.0 + if (d < 1) hgt * sqrt(1 - d * d) else 0.0
            }
        }
        for (bike in bikes) {
            val b = Motorcycle(bike.spec, grass(rocks))
            b.reset(-10.0, 0.0, 0.0)
            val a = easy
            val r = TestRider(b, a)
            val input = RiderInput()
            var t = 0.0; var backs = 0; var wasBack = false
            while (b.x < 47 && t < 60 && b.crash == null) {
                r.holdSpeed(2.5, input); b.update(1 / 60.0, input, a); t += 1 / 60.0
                if (b.x > 19) { val back = b.forwardSpeed < -0.05; if (back && !wasBack) backs++; wasBack = back }
            }
            println("${bike.shortName} rock garden: x=%.1f after %.0f s, %d times rolled back".format(b.x, t, backs))
            assertNull(b.crash)
            assertTrue(b.x >= 47, "${bike.shortName} stuck at x=%.1f".format(b.x))
            assertTrue(backs == 0, "${bike.shortName} rolled back $backs times")
            assertTrue(t < 40, "${bike.shortName} took %.0f s for 25 m of rocks".format(t))
        }
    }
}
