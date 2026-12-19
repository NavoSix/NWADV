package com.northwoodsadv.ride.terrain

/** Terrain height in local ENU coordinates. */
interface Elevation {
    fun height(e: Double, n: Double): Double
}

class FlatElevation(private val h: Double = 0.0) : Elevation {
    override fun height(e: Double, n: Double) = h
}
