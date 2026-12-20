package com.northwoodsadv.ride.gen

import com.northwoodsadv.ride.osm.RoadKind
import com.northwoodsadv.ride.world.WorldBuilder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RouteGeneratorTest {
    @Test fun sameSettingsSameRoute() {
        val p = RouteParams(4242, miles = 8.0)
        val a = RouteGenerator.plan(p); val b = RouteGenerator.plan(p)
        assertTrue(a.route.xs.contentEquals(b.route.xs) && a.route.ys.contentEquals(b.route.ys))
        assertEquals(a.legs.map { it.name }, b.legs.map { it.name })
        assertEquals(a.ways.size, b.ways.size)
        assertEquals(a.nodes.map { it.tags["name"] }, b.nodes.map { it.tags["name"] })
        val c = RouteGenerator.plan(p.copy(seed = 4243))
        assertNotEquals(a.route.xs.last(), c.route.xs.last())
    }

    @Test fun routesAreTheLengthAskedForAndKeepClearOfThemselves() {
        var crossings = 0; var total = 0
        for (seed in 1L..30L) for (miles in listOf(RouteParams.MIN_MILES, 9.0, 30.0)) {
            val p = RouteParams(seed, miles, twists = (seed % 5) / 4.0, classVI = (seed % 4) / 3.0)
            val plan = RouteGenerator.plan(p)
            total++
            assertTrue(abs(plan.route.length - p.meters) < 80, "seed $seed: %.0f m of %.0f".format(plan.route.length, p.meters))
            // Points more than 400 m apart along the route stay at least 25 m apart on the ground.
            val r = plan.route
            var close = false
            for (i in 0 until r.size step 4) for (j in i + 80 until r.size step 4)
                if (hypot(r.xs[i] - r.xs[j], r.ys[i] - r.ys[j]) < 25) { close = true; break }
            if (close) crossings++
        }
        assertTrue(crossings <= total / 30, "$crossings of $total routes come back across themselves")
    }

    @Test fun sharesAndSlidersDoWhatTheySay() {
        val p = RouteParams(77, miles = 14.0, pavement = 0.5, classVI = 0.3)
        val plan = RouteGenerator.plan(p)
        val paved = plan.lengthOf(LegKind.HIGHWAY) + plan.lengthOf(LegKind.PAVED)
        assertEquals(0.5, paved / plan.route.length, 0.06)
        assertEquals(0.3, plan.lengthOf(LegKind.CLASS_VI) / plan.route.length, 0.06)
        assertEquals(0.2, plan.lengthOf(LegKind.GRAVEL) / plan.route.length, 0.06)

        val allPaved = RouteGenerator.plan(RouteParams(5, miles = 6.0, pavement = 1.0, classVI = 0.0))
        assertTrue(allPaved.legs.all { it.kind.paved })
        val allDirt = RouteGenerator.plan(RouteParams(5, miles = 6.0, pavement = 0.0, classVI = 1.0))
        assertTrue(allDirt.legs.all { it.kind == LegKind.CLASS_VI })

        val dry = RouteGenerator.plan(RouteParams(9, miles = 10.0, water = 0.0))
        assertTrue(dry.ways.none { it.tags["waterway"] != null } && dry.ponds.isEmpty())
        val wet = RouteGenerator.plan(RouteParams(9, miles = 10.0, water = 1.0))
        assertTrue(wet.waterCrossings >= 6 && wet.ponds.isNotEmpty(), "${wet.waterCrossings} crossings, ${wet.ponds.size} ponds")

        val remote = RouteGenerator.plan(RouteParams(9, miles = 10.0, villages = 0.0, hills = 0.0))
        assertTrue(remote.ways.none { it.tags["highway"] == "residential" } && remote.nodes.isEmpty())
        val flat = RouteGenerator.plan(RouteParams(9, miles = 10.0, hills = 0.0))
        val hilly = RouteGenerator.plan(RouteParams(9, miles = 10.0, hills = 1.0))
        assertTrue(hilly.climb > flat.climb * 3 + 50, "climb flat %.0f, hilly %.0f".format(flat.climb, hilly.climb))
    }

    @Test fun samplerHasEveryKindOfRoad() {
        val plan = RouteGenerator.plan(RouteParams.SAMPLER)
        assertEquals(5 * RouteParams.MILE, plan.route.length, 80.0)
        val kinds = plan.legs.map { it.kind }.toSet()
        assertTrue(LegKind.GRAVEL in kinds && LegKind.CLASS_VI in kinds && kinds.any { it.paved }, "legs: $kinds")
        assertTrue(plan.bridges > 0, "a river under a bridge")
        val world = WorldBuilder().build(plan)
        val roadKinds = world.roads.filter { it.id > 0 }.map { it.spec.kind }.toSet()
        assertTrue(roadKinds.containsAll(listOf(RoadKind.HIGHWAY, RoadKind.GRAVEL, RoadKind.CLASS_VI)), "roads: $roadKinds")
        // Hero sections on its Class VI road, and a ford.
        val heroes = world.roads.filter { it.spec.kind == RoadKind.CLASS_VI }.flatMap { it.heroes }
        assertTrue(heroes.size >= 2, "${heroes.size} hero sections")
        assertTrue(world.ground.streams.isNotEmpty())
        // A village and some sights marked (and only those), and grades each kind of road can climb.
        val marks = world.ground.scenery.landmarks
        assertTrue(marks.size >= 3 && marks.any { it.kind == "Village" }, "landmarks: ${marks.map { it.kind }}")
        assertTrue(world.ground.scenery.props.count { it.kind == com.northwoodsadv.ride.world.PropKind.HOUSE } > 10)
        for (r in world.roads.filter { it.line.length > 150 && it.id > 0 }) {
            val limit = when (r.spec.kind) { RoadKind.HIGHWAY -> 0.10; RoadKind.MINOR -> 0.12; RoadKind.GRAVEL -> 0.15; else -> 0.32 }
            assertTrue(r.maxGrade < limit, "${r.spec.name} (${r.spec.kind}) climbs %.2f".format(r.maxGrade))
        }
    }

    @Test fun longRoutesAreTheLengthAskedFor() {
        for (loop in listOf(false, true)) {
            val p = RouteParams(500, RouteParams.MAX_MILES, loop = loop)
            val t0 = System.nanoTime()
            val plan = RouteGenerator.plan(p)
            val ms = (System.nanoTime() - t0) / 1e6
            val ratio = plan.route.length / p.meters
            if (loop) assertTrue(ratio in 0.9..1.2, "loop %.3f of the length".format(ratio))
            else assertEquals(1.0, ratio, 0.002)
            assertTrue(selfCrossing(plan.route, loop) == null, "500 mi loop=$loop comes back across itself at ${selfCrossing(plan.route, loop)}")
            // Towns along the way, and a highway now and then.
            assertTrue(plan.nodes.count { it.tags["place"] == "town" } >= 10, "${plan.nodes.count { it.tags["place"] == "town" }} towns")
            assertTrue(plan.legs.count { it.kind == LegKind.HIGHWAY } >= 8)
            assertTrue(ms < 5000, "planning took %.0f ms".format(ms))
        }
    }

    @Test fun loopsEndWhereTheyBegan() {
        for (seed in 1L..12L) for (miles in listOf(3.0, 25.0, 120.0)) {
            val p = RouteParams(seed * 101, miles, loop = true, twists = (seed % 5) / 4.0, classVI = (seed % 4) / 3.0)
            val plan = RouteGenerator.plan(p)
            val r = plan.route
            assertEquals(0.0, hypot(r.xs.last() - r.xs[0], r.ys.last() - r.ys[0]), 1e-6, "seed ${p.seed} $miles mi")
            // Coming home the way it set out, and at the height it started.
            val a = r.pointAt(r.length - 3); val b = r.pointAt(3.0)
            assertTrue(abs(atan2(sin(b[2] - a[2]), cos(b[2] - a[2]))) < 0.3, "seed ${p.seed} $miles mi comes in at an angle")
            assertEquals(plan.profile.first(), plan.profile.last(), 0.5)
            assertTrue(r.length / p.meters in 0.88..1.2, "seed ${p.seed} $miles mi: %.3f of the length".format(r.length / p.meters))
            assertTrue(selfCrossing(r, true) == null, "seed ${p.seed} $miles mi loop comes back across itself at ${selfCrossing(r, true)}")
        }
    }

    @Test fun onlyTownsAndSightsAreMarkedAndTheyreSpreadOut() {
        for (seed in listOf(3L, 48213L, 90001L)) {
            val plan = RouteGenerator.plan(RouteParams(seed, 60.0, villages = 1.0, water = 1.0, hills = 1.0))
            val marked = plan.nodes.filter { it.tags[RouteGenerator.MARKER] == "yes" }
            assertTrue(marked.size >= 8, "${marked.size} marked")
            for (n in marked) assertTrue(n.tags["place"] != null || n.tags["natural"] in setOf("peak", "stone") ||
                n.tags["waterway"] == "waterfall" || n.tags["tourism"] == "viewpoint", "marked: ${n.tags}")
            // Churches, stores, markers and towers are there, just not marked.
            assertTrue(plan.nodes.any { it.tags["amenity"] == "place_of_worship" && it.tags[RouteGenerator.MARKER] == null })
            val along = marked.map { plan.route.project(it.x, it.y)[0] }.sorted()
            for (i in 1 until along.size) assertTrue(along[i] - along[i - 1] > 990, "marks %.0f m apart".format(along[i] - along[i - 1]))
        }
    }

    /** Where a route comes within 25 m of itself more than 400 m further on (but not a loop's ends meeting), or null. */
    private fun selfCrossing(r: com.northwoodsadv.ride.geo.Polyline, loop: Boolean): String? {
        val grid = HashMap<Long, MutableList<Int>>()
        fun k(x: Double, y: Double) = (Math.floorDiv(x.toLong(), 30L) shl 32) or (Math.floorDiv(y.toLong(), 30L) and 0xffffffffL)
        for (i in 0 until r.size step 2) grid.getOrPut(k(r.xs[i], r.ys[i])) { ArrayList() } += i
        for (i in 0 until r.size step 2) {
            val cx = Math.floorDiv(r.xs[i].toLong(), 30L); val cy = Math.floorDiv(r.ys[i].toLong(), 30L)
            for (a in -1..1) for (b in -1..1) for (j in grid[((cx + a) shl 32) or ((cy + b) and 0xffffffffL)] ?: continue) {
                if (r.cum[j] - r.cum[i] < 400) continue
                if (loop && r.cum[i] < 600 && r.length - r.cum[j] < 600) continue
                if (hypot(r.xs[i] - r.xs[j], r.ys[i] - r.ys[j]) < 25) return "%.0f m and %.0f m".format(r.cum[i], r.cum[j])
            }
        }
        return null
    }

    @Test fun settingsTravelAsText() {
        val p = RouteParams(31337, 12.5, 0.2, 0.45, 0.8, 0.3, 0.6, 0.9, 0.1)
        assertEquals(p, RouteParams.decode(p.encode()))
        assertEquals(RouteParams.SAMPLER, RouteParams.decode(RouteParams.SAMPLER.encode()))
        assertEquals(null, RouteParams.decode("garbage"))
        assertNotEquals(p.saveKey, p.copy(hills = 0.5).saveKey)
        val loop = p.copy(loop = true, miles = 420.0)
        assertEquals(loop, RouteParams.decode(loop.encode()))
        assertNotEquals(p.saveKey, p.copy(loop = true).saveKey)
        // Settings saved before loops came in still read back (as one-way routes).
        val v1 = "1;31337;12.50;0.200;0.450;0.800;0.300;0.600;0.900;0.100;"
        assertEquals(p, RouteParams.decode(v1))
    }
}
