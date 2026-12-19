package com.northwoodsadv.ride.gen

import com.northwoodsadv.ride.geo.Polyline
import com.northwoodsadv.ride.world.Noise
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** What a stretch of the generated route is. */
enum class LegKind(val label: String) {
    HIGHWAY("Highway"), PAVED("Paved road"), GRAVEL("Gravel road"), CLASS_VI("Class VI road");

    val paved get() = this == HIGHWAY || this == PAVED
}

/** One named road the route follows, from [s0] to [s1] along it. */
class Leg(val kind: LegKind, val name: String, val s0: Double, val s1: Double) {
    val length get() = s1 - s0
}

/** A way of the generated map (a road or a waterway): OSM-style tags and a line in local metres. */
class GenWay(val id: Long, val tags: Map<String, String>, val xs: DoubleArray, val ys: DoubleArray)

/** A pond: an irregular ring around ([cx], [cy]) of [radii] at even angles. */
class GenPond(val id: Long, val name: String, val cx: Double, val cy: Double, val radii: DoubleArray) {
    fun radiusAt(angle: Double): Double {
        val n = radii.size
        val f = ((angle / (2 * PI)) % 1.0 + 1.0) % 1.0 * n
        val i = floor(f).toInt() % n; val t = f - floor(f)
        return radii[i] * (1 - t) + radii[(i + 1) % n] * t
    }
    val maxRadius get() = radii.max()
}

/** A tagged point: a church, a store, a viewpoint, a boulder, a fire tower, falls. */
class GenNode(val id: Long, val tags: Map<String, String>, val x: Double, val y: Double)

/** Ground lowered below a viewpoint: a hollow [depth] metres deep, [radius] across. */
class GenDip(val x: Double, val y: Double, val radius: Double, val depth: Double)

/**
 * A generated route laid out on the map: the line ridden, the named roads along it, the roads
 * branching off, brooks, rivers, ponds and landmarks, and the planned height of the route.
 * Cheap to make (it's what the generator screen previews); [GeneratedTerrain] turns it into
 * hills and valleys and [com.northwoodsadv.ride.world.WorldBuilder] into a world to ride.
 */
class RoutePlan(
    val params: RouteParams,
    val route: Polyline,
    val legs: List<Leg>,
    /** Planned height of the route every [RouteGenerator.STEP] metres along it. */
    val profile: DoubleArray,
    val ways: List<GenWay>,
    val ponds: List<GenPond>,
    val nodes: List<GenNode>,
    val dips: List<GenDip>,
) {
    fun heightAt(s: Double): Double {
        val f = (s / RouteGenerator.STEP).coerceIn(0.0, (profile.size - 1).toDouble())
        val i = floor(f).toInt().coerceAtMost(profile.size - 2).coerceAtLeast(0)
        if (profile.size < 2) return profile.firstOrNull() ?: 0.0
        return profile[i] + (profile[i + 1] - profile[i]) * (f - i)
    }

    fun legAt(s: Double) = legs.firstOrNull { s < it.s1 } ?: legs.last()

    /** Metres of each [LegKind]. */
    fun lengthOf(kind: LegKind) = legs.filter { it.kind == kind }.sumOf { it.length }

    /** Total climbing (m). */
    val climb: Double get() { var c = 0.0; for (i in 1 until profile.size) c += max(0.0, profile[i] - profile[i - 1]); return c }

    val waterCrossings get() = ways.count { it.tags["waterway"] != null }
    val bridges get() = ways.count { it.tags["bridge"] != null }
}

/**
 * Lays out a route from [RouteParams]. Everything comes from the seed, so the same parameters
 * always make the same route.
 *
 * The route is a string of named roads ("legs"): out along pavement, onto gravel, into the
 * Class VI, and back out, in the proportions the sliders ask for (a long route goes round that
 * cycle more than once). Where it turns from one road onto the next, the road it leaves carries
 * on past the junction. Roads bend more the rougher they are, and wander with the land; the
 * route keeps clear of itself. Villages put side roads (and so houses and farms) along the
 * maintained roads, with a church, a store and a historical marker; brooks cross the route
 * (fords on the Class VI, culverts elsewhere, now and then a river under a bridge, sometimes a
 * covered one); ponds lie off to the side; and there are overlooks, glacial erratics, falls
 * and a fire tower to find.
 */
object RouteGenerator {
    const val STEP = 5.0
    private const val TRIES = 24

    fun plan(p: RouteParams): RoutePlan {
        for (attempt in 0 until TRIES) {
            val b = Planner(p, attempt)
            if (b.walk()) return b.finish()
        }
        error("unreachable: the last try always lays the route out")
    }

