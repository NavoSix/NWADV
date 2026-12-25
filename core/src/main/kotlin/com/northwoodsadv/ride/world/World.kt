package com.northwoodsadv.ride.world

import com.northwoodsadv.ride.gen.GeneratedTerrain
import com.northwoodsadv.ride.gen.RouteGenerator
import com.northwoodsadv.ride.gen.RouteParams
import com.northwoodsadv.ride.gen.RoutePlan
import com.northwoodsadv.ride.geo.GeoPoint
import com.northwoodsadv.ride.geo.LocalProjection
import com.northwoodsadv.ride.geo.Polyline
import com.northwoodsadv.ride.osm.OsmArea
import com.northwoodsadv.ride.osm.OsmData
import com.northwoodsadv.ride.osm.OsmNode
import com.northwoodsadv.ride.osm.OsmWay
import com.northwoodsadv.ride.osm.RoadClassifier
import com.northwoodsadv.ride.osm.RoadSpec
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Everything needed to ride one generated route. */
class World(
    val name: String,
    val proj: LocalProjection,
    val route: Polyline,
    val ground: Ground,
    val plan: RoutePlan,
    val notes: List<String>,
    val spawnX: Double,
    val spawnY: Double,
    val spawnHeading: Double,
) {
    val roads get() = ground.roads
    val params: RouteParams get() = plan.params
}

/**
 * Builds a [World] from [RouteParams]: lays the route out ([RouteGenerator]), shapes the land
 * around it ([GeneratedTerrain]), then assembles roads, streams, ponds, houses and landmarks.
 * Nothing is downloaded. Runs on a worker thread.
 */
class WorldBuilder {
    fun interface Progress { fun update(stage: String, fraction: Float) }

    fun build(params: RouteParams, progress: Progress = Progress { _, _ -> }): World {
        progress.update("Laying out the route", 0f)
        return build(RouteGenerator.plan(params), progress)
    }

