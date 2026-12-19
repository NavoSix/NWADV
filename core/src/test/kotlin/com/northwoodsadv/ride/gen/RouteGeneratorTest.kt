package com.northwoodsadv.ride.gen

import com.northwoodsadv.ride.osm.RoadKind
import com.northwoodsadv.ride.world.WorldBuilder
import kotlin.math.abs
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
        for (seed in 1L..30L) for (miles in listOf(RouteParams.MIN_MILES, 9.0, RouteParams.MAX_MILES)) {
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
        // Landmarks, a village, and grades each kind of road can climb.
        assertTrue(world.ground.scenery.landmarks.size >= 4)
        assertTrue(world.ground.scenery.props.count { it.kind == com.northwoodsadv.ride.world.PropKind.HOUSE } > 10)
        for (r in world.roads.filter { it.line.length > 150 && it.id > 0 }) {
            val limit = when (r.spec.kind) { RoadKind.HIGHWAY -> 0.10; RoadKind.MINOR -> 0.12; RoadKind.GRAVEL -> 0.15; else -> 0.32 }
            assertTrue(r.maxGrade < limit, "${r.spec.name} (${r.spec.kind}) climbs %.2f".format(r.maxGrade))
        }
    }

    @Test fun settingsTravelAsText() {
        val p = RouteParams(31337, 12.5, 0.2, 0.45, 0.8, 0.3, 0.6, 0.9, 0.1)
        assertEquals(p, RouteParams.decode(p.encode()))
        assertEquals(RouteParams.SAMPLER, RouteParams.decode(RouteParams.SAMPLER.encode()))
        assertEquals(null, RouteParams.decode("garbage"))
        assertNotEquals(p.saveKey, p.copy(hills = 0.5).saveKey)
    }
}