    private class Planner(val p: RouteParams, val attempt: Int) {
        val rng = Random(p.seed * 7919 + attempt * 104729L)
        val seed = (p.seed xor (p.seed ushr 32)).toInt() * 31 + attempt
        val names = Names(Random(p.seed * 31 + 17))

        // The route, every STEP metres.
        val xs = ArrayList<Double>(); val ys = ArrayList<Double>(); val hd = ArrayList<Double>()
        val legs = ArrayList<Leg>()
        val legTags = ArrayList<Map<String, String>>()
        val ways = ArrayList<GenWay>()
        val ponds = ArrayList<GenPond>()
        val nodes = ArrayList<GenNode>()
        val dips = ArrayList<GenDip>()
        private var nextId = 1L
        fun id() = nextId++

        /** Everything laid out so far, for keeping roads, streams and ponds apart. */
        private val occ = HashMap<Long, MutableList<DoubleArray>>()
        private val routeOcc = HashMap<Long, MutableList<Int>>()
        private fun key(x: Double, y: Double) = (floor(x / CELL).toLong() shl 32) or (floor(y / CELL).toLong() and 0xffffffffL)
        private fun occupy(x: Double, y: Double, tag: Double) { occ.getOrPut(key(x, y)) { ArrayList() } += doubleArrayOf(x, y, tag) }

        /** Nearest occupied point to (x, y) within [r], skipping [ignore] tags; its distance or [r]. */
        private fun clearance(x: Double, y: Double, r: Double, ignore: Double = Double.NaN): Double {
            var best = r
            val c = (r / CELL).toInt() + 1
            val cx = floor(x / CELL).toLong(); val cy = floor(y / CELL).toLong()
            for (i in -c..c) for (j in -c..c) {
                val list = occ[((cx + i) shl 32) or ((cy + j) and 0xffffffffL)] ?: continue
                for (q in list) {
                    if (q[2] == ignore) continue
                    val d = hypot(q[0] - x, q[1] - y)
                    if (d < best) best = d
                }
            }
            return best
        }

        // --- the route ------------------------------------------------------------------------

        /** The legs to ride: (kind, length), pavement out, gravel, Class VI, gravel, pavement back. */
        private fun legPlan(): List<Pair<LegKind, Double>> {
            val sh = p.shares; val len = p.meters
            val cycles = max(1, (len / 14_000).roundToInt())
            val raw = ArrayList<Pair<LegKind, Double>>()
            for (c in 0 until cycles) {
                val share = len / cycles
                val pa = sh[0] * share * (0.4 + 0.2 * rng.nextDouble()); val pb = sh[0] * share - pa
                val ga = sh[1] * share * (0.4 + 0.2 * rng.nextDouble()); val gb = sh[1] * share - ga
                raw += LegKind.PAVED to pa; raw += LegKind.GRAVEL to ga; raw += LegKind.CLASS_VI to sh[2] * share
                raw += LegKind.GRAVEL to gb; raw += LegKind.PAVED to pb
            }
            // Merge neighbours of a kind, and fold slivers into the leg before.
            val merged = ArrayList<Pair<LegKind, Double>>()
            for ((k, l) in raw) {
                if (l <= 0.0) continue
                if (merged.isNotEmpty() && merged.last().first == k) merged[merged.size - 1] = k to merged.last().second + l
                else merged += k to l
            }
            val out = ArrayList<Pair<LegKind, Double>>()
            for ((k, l) in merged) {
                if (l < MIN_LEG && out.isNotEmpty()) { out[out.size - 1] = out.last().first to out.last().second + l; continue }
                out += k to l
            }
            if (out.size > 1 && out[0].second < MIN_LEG) { out[1] = out[1].first to out[1].second + out[0].second; out.removeAt(0) }
            // The longest paved leg is a highway (a ride sets out from, or comes back to, a main road).
            val longest = out.withIndex().filter { it.value.first == LegKind.PAVED }.maxByOrNull { it.value.second }
            if (longest != null && longest.value.second >= 1000) out[longest.index] = LegKind.HIGHWAY to longest.value.second
            // Long legs become two roads with a junction between.
            val split = ArrayList<Pair<LegKind, Double>>()
            for ((k, l) in out) {
                val limit = if (k == LegKind.CLASS_VI) 3800.0 else 4500.0
                val n = max(1, (l / limit).toInt() + if (l > limit) 1 else 0).coerceAtMost(8)
                repeat(n) { split += k to l / n }
            }
            return split
        }