    fun build(plan: RoutePlan, progress: Progress = Progress { _, _ -> }): World {
        val proj = LocalProjection(ORIGIN)
        val route = plan.route
        progress.update("Shaping the land", 0.05f)
        val elevation = GeneratedTerrain(plan) { f -> progress.update("Shaping the land", 0.05f + 0.45f * f) }
        val osm = toOsm(plan, proj)

        progress.update("Building roads", 0.5f)
        val roads = ArrayList<Road>()
        val pieces = ArrayList<Triple<Long, RoadSpec, Polyline>>()
        // Where the route crosses each piece (metres along it).
        val crossroads = ArrayList<List<Double>>()
        for (w in osm.ways) {
            val spec = RoadClassifier.classify(w.tags) ?: continue
            val xs = DoubleArray(w.points.size) { proj.east(w.points[it].lon) }
            val ys = DoubleArray(w.points.size) { proj.north(w.points[it].lat) }
            val at = RouteGenerator.crossroads(w.tags)
            var offset = 0.0
            for (line in Road.splitLong(xs, ys)) {
                if (line.length > 1.0) { pieces += Triple(w.id, spec, line); crossroads += at.map { it - offset }.filter { it >= 0 && it <= line.length } }
                offset += line.length
            }
        }
        val carryOn = continuations(pieces.map { it.third })
        // Each road samples the land along its whole length, which is most of the work of a long
        // route (the land is made as the roads first ask for it), so they're built side by side.
        roads += pieces.indices.toList().parallelStream().map { k ->
            val pc = pieces[k]
            Road(pc.first, pc.second, pc.third, elevation, carryOn[k].first, carryOn[k].second, crossroads[k])
        }.collect(java.util.stream.Collectors.toList())
        Road.connectAll(roads)
        Road.levelCrossings(roads)

        // --- water and land cover ---------------------------------------------------------------
        progress.update("Brooks and ponds", 0.75f)
        val streams = osm.ways.mapNotNull { w ->
            val ww = w["waterway"] ?: return@mapNotNull null
            val width = w["width"]?.toDoubleOrNull() ?: if (ww == "river") 10.0 else 2.5
            val xs = DoubleArray(w.points.size) { proj.east(w.points[it].lon) }
            val ys = DoubleArray(w.points.size) { proj.north(w.points[it].lat) }
            Road.splitLong(xs, ys).map { Stream(it, width, ww == "river") }
        }.flatten().toMutableList()
        devStreams(route, streams)
        streams += HeroSections.streams(roads)
        val areas = osm.areas.mapNotNull { a ->
            val code = Landcover.codeFor(a.tags) ?: return@mapNotNull null
            val rings = (a.outers + a.inners).map { ring ->
                DoubleArray(ring.size) { proj.east(ring[it].lon) } to DoubleArray(ring.size) { proj.north(ring[it].lat) }
            }
            Landcover.Area(code, rings)
        }
        // Buildings, walls, fences, signs and landmarks beside the roads; their lawns, fields and
        // driveways then become part of the ground itself.
        progress.update("Houses, walls and landmarks", 0.9f)
        val sceneryBuilder = SceneryBuilder(Ground(elevation, roads, streams, Landcover(areas)), osm, proj, route)
        val scenery = sceneryBuilder.build()
        roads += sceneryBuilder.driveways
        val ground = Ground(elevation, roads, streams, Landcover(areas + sceneryBuilder.clearings))
        ground.scenery = scenery
        if (System.getProperty("nwadv.dumpScenery") != null) {
            println("scenery: " + scenery.props.groupingBy { it.kind }.eachCount() + " runs " + scenery.runs.groupingBy { it.kind }.eachCount() +
                " junctions ${scenery.junctions.size} landmarks ${scenery.landmarks.size} driveways ${sceneryBuilder.driveways.size}")
            val o = DoubleArray(2)
            for (j in scenery.junctions) { route.project(j.x, j.y, 0.0, Double.MAX_VALUE, o); println("  junction at route %.0f m, %.0f m off: ".format(o[0], o[1]) + j.arms.joinToString { "${it.name}(${it.rank}) %.0f".format(Math.toDegrees(it.heading)) }) }
            for (k in PropKind.values()) scenery.props.filter { it.kind == k }.take(4).forEach { p ->
                route.project(p.x, p.y, 0.0, Double.MAX_VALUE, o); println("  $k at route %.0f m, %.0f m off".format(o[0], o[1]))
            }
            for (f in scenery.props.filter { it.kind == PropKind.WATERFALL }) {
                val c = kotlin.math.cos(f.heading); val sn = kotlin.math.sin(f.heading)
                println("  falls %.1f m planned: ground %s".format(f.h, (-12..12 step 3).joinToString(" ") { "%.1f".format(elevation.height(f.x + c * it, f.y + sn * it)) }))
            }
            for (l in scenery.landmarks) { route.project(l.x, l.y, 0.0, Double.MAX_VALUE, o); println("  landmark ${l.kind} ${l.name} at route %.0f m, %.0f m off".format(o[0], o[1])) }
            for (r in roads) for (h in r.heroes) println("  hero section on ${r.spec.name} at %.0f-%.0f m along it%s".format(h.s0, h.s1, if (h.hasWater) ", with a ford" else ""))
        }

        val tmp = DoubleArray(3)
        route.pointAt(0.0, tmp)
        val ahead = route.pointAt(minOf(25.0, route.length), DoubleArray(3))
        val heading = atan2(ahead[1] - tmp[1], ahead[0] - tmp[0])
        progress.update("Ready", 1f)
        return World(plan.params.title, proj, route, ground, plan, emptyList(), tmp[0], tmp[1], heading)
    }

