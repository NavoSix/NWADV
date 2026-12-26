package com.northwoodsadv.ride.physics

import kotlin.math.PI
import kotlin.math.max

/**
 * The fuel in a bike's tank and how fast the engine burns it (Adventure mode).
 *
 * Burn follows a Willans line: the fuel's energy goes on the power the engine makes plus what it
 * loses to its own friction and pumping, which grows with its size and its revs; at a fixed
 * efficiency for the bike, worked out so that a steady cruise in top gear at the maker's speed
 * uses the maker's (or a fair real-world) figure. So it's thirstier revved hard, at full throttle
 * (where the mixture runs rich) and with a big engine idling, and nearly nothing on a closed
 * throttle (the injection cuts fuel on the overrun).
 */
class Fuel(val spec: BikeSpec, litres: Double = spec.fuelTankL) {
    var litres = litres.coerceIn(0.0, spec.fuelTankL)
        set(v) { field = v.coerceIn(0.0, spec.fuelTankL) }
    val capacity get() = spec.fuelTankL
    val fraction get() = litres / spec.fuelTankL
    val onReserve get() = litres <= spec.fuelReserveL
    val empty get() = litres <= 0.0
    /** Burn now (litres an hour), eased so it reads steadily. */
    var litresPerHour = 0.0; private set
    /** Recent consumption (litres per 100 km), averaged over the last 30 km or so; starts at the rated figure. */
    var recentL100 = spec.ratedFuelL100; private set
    /** Litres used this ride. */
    var used = 0.0; private set

    private val efficiency = efficiency(spec)

    /** Burn [dt] seconds' worth for [bike] as it is now, having covered [metres] meanwhile. */
    fun update(dt: Double, bike: Motorcycle, metres: Double) {
        val lps = if (bike.engineFired) flow(spec, efficiency, bike.rpm, bike.engineTorqueOut, bike.engineOpen) else 0.0
        val burn = minOf(litres, lps * dt)
        litres -= burn; used += burn
        litresPerHour += (lps * 3600 - litresPerHour) * minOf(1.0, dt / 1.5)
        if (metres > 0.05) {
            val k = minOf(1.0, metres / AVERAGE_OVER)
            recentL100 += (burn / metres * 100_000 - recentL100) * k
        }
        // A sputter as the last of it sloshes about in the tank, then nothing.
        bike.fuelStarve = when {
            litres <= 0.0 -> 1.0
            litres < SPUTTER -> 0.05 + 0.45 * (1 - litres / SPUTTER)
            else -> 0.0
        }
    }

    /** How far (m) what's left would go at the recent rate. */
    val range get() = litres / max(recentL100, 0.5) * 100_000

    companion object {
        /** Petrol: kg per litre, and joules per kg. */
        const val DENSITY = 0.745
        const val ENERGY = 43.0e6
        /** Below this (litres) the engine starts to cough. */
        const val SPUTTER = 0.15
        /** Distance (m) the recent consumption is averaged over. */
        const val AVERAGE_OVER = 30_000.0
        const val US_GALLON = 3.785411784

        /** Friction and pumping (mean effective pressure, Pa) at [rpm]. */
        private fun fmep(rpm: Double) = 95_000.0 + 18.0 * rpm

        /** Power (W) the engine spends on its own friction and pumping at [rpm]. */
        fun friction(spec: BikeSpec, rpm: Double) = fmep(rpm) * spec.displacementCc * 1e-6 * rpm / 120.0

        /**
         * Fuel flow (litres a second) at [rpm] making [torque] N m at the crank with the throttle
         * [open] (0..1) for an engine of [efficiency].
         */
        fun flow(spec: BikeSpec, efficiency: Double, rpm: Double, torque: Double, open: Double): Double {
            // Shut on the overrun above idle: fuel cut.
            if (open < 0.02 && rpm > spec.idleRpm * 1.25) return 0.0
            val power = max(torque, 0.0) * rpm * 2 * PI / 60
            // Wide open the mixture runs rich for power and to keep the engine cool.
            val rich = 1 + 0.2 * ((open - 0.85) / 0.15).coerceIn(0.0, 1.0)
            return (power + friction(spec, max(rpm, spec.idleRpm * 0.8))) / efficiency * rich / (ENERGY * DENSITY)
        }

        /**
         * The engine's efficiency that makes a steady [BikeSpec.ratedFuelKmh] in top gear on level
         * tarmac use [BikeSpec.ratedFuelL100] (the same drag and rolling resistance as the ride's).
         */
        fun efficiency(spec: BikeSpec): Double {
            val v = spec.ratedFuelKmh / 3.6
            val road = 0.5 * AIR * spec.dragArea * v * v * v + ROLLING * spec.mass * 9.81 * v
            val brake = road / spec.drivelineEfficiency
            val rpm = v / spec.rearRadius * spec.overallRatio(spec.gearRatios.size) * 60 / (2 * PI)
            val fuelPower = spec.ratedFuelL100 * v / 100_000 * DENSITY * ENERGY
            return (brake + friction(spec, rpm)) / fuelPower
        }

        private const val AIR = 1.2
        private const val ROLLING = 0.015
    }
}