        fun walk(): Boolean {
            val plan = legPlan()
            var x = 0.0; var y = 0.0
            var th = rng.nextDouble() * 2 * PI
            // The way the route is heading overall: it changes at each junction, zig-zagging about
            // the direction it set out in so it keeps making ground instead of coming round on itself.
            val home = th
            var dir = th
            var s = 0.0
            xs += x; ys += y; hd += th
            for ((li, pl) in plan.withIndex()) {
                val (kind, length) = pl
                val name = names.road(kind)
                val tags = roadTags(kind, name)
                if (li > 0) {
                    // The road we leave carries on past the junction; we turn onto the next one.
                    stub(x, y, th, legs.last().kind, legTags.last())
                    val mag = PI / 4 + rng.nextDouble() * PI * 0.33
                    val off = wrap(dir - home)
                    val sign = if (abs(off) > PI / 4) -Math.signum(off) else if (rng.nextBoolean()) 1.0 else -1.0
                    th += sign * mag
                    dir = wrap(dir + sign * mag * 0.8)
                }
                val s0 = s
                val legSeed = seed + li * 101
                var t = 0.0
                while (t < length) {
                    // Bends: the road weaves about the way it's going, rougher roads more widely and
                    // more often, and never tighter than its kind allows.
                    val (kmax, wl, amp) = when (kind) {
                        LegKind.HIGHWAY -> Triple(1 / 300.0, 520.0, 0.35); LegKind.PAVED -> Triple(1 / 110.0, 260.0, 0.7)
                        LegKind.GRAVEL -> Triple(1 / 60.0, 170.0, 0.9); LegKind.CLASS_VI -> Triple(1 / 28.0, 95.0, 1.15)
                    }
                    val tw = 0.25 + 0.75 * p.twists
                    val wiggle = amp * tw * (2 * fbm1(t / (wl * (1.4 - 0.6 * p.twists)), legSeed) - 1) * 1.5
                    val target = dir + 0.5 * (Noise.value1(s / 5000, seed + 5) - 0.5) + wiggle
                    var k = 0.06 * wrap(target - th)
                    // Keep clear of where the route has already been.
                    k += avoid(x, y, th, xs.size)
                    k = k.coerceIn(-kmax, kmax)
                    th += k * STEP
                    x += cos(th) * STEP; y += sin(th) * STEP
                    s += STEP; t += STEP
                    // Too close to itself (beyond the stretch just ridden), or to a road it left: try again
                    // (the last try lays the route out regardless, so there's always one).
                    if (attempt < TRIES - 1 && tooClose(x, y, xs.size, t)) return false
                    xs += x; ys += y; hd += th
                    routeOcc.getOrPut(key(x, y)) { ArrayList() } += xs.size - 1
                }
                legs += Leg(kind, name, s0, s)
                legTags += tags
            }
            return true
        }

        private fun tooClose(x: Double, y: Double, i: Int, tInLeg: Double): Boolean {
            val cx = floor(x / CELL).toLong(); val cy = floor(y / CELL).toLong()
            for (a in -1..1) for (b in -1..1) {
                val list = routeOcc[((cx + a) shl 32) or ((cy + b) and 0xffffffffL)] ?: continue
                for (j in list) if (j < i - 60 && hypot(xs[j] - x, ys[j] - y) < limit) return true
            }
            // The roads left at junctions (but not the one we just turned off, right at the junction).
            if (tInLeg > 120 && clearance(x, y, limit) < limit) return true
            return false
        }

        /** How close the route may come to itself: less fussy on later tries. */
        private val limit = max(30.0, 80.0 - attempt * 3.0)

        private fun avoid(x: Double, y: Double, th: Double, i: Int): Double {
            var rx = 0.0; var ry = 0.0
            val cx = floor(x / CELL).toLong(); val cy = floor(y / CELL).toLong()
            for (a in -3..3) for (b in -3..3) {
                val list = routeOcc[((cx + a) shl 32) or ((cy + b) and 0xffffffffL)] ?: continue
                for (j in list) {
                    if (j > i - 80) continue
                    val dx = x - xs[j]; val dy = y - ys[j]; val d = hypot(dx, dy)
                    if (d < 1 || d > 320) continue
                    val w = (1 - d / 320).let { it * it }
                    rx += dx / d * w; ry += dy / d * w
                }
            }
            // And the roads left behind at junctions.
            for (a in -3..3) for (b in -3..3) {
                val list = occ[((cx + a) shl 32) or ((cy + b) and 0xffffffffL)] ?: continue
                for (q in list) {
                    val dx = x - q[0]; val dy = y - q[1]; val d = hypot(dx, dy)
                    if (d < 1 || d > 250) continue
                    val w = (1 - d / 250).let { it * it }
                    rx += dx / d * w; ry += dy / d * w
                }
            }
            val m = hypot(rx, ry)
            if (m < 1e-6) return 0.0
            return 0.006 * min(m, 3.0) * sin(wrap(atan2(ry, rx) - th))
        }

