package com.northwoodsadv.ride.geo

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A WGS84 position. Elevation is in metres and NaN when unknown. */
data class GeoPoint(val lat: Double, val lon: Double, val ele: Double = Double.NaN) {
    fun distanceTo(o: GeoPoint): Double {
        val dLat = Math.toRadians(o.lat - lat)
        val dLon = Math.toRadians(o.lon - lon)
        val a = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(lat)) * cos(Math.toRadians(o.lat)) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    companion object {
        const val EARTH_RADIUS = 6_371_008.8
        const val DEG = PI / 180.0
    }
}
