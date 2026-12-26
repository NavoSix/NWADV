package com.northwoodsadv.ride.physics

import com.northwoodsadv.ride.bikes.Bikes
import com.northwoodsadv.ride.world.Surface
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FuelTest {
    /** Litres per 100 km riding steadily at [kmh] on level tarmac, short-shifting up to top gear. */
    private fun cruise(spec: BikeSpec, kmh: Double): Double {
        val bike = Motorcycle(spec, TestWorlds.pad(Surface.ASPHALT))
        bike.reset(-2900.0, 0.0, 0.0)
        val fuel = Fuel(spec)
        val rider = TestRider(bike, Assists(autoShift = false))
        val v = kmh / 3.6
        var integral = 0.0
        var shiftWait = 0.0
        fun ride(i: RiderInput) {
            val err = v - bike.forwardSpeed
            integral = (integral + err / 60.0).coerceIn(-2.0, 6.0)
            i.throttle = (0.08 + err * 0.3 + integral * 0.05).coerceIn(0.0, 1.0)
            shiftWait -= 1 / 60.0
            i.shiftUp = shiftWait <= 0 && bike.gear < spec.gearRatios.size && bike.rpm > spec.redlineRpm * 0.42
            if (i.shiftUp) shiftWait = 1.0
            rider.holdHeading(0.0, i)
        }
        rider.run(70.0) { ride(it) }
        val x0 = bike.x; val l0 = fuel.litres
        var lastX = bike.x
        rider.run(60.0) { i -> ride(i); fuel.update(1 / 60.0, bike, bike.x - lastX); lastX = bike.x }
        println("  %s at %.0f km/h: gear %d, %.0f rpm, %.1f km/h".format(spec.name, kmh, bike.gear, bike.rpm, bike.forwardSpeed * 3.6))
        return (l0 - fuel.litres) / (bike.x - x0) * 100_000
    }

    @Test fun cruisingUsesTheRealFigures() {
        for (m in Bikes.all) {
            val s = m.spec
            val eff = Fuel.efficiency(s)
            val l100 = cruise(s, s.ratedFuelKmh)
            println("${m.name}: %.0f l tank, efficiency %.2f, %.2f l/100 km at %.0f km/h (rated %.2f), range %.0f km"
                .format(s.fuelTankL, eff, l100, s.ratedFuelKmh, s.ratedFuelL100, s.fuelTankL / l100 * 100))
            assertTrue(eff in 0.22..0.42, "engine efficiency %.2f".format(eff))
            assertEquals(s.ratedFuelL100, l100, s.ratedFuelL100 * 0.12)
        }
        assertEquals(15.0, Bikes.HIMALAYAN_411.spec.fuelTankL)
        assertEquals(20.0, Bikes.R1250GS.spec.fuelTankL)
    }

    @Test fun fasterAndBiggerIsThirstier() {
        val him = Bikes.HIMALAYAN_411.spec; val gs = Bikes.R1250GS.spec
        val slow = cruise(him, 70.0); val fast = cruise(him, 110.0)
        println("Himalayan: %.2f at 70, %.2f at 110 km/h".format(slow, fast))
        assertTrue(fast > slow * 1.3)
        assertTrue(cruise(gs, 90.0) > cruise(him, 90.0))
        // Idling: a big twin burns more than a small single, both well under a litre an hour.
        val idleHim = Fuel.flow(him, Fuel.efficiency(him), him.idleRpm, 0.0, him.idleThrottle) * 3600
        val idleGs = Fuel.flow(gs, Fuel.efficiency(gs), gs.idleRpm, 0.0, gs.idleThrottle) * 3600
        println("idle: Himalayan %.2f l/h, GS %.2f l/h".format(idleHim, idleGs))
        assertTrue(idleHim in 0.1..0.6 && idleGs in 0.2..1.0 && idleGs > idleHim)
        // Revved hard at full throttle (rich), far more than cruising; nothing shut on the overrun.
        val full = Fuel.flow(gs, Fuel.efficiency(gs), 7500.0, gs.engineTorque(7500.0), 1.0) * 3600
        println("GS flat out at 7,500 rpm: %.1f l/h".format(full))
        assertTrue(full > 25)
        assertEquals(0.0, Fuel.flow(gs, Fuel.efficiency(gs), 5000.0, -20.0, 0.0))
    }

    @Test fun runningDryStopsTheEngine() {
        val spec = Bikes.HIMALAYAN_411.spec
        val bike = Motorcycle(spec, TestWorlds.pad(Surface.ASPHALT))
        bike.reset(-2900.0, 0.0, 0.0)
        val fuel = Fuel(spec, 0.08)
        val rider = TestRider(bike, Assists())
        var lastX = bike.x
        rider.run(400.0) { i -> if (fuel.empty) return@run; i.throttle = 0.4; rider.holdHeading(0.0, i); fuel.update(1 / 60.0, bike, bike.x - lastX); lastX = bike.x }
        assertTrue(fuel.empty)
        assertEquals(1.0, bike.fuelStarve)
        // Full throttle does nothing: it only slows down.
        val u0 = bike.speed
        rider.run(30.0) { i -> i.throttle = 1.0; rider.holdHeading(0.0, i) }
        assertTrue(bike.speed <= maxOf(u0 * 0.7, 0.3), "still going at %.1f m/s (from %.1f) with no fuel".format(bike.speed, u0))
    }
}