        /** The road the route turned off, carrying on straight for a few hundred metres. */
        private fun stub(x0: Double, y0: Double, th0: Double, kind: LegKind, tags: Map<String, String>) {
            val len = 300 + 450 * rng.nextDouble()
            val line = grow(x0, y0, th0, len, kind, seed + nodes.size * 7 + ways.size * 13, skipNear = 90.0) ?: return
            ways += GenWay(id(), tags, line.first, line.second)
            for (k in line.first.indices) occupy(line.first[k], line.second[k], -1.0)
        }

        /**
         * A road (or brook) growing from (x0, y0) along [th0], bending like a [kind] road, for up to
         * [len] metres, stopping short of anything already laid out (except within [skipNear] of
         * where it starts). Null if it can't get [minLen] metres.
         */
        private fun grow(x0: Double, y0: Double, th0: Double, len: Double, kind: LegKind, nseed: Int,
                         skipNear: Double = 60.0, minLen: Double = 80.0, clear: Double = 45.0, avoidRoute: Boolean = true): Pair<DoubleArray, DoubleArray>? {
            val lx = ArrayList<Double>(); val ly = ArrayList<Double>()
            var x = x0; var y = y0; var th = th0
            lx += x; ly += y
            val (kmax, wl) = when (kind) {
                LegKind.HIGHWAY -> 1 / 320.0 to 420.0; LegKind.PAVED -> 1 / 130.0 to 220.0
                LegKind.GRAVEL -> 1 / 75.0 to 150.0; LegKind.CLASS_VI -> 1 / 45.0 to 90.0
            }
            var t = 0.0
            while (t < len) {
                th += (0.2 + 0.8 * p.twists) * kmax * (2 * Noise.value1(t / wl, nseed) - 1) * 1.4 * STEP
                x += cos(th) * STEP; y += sin(th) * STEP; t += STEP
                if (t > skipNear) {
                    if (avoidRoute && routeClearance(x, y, clear + 5) < clear) break
                    if (clearance(x, y, clear) < clear) break
                }
                lx += x; ly += y
            }
            if (t < minLen || lx.size < 3) return null
            return lx.toDoubleArray() to ly.toDoubleArray()
        }

        private fun routeClearance(x: Double, y: Double, r: Double): Double {
            var best = r
            val c = (r / CELL).toInt() + 1
            val cx = floor(x / CELL).toLong(); val cy = floor(y / CELL).toLong()
            for (a in -c..c) for (b in -c..c) {
                val list = routeOcc[((cx + a) shl 32) or ((cy + b) and 0xffffffffL)] ?: continue
                for (j in list) { val d = hypot(xs[j] - x, ys[j] - y); if (d < best) best = d }
            }
            return best
        }

        // --- finishing: profile, ways, villages, water, landmarks --------------------------------

        fun finish(): RoutePlan {
            if (legs.isEmpty()) { val n = names.road(LegKind.PAVED); legs += Leg(LegKind.PAVED, n, 0.0, max(STEP, (xs.size - 1) * STEP)); legTags += roadTags(LegKind.PAVED, n) }
            val route = Polyline(xs.toDoubleArray(), ys.toDoubleArray())
            val profile = profile()
            routeWays()
            villages()
            water()
            landmarks(profile)
            return RoutePlan(p, route, legs, profile, ways, ponds, nodes, dips)
        }

        /** Planned heights: grades within what each kind of road climbs, kept between valley and hilltop heights. */
        private fun profile(): DoubleArray {
            val n = xs.size
            val h = DoubleArray(n)
            h[0] = 260 + 140 * Random(p.seed).nextDouble()
            var li = 0
            for (i in 1 until n) {
                val s = i * STEP
                while (li < legs.size - 1 && s > legs[li].s1) li++
                val kind = legs[li].kind
                val (gmax, wl) = when (kind) {
                    LegKind.HIGHWAY -> 0.065 to 1300.0; LegKind.PAVED -> 0.085 to 850.0
                    LegKind.GRAVEL -> 0.11 to 520.0; LegKind.CLASS_VI -> 0.17 to 260.0
                }
                var g = p.hills * gmax * ((2 * Noise.value1(s / wl, seed + 9) - 1) * 1.7).coerceIn(-1.0, 1.0)
                if (h[i - 1] > 520) g -= 0.03 * (h[i - 1] - 520) / 60
                if (h[i - 1] < 170) g += 0.03 * (170 - h[i - 1]) / 60
                h[i] = h[i - 1] + g.coerceIn(-gmax * 1.1, gmax * 1.1) * STEP
            }
            // Ease the joins between kinds (a box filter over 40 m).
            val r = 4
            return DoubleArray(n) { i -> var sum = 0.0; var c = 0; for (k in max(0, i - r)..min(n - 1, i + r)) { sum += h[k]; c++ }; sum / c }
        }