    companion object {
        /** Where generated routes sit on the globe (for the sun's path and saved positions): the White Mountains. */
        val ORIGIN = GeoPoint(44.05, -71.45)

        /** The plan as map data, in the form the road classifier and scenery builder read. */
        fun toOsm(plan: RoutePlan, proj: LocalProjection): OsmData {
            fun geo(xs: DoubleArray, ys: DoubleArray) = xs.indices.map { proj.toGeo(xs[it], ys[it]) }
            val ways = plan.ways.map { OsmWay(it.id, it.tags, geo(it.xs, it.ys)) }
            val areas = plan.ponds.map { p ->
                val ring = (0..p.radii.size).map { k ->
                    val a = (k % p.radii.size) * 2 * PI / p.radii.size
                    proj.toGeo(p.cx + cos(a) * p.radii[k % p.radii.size], p.cy + sin(a) * p.radii[k % p.radii.size])
                }
                OsmArea(p.id, mapOf("natural" to "water", "name" to p.name), listOf(ring), emptyList())
            }
            val nodes = plan.nodes.map { OsmNode(it.id, it.tags, proj.toGeo(it.x, it.y)) }
            return OsmData(ways, areas, nodes)
        }

        /**
         * For each line, where its road carries on past its start and its end: the line that
         * continues from that end (an endpoint within 1.5 m, heading on within 50 degrees),
         * followed for up to ~90 m across further pieces, as a polyline leading away from the end.
         */
        fun continuations(lines: List<Polyline>): List<Pair<Polyline?, Polyline?>> {
            val cell = 4.0
            val ends = HashMap<Long, MutableList<Int>>() // code = line * 2 + end
            fun key(x: Double, y: Double) = (kotlin.math.floor(x / cell).toLong() shl 32) or (kotlin.math.floor(y / cell).toLong() and 0xffffffffL)
            fun endPt(code: Int): DoubleArray { val l = lines[code / 2]; val k = if (code % 2 == 0) 0 else l.size - 1; return doubleArrayOf(l.xs[k], l.ys[k]) }
            // Heading pointing away from the line at that end (outward).
            fun outward(code: Int): Double {
                val l = lines[code / 2]
                val a = l.pointAt(if (code % 2 == 0) 0.0 else l.length, DoubleArray(3))
                val b = l.pointAt(if (code % 2 == 0) minOf(8.0, l.length) else maxOf(0.0, l.length - 8.0), DoubleArray(3))
                return atan2(a[1] - b[1], a[0] - b[0])
            }
            for (c in 0 until lines.size * 2) { val e = endPt(c); ends.getOrPut(key(e[0], e[1])) { ArrayList() } += c }
            fun next(code: Int): Int? {
                val e = endPt(code); val out = outward(code)
                var best: Int? = null; var bestA = Math.toRadians(50.0)
                for (dx in -1..1) for (dy in -1..1) {
                    val list = ends[key(e[0] + dx * cell, e[1] + dy * cell)] ?: continue
                    for (c in list) {
                        if (c / 2 == code / 2) continue
                        val o = endPt(c)
                        if (kotlin.math.hypot(o[0] - e[0], o[1] - e[1]) > 1.5) continue
                        // Going into the other line from its end is the reverse of its outward heading.
                        var d = (outward(c) + PI) - out
                        while (d > PI) d -= 2 * PI; while (d < -PI) d += 2 * PI
                        if (abs(d) < bestA) { bestA = abs(d); best = c }
                    }
                }
                return best
            }
            fun walk(code: Int): Polyline? {
                val xs = ArrayList<Double>(); val ys = ArrayList<Double>()
                val e = endPt(code); xs += e[0]; ys += e[1]
                var at = next(code) ?: return null
                var len = 0.0; var hops = 0
                while (hops < 4 && len < 90.0) {
                    val l = lines[at / 2]
                    val idx = if (at % 2 == 0) (0 until l.size) else (l.size - 1 downTo 0)
                    for (k in idx) {
                        val dl = kotlin.math.hypot(l.xs[k] - xs.last(), l.ys[k] - ys.last())
                        if (dl < 1e-6) continue
                        xs += l.xs[k]; ys += l.ys[k]; len += dl
                        if (len > 90.0) break
                    }
                    hops++
                    at = next(at xor 1) ?: break
                }
                return if (xs.size >= 2) Polyline(xs.toDoubleArray(), ys.toDoubleArray()) else null
            }
            return lines.indices.map { walk(it * 2) to walk(it * 2 + 1) }
        }

        /**
         * Development: system property nwadv.devStreams = comma-separated route distances, each
         * gets a straight 3 m stream across the route (for checking fords without map data).
         */
        fun devStreams(route: Polyline, out: MutableList<Stream>) {
            val at = System.getProperty("nwadv.devStreams") ?: return
            val p = DoubleArray(3)
            for (s in at.split(",").mapNotNull { it.trim().toDoubleOrNull() }) {
                route.pointAt(s, p)
                val lx = -kotlin.math.sin(p[2]); val ly = kotlin.math.cos(p[2])
                val xs = DoubleArray(25) { p[0] + lx * (it - 12) * 5.0 }; val ys = DoubleArray(25) { p[1] + ly * (it - 12) * 5.0 }
                out += Stream(Polyline(xs, ys), 3.0, false)
            }
        }

    }
}
