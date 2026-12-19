package com.northwoodsadv.ride.world

import com.northwoodsadv.ride.gen.RouteParams

/** Development scans pick a route by name: "sampler", or a seed number. */
object TestRoutes {
    fun params(name: String): RouteParams =
        if (name.equals("sampler", ignoreCase = true)) RouteParams.SAMPLER else RouteParams(name.trim().toLong())
}