        /** Bridge crossings chosen for the paved legs, as route distances (decided before the ways are cut). */
        /** Bridges: (route distance, half the span). */
        private val bridgeAt = ArrayList<Pair<Double, Double>>()
        private val riverWidth = HashMap<Double, Double>()
        private val crossings = ArrayList<Double>()

        /** The route's roads as ways, cut around any bridge. */
        private fun routeWays() {
            planCrossings()
            for ((k, leg) in legs.withIndex()) {
                val tags = legTags[k]
                var a = leg.s0
                for ((bs, half) in bridgeAt.filter { it.first > leg.s0 + margin(it) && it.first < leg.s1 - margin(it) }) {
                    addRouteWay(tags, a, bs - half)
                    val bt = HashMap(tags); bt["bridge"] = if (leg.kind == LegKind.PAVED && p.villages > 0.3 && rng.nextDouble() < 0.6) "covered" else "yes"
                    bt["layer"] = "1"
                    if (bt["bridge"] == "covered") bt["bridge:name"] = names.word() + " Covered Bridge"
                    addRouteWay(bt, bs - half, bs + half)
                    a = bs + half
                }
                addRouteWay(tags, a, leg.s1)
            }
        }

        private fun margin(b: Pair<Double, Double>) = b.second + 30

        private fun addRouteWay(tags: Map<String, String>, s0: Double, s1: Double) {
            val i0 = (s0 / STEP).roundToInt().coerceIn(0, xs.size - 1); val i1 = (s1 / STEP).roundToInt().coerceIn(0, xs.size - 1)
            if (i1 - i0 < 1) return
            ways += GenWay(id(), tags, DoubleArray(i1 - i0 + 1) { xs[i0 + it] }, DoubleArray(i1 - i0 + 1) { ys[i0 + it] })
        }

        /** Where brooks cross the route, and which of them are rivers under a bridge. */
        private fun planCrossings() {
            if (p.water <= 0.0) return
            val len = (xs.size - 1) * STEP
            val junctions = legs.drop(1).map { it.s0 }
            fun okAt(s: Double) = s > 150 && s < len - 150 && junctions.none { abs(it - s) < 120 } && crossings.none { abs(it - s) < 300 }
            // Every Class VI road long enough gets a ford.
            for (leg in legs.filter { it.kind == LegKind.CLASS_VI && it.length > 500 }) {
                for (tries in 0 until 20) {
                    val s = leg.s0 + 150 + (leg.length - 300) * rng.nextDouble()
                    if (okAt(s)) { crossings += s; break }
                }
            }
            // A river under a bridge on the longest paved road, if there's water about.
            if (p.water >= 0.3) {
                val road = legs.filter { it.kind.paved && it.length > 700 }.maxByOrNull { it.length }
                if (road != null) for (tries in 0 until 20) {
                    val s = road.s0 + 250 + (road.length - 500) * rng.nextDouble()
                    if (okAt(s)) {
                        val width = (if (road.kind == LegKind.HIGHWAY) 9.0 else 6.0) + 5 * rng.nextDouble()
                        crossings += s; bridgeAt += s to width / 2 + 5; riverWidth[s] = width
                        break
                    }
                }
            }
            val want = (p.water * len / 1300).roundToInt()
            var tries = 0
            while (crossings.size < want && tries++ < want * 30) {
                val s = len * rng.nextDouble()
                if (okAt(s)) crossings += s
            }
            crossings.sort()
        }

