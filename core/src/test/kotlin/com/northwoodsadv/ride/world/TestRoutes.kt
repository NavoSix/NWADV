package com.northwoodsadv.ride.world

import com.northwoodsadv.ride.gen.RouteParams

/** Development scans pick a route by name: "sampler", or a seed number. */
object TestRoutes {
    fun params(name: String): RouteParams =
        when {
            name.equals("sampler", ignoreCase = true) -> RouteParams.SAMPLER
            // "seed:miles[:loop][:vi=<Class VI share>]", e.g. 42:12:loop or 7:10:vi=0.8
            ':' in name -> name.split(':').let { p ->
                val vi = p.firstOrNull { it.startsWith("vi=") }?.substring(3)?.toDouble()
                RouteParams(p[0].trim().toLong(), miles = p[1].toDouble(), loop = "loop" in p).let { if (vi != null) it.copy(classVI = vi) else it }
            }
            else -> RouteParams(name.trim().toLong())
        }
}
