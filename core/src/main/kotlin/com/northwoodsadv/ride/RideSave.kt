package com.northwoodsadv.ride

import java.util.Locale

/**
 * A route ridden part way: where the bike was (as latitude/longitude, so it doesn't depend on
 * the map projection), which way it faced, how far along the route and the odometer. [routeHash]
 * identifies the route's settings, so a route made differently starts afresh.
 */
class RideSave(
    val lat: Double, val lon: Double, val heading: Double,
    val along: Double, val odometer: Double, val routeHash: Int,
    /** Time of day (hours), NaN if not saved. */
    val hours: Double = Double.NaN,
    /** Litres in the tank (Adventure mode), NaN if not saved. */
    val fuel: Double = Double.NaN,
) {
    fun format() = String.format(Locale.US, "3;%.7f;%.7f;%.4f;%.1f;%.1f;%d;%.4f;%.3f", lat, lon, heading, along, odometer, routeHash, hours, fuel)

    companion object {
        fun parse(s: String?): RideSave? {
            val f = s?.split(";") ?: return null
            if (!((f.size == 7 && f[0] == "1") || (f.size == 8 && f[0] == "2") || (f.size == 9 && f[0] == "3"))) return null
            return try {
                RideSave(f[1].toDouble(), f[2].toDouble(), f[3].toDouble(), f[4].toDouble(), f[5].toDouble(), f[6].toInt(),
                    if (f.size >= 8) f[7].toDouble() else Double.NaN, if (f.size >= 9) f[8].toDouble() else Double.NaN)
            } catch (_: NumberFormatException) { null }
        }
    }
}