        /** Side roads at villages, and now and then elsewhere along maintained roads; a church, a store and a marker in each village. */
        private fun villages() {
            if (p.villages <= 0.0) return
            val maintained = legs.filter { it.kind != LegKind.CLASS_VI }
            val total = maintained.sumOf { it.length }
            if (total < 300) return
            val count = max(if (p.villages >= 0.3) 1 else 0, (p.villages * total / 3200).roundToInt())
            val centres = ArrayList<Double>()
            repeat(count * 4) {
                if (centres.size >= count) return@repeat
                val leg = pickWeighted(maintained) ?: return@repeat
                if (leg.length < 300) return@repeat
                val s = leg.s0 + 120 + (leg.length - 240) * rng.nextDouble()
                if (centres.any { abs(it - s) < 1500 } || crossings.any { abs(it - s) < 150 }) return@repeat
                centres += s
            }
            for (s in centres) {
                val town = names.village()
                val leg = legs.first { s >= it.s0 && s <= it.s1 }
                val lanes = 2 + (p.villages * 3).toInt() + rng.nextInt(2)
                repeat(lanes) { k -> sideRoad(s + (k - lanes / 2.0) * 130 + rng.nextDouble() * 60, leg) }
                val (cx, cy, ch) = at(s + 40)
                val side = if (rng.nextBoolean()) 1 else -1
                nodes += GenNode(id(), mapOf("amenity" to "place_of_worship", "religion" to "christian", "name" to "$town ${names.pick(CHURCHES)}"),
                    cx - sin(ch) * side * 32, cy + cos(ch) * side * 32)
                val (sx, sy, sh2) = at(s - 70)
                nodes += GenNode(id(), mapOf("shop" to "general", "name" to "$town General Store"), sx + sin(sh2) * side * 25, sy - cos(sh2) * side * 25)
                val (mx, my, _) = at(s + 160)
                nodes += GenNode(id(), mapOf("historic" to "marker", "name" to "$town ${names.pick(HISTORY)}"), mx, my)
            }
            // A few lone side roads (farms and camps) between villages.
            val lone = (p.villages * total / 2200).roundToInt()
            repeat(lone) {
                val leg = pickWeighted(maintained) ?: return@repeat
                if (leg.length > 300) sideRoad(leg.s0 + 120 + (leg.length - 240) * rng.nextDouble(), leg)
            }
        }

        private fun pickWeighted(list: List<Leg>): Leg? {
            val total = list.sumOf { it.length }
            if (total <= 0) return null
            var r = rng.nextDouble() * total
            for (l in list) { r -= l.length; if (r <= 0) return l }
            return list.last()
        }

        private fun sideRoad(s: Double, leg: Leg) {
            if (s < leg.s0 + 60 || s > leg.s1 - 60) return
            val (x, y, h) = at(s)
            val side = if (rng.nextBoolean()) 1.0 else -1.0
            val th = h + side * (PI / 2 + (rng.nextDouble() - 0.5) * 0.9)
            val paved = leg.kind.paved && rng.nextDouble() < 0.6
            val line = grow(x, y, th, 180 + 450 * rng.nextDouble(), if (paved) LegKind.PAVED else LegKind.GRAVEL, seed + ways.size * 17, skipNear = 75.0, minLen = 120.0) ?: return
            val name = names.lane()
            val tags = mapOf("highway" to "residential", "surface" to if (paved) "asphalt" else "compacted", "name" to name)
            ways += GenWay(id(), tags, line.first, line.second)
            for (k in line.first.indices) occupy(line.first[k], line.second[k], -2.0)
        }

        /** Point and heading on the route at [s]. */
        private fun at(s: Double): Triple<Double, Double, Double> {
            val i = (s / STEP).roundToInt().coerceIn(0, xs.size - 1)
            return Triple(xs[i], ys[i], hd[i])
        }

