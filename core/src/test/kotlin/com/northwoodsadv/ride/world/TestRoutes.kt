package com.northwoodsadv.ride.world

import com.northwoodsadv.ride.gen.RouteParams

/** Development scans pick a route by name: "sampler", or a seed number. */
object TestRoutes {
    fun params(name: String): RouteParams =
        when {
            name.equals("sampler", ignoreCase = true) -> RouteParams.SAMPLER
            // "seed:miles[:loop]", e.g. 42:12:loop
            ':' in name -> name.split(':').let { p -> RouteParams(p[0].trim().toLong(), miles = p[1].toDouble(), loop = p.getOrNull(2) == "loop") }
            else -> RouteParams(name.trim().toLong())
        }
}