        /** Brooks (and the bridged river) across the route, a waterfall or two, and ponds off to the side. */
        private fun water() {
            for ((k, s) in crossings.withIndex()) {
                val (x, y, h) = at(s)
                val bridge = bridgeAt.firstOrNull { abs(it.first - s) < 1 }
                val river = bridge != null
                val width = riverWidth[s] ?: (2.0 + 2.5 * rng.nextDouble())
                val name = names.stream(river)
                val th = h + PI / 2 + (rng.nextDouble() - 0.5) * 0.7
                // Grow away from the crossing both ways, then join the halves through it.
                val sd = seed + 9000 + k * 31
                val a = grow(x, y, th, 350 + 500 * rng.nextDouble(), LegKind.CLASS_VI, sd, skipNear = 30.0, minLen = 20.0, clear = 25.0, avoidRoute = true)
                val b = grow(x, y, th + PI, 350 + 500 * rng.nextDouble(), LegKind.CLASS_VI, sd + 1, skipNear = 30.0, minLen = 20.0, clear = 25.0, avoidRoute = true)
                val lx = ArrayList<Double>(); val ly = ArrayList<Double>()
                if (b != null) for (i in b.first.indices.reversed()) { lx += b.first[i]; ly += b.second[i] } else { lx += x; ly += y }
                if (a != null) for (i in 1 until a.first.size) { lx += a.first[i]; ly += a.second[i] }
                if (lx.size < 3) continue
                val tags = mapOf("waterway" to if (river) "river" else "stream", "width" to "%.1f".format(java.util.Locale.US, width), "name" to name)
                ways += GenWay(id(), tags, lx.toDoubleArray(), ly.toDoubleArray())
                for (i in lx.indices) occupy(lx[i], ly[i], -3.0)
                // Falls a little way upstream on a hilly route.
                if (p.hills >= 0.3 && !river && a != null && a.first.size > 20 && rng.nextDouble() < 0.4) {
                    val i = (a.first.size * 0.5).toInt()
                    nodes += GenNode(id(), mapOf("waterway" to "waterfall", "name" to names.word() + " Falls"), a.first[i], a.second[i])
                }
            }
            // Ponds.
            val want = (p.water * (xs.size * STEP) / 3500).roundToInt()
            var tries = 0
            while (ponds.count() < want && tries++ < want * 25 + 10) {
                val s = (xs.size - 1) * STEP * rng.nextDouble()
                val (x, y, h) = at(s)
                val r = 45 + 110 * rng.nextDouble()
                val side = if (rng.nextBoolean()) 1 else -1
                val off = r + 70 + 150 * rng.nextDouble()
                val cx = x - sin(h) * side * off; val cy = y + cos(h) * side * off
                if (routeClearance(cx, cy, r + 60) < r + 50 || clearance(cx, cy, r + 45) < r + 35) continue
                val radii = DoubleArray(24) { r * (0.75 + 0.45 * Noise.value1(it * 0.7, seed + ponds.size * 13 + 600)) }
                radii[23] = (radii[22] + radii[0]) / 2
                ponds += GenPond(id(), names.word() + " Pond", cx, cy, radii)
                for (k in 0 until 24) { val a = k * 2 * PI / 24; occupy(cx + cos(a) * radii[k], cy + sin(a) * radii[k], -4.0) }
            }
        }

        /** Overlooks at high points (with the land falling away below), erratics, and a fire tower. */
        private fun landmarks(profile: DoubleArray) {
            if (p.villages <= 0.0 && p.hills <= 0.0) return
            val len = (xs.size - 1) * STEP
            val n = max(1, (len / 4000).roundToInt())
            // Overlooks: the highest point in each stretch.
            if (p.hills >= 0.2) for (k in 0 until n) {
                val i0 = (k * profile.size / n).coerceAtLeast(30); val i1 = ((k + 1) * profile.size / n).coerceAtMost(profile.size - 30)
                if (i1 <= i0) continue
                var best = i0
                for (i in i0 until i1) if (profile[i] > profile[best]) best = i
                val s = best * STEP
                if (legs.drop(1).any { abs(it.s0 - s) < 100 }) continue
                val (x, y, h) = at(s)
                val side = if (rng.nextBoolean()) 1 else -1
                val nx = -sin(h) * side; val ny = cos(h) * side
                nodes += GenNode(id(), mapOf("tourism" to "viewpoint", "name" to names.word() + " Overlook"), x + nx * 14, y + ny * 14)
                dips += GenDip(x + nx * 330, y + ny * 330, 230.0, 25 + 45 * p.hills)
            }
            // Erratics beside the dirt roads.
            val dirt = legs.filter { !it.kind.paved && it.length > 300 }
            val boulders = (max(p.villages, 0.3) * dirt.sumOf { it.length } / 2500).roundToInt()
            repeat(boulders) {
                val leg = pickWeighted(dirt) ?: return@repeat
                val s = leg.s0 + 100 + (leg.length - 200) * rng.nextDouble()
                val (x, y, h) = at(s)
                val side = if (rng.nextBoolean()) 1 else -1
                nodes += GenNode(id(), mapOf("natural" to "stone", "height" to "%.0f".format(java.util.Locale.US, 4 + 4 * rng.nextDouble()), "name" to names.word() + " Rock"),
                    x - sin(h) * side * 26, y + cos(h) * side * 26)
            }
            // A fire tower near the top of the ride.
            if (p.villages >= 0.2 && profile.size > 100) {
                var best = 30
                for (i in 30 until profile.size - 30) if (profile[i] > profile[best]) best = i
                val (x, y, h) = at(best * STEP)
                val side = if (rng.nextBoolean()) 1 else -1
                nodes += GenNode(id(), mapOf("man_made" to "tower", "tower:type" to "observation", "height" to "18", "name" to names.word() + " Mountain Fire Tower"),
                    x - sin(h) * side * 70, y + cos(h) * side * 70)
            }
        }

        private fun roadTags(kind: LegKind, name: String): Map<String, String> = when (kind) {
            LegKind.HIGHWAY -> mapOf("highway" to "primary", "surface" to "asphalt", "name" to name, "ref" to name)
            LegKind.PAVED -> mapOf("highway" to if (rng.nextBoolean()) "tertiary" else "unclassified", "surface" to "asphalt", "name" to name)
            LegKind.GRAVEL -> mapOf("highway" to "unclassified", "surface" to if (rng.nextDouble() < 0.7) "compacted" else "gravel", "name" to name)
            LegKind.CLASS_VI -> mapOf("highway" to "track", "tracktype" to listOf("grade3", "grade4", "grade4", "grade5")[rng.nextInt(4)],
                "surface" to "dirt", "class:nh" to "VI", "name" to name, "nwadv:hero" to "%.2f".format(java.util.Locale.US, p.heroes))
        }
    }

    /** Smooth 1D noise with some finer detail, in about [0, 1]. */
    private fun fbm1(x: Double, seed: Int) = Noise.value1(x, seed) * 0.7 + Noise.value1(x * 2.7, seed + 1) * 0.3

    private fun wrap(a: Double): Double { var d = a; while (d > PI) d -= 2 * PI; while (d < -PI) d += 2 * PI; return d }

    private const val CELL = 100.0
    private const val MIN_LEG = 250.0

    private val CHURCHES = listOf("Union Church", "Congregational Church", "Meetinghouse Church", "Community Church")
    private val HISTORY = listOf("Town Pound, 1790", "Meetinghouse Site", "Mill Village", "Old Stage Road", "Town Hall, 1832", "Grange Hall")

    /** New Hampshire-sounding names, none used twice on a route. */
    private class Names(private val rng: Random) {
        private val used = HashSet<String>()

        fun pick(list: List<String>) = list[rng.nextInt(list.size)]

        private fun unique(make: () -> String): String {
            repeat(40) { val n = make(); if (used.add(n)) return n }
            return make()
        }

        fun word() = unique { pick(WORDS) }

        fun road(kind: LegKind): String = when (kind) {
            LegKind.HIGHWAY -> unique { "Route ${100 + rng.nextInt(80)}" }
            LegKind.PAVED -> unique { pick(WORDS) + " Road" }
            LegKind.GRAVEL -> unique { pick(WORDS) + if (rng.nextBoolean()) " Road" else " Hill Road" }
            LegKind.CLASS_VI -> unique { "Old " + pick(WORDS) + " Road" }
        }

        fun lane() = unique { pick(WORDS) + pick(listOf(" Lane", " Road", " Drive", " Way")) }
        fun stream(river: Boolean) = unique { pick(WATERS) + if (river) " River" else " Brook" }
        fun village() = unique { pick(TOWN_A) + pick(TOWN_B) + pick(listOf(" Center", " Corner", " Mills", " Village", "")) }

        companion object {
            val WORDS = listOf("Hemlock", "Birch Hill", "Sawmill", "Mast Yard", "Ledge", "Notch", "Cider Mill", "Beaver Dam",
                "Tamarack", "Stagecoach", "Meetinghouse", "Town Line", "Granite", "Spruce", "Cold Spring", "Blueberry", "Fox Hollow",
                "Partridge", "Cranberry", "Pine Knoll", "Sugar Maple", "Stone House", "Cobble Hill", "Kettle", "Iron Mine", "Charcoal",
                "Sugarhouse", "Hogback", "Thunder", "Lost Pond", "Deer Run", "Fiddlehead", "Bobcat", "Loon", "Heron", "Juniper",
                "Wildcat", "Chickadee", "Mill Pond", "Snow Hill", "Haystack", "Bald Ledge", "Pinnacle", "Long Pond", "Bear Den",
                "Moosehorn", "Ridge", "Old Orchard", "Covered Bridge", "Potash", "Shingle Mill", "Bog", "Ox Pasture", "Gristmill")
            val WATERS = listOf("Beaver", "Moose", "Bear", "Trout", "Otter", "Cold", "Mink", "Alder", "Cedar", "Hemlock", "Loon",
                "Heron", "Pickerel", "Swift", "Muddy", "Stony", "Spruce", "Birch", "Mill", "Sawyer", "Black", "Sucker")
            val TOWN_A = listOf("Ash", "Birch", "Brook", "Cold", "East", "Fern", "Glen", "Hart", "Kings", "Lyn", "Mead", "North",
                "Oak", "Pine", "Rock", "West", "Wolf", "Elm", "Granite", "Maple")
            val TOWN_B = listOf("ford", "field", "borough", "ton", "bury", "wood", "mont", "dale", "ham", "well")
        }
    }
}
