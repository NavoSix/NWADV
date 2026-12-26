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
 * The view from an overlook or a summit at ([x], [y]): the land falls away [depth] metres into a
 * valley that fans out towards [dir] (radians, east = 0), [halfAngle] either side, and rises
 * again a few kilometres out.
 */
class GenVista(val x: Double, val y: Double, val dir: Double, val depth: Double, val halfAngle: Double = 0.5)

/** A mountain standing off in the distance: [height] metres above the land around, [radius] at its foot. */
class GenPeak(val x: Double, val y: Double, val height: Double, val radius: Double)

/**
 * Falls on a brook: at ([x], [y]) the stream drops [height] metres over a ledge [width] wide;
 * [up] is the direction upstream (the ledge is on that side).
 */
class GenFalls(val x: Double, val y: Double, val up: Double, val height: Double, val width: Double)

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
    /** Where the route crosses itself: route distances of the earlier and the later pass. */
    val crossings: List<Pair<Double, Double>> = emptyList(),
    val vistas: List<GenVista> = emptyList(),
    val peaks: List<GenPeak> = emptyList(),
    val falls: List<GenFalls> = emptyList(),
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
        /** The kind of road at each point. */
        private val pk = ArrayList<LegKind>()
        val legs = ArrayList<Leg>()
        val legTags = ArrayList<Map<String, String>>()
        val ways = ArrayList<GenWay>()
        val ponds = ArrayList<GenPond>()
        val nodes = ArrayList<GenNode>()
        val dips = ArrayList<GenDip>()
        val vistas = ArrayList<GenVista>()
        val peaks = ArrayList<GenPeak>()
        val falls = ArrayList<GenFalls>()
        private var nextId = 1L
        fun id() = nextId++

        /** Everything laid out so far, for keeping roads, streams and ponds apart. */
        private val occ = HashMap<Long, MutableList<DoubleArray>>()
        private val routeOcc = HashMap<Long, MutableList<Int>>()
        private fun key(x: Double, y: Double) = (floor(x / CELL).toLong() shl 32) or (floor(y / CELL).toLong() and 0xffffffffL)
        private fun occupy(x: Double, y: Double, tag: Double) { val k = key(x, y); occ.getOrPut(k) { ArrayList() } += doubleArrayOf(x, y, tag); occLog += k }
        /** What was added to [occ] and [routeOcc], in order, so a leg that doesn't fit can be taken back up. */
        private val occLog = ArrayList<Long>()
        private val routeLog = ArrayList<Long>()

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
            // The longest paved leg is a highway (a ride sets out from, or comes back to, a main road);
            // a long ride meets one every 60 km or so.
            var g0 = 0
            while (g0 < out.size) {
                var g1 = g0; var acc = 0.0
                while (g1 < out.size && (acc < 60_000 || g1 == g0)) { acc += out[g1].second; g1++ }
                if (out.size - g1 <= 2) g1 = out.size
                val longest = (g0 until g1).filter { out[it].first == LegKind.PAVED }.maxByOrNull { out[it].second }
                if (longest != null && out[longest].second >= 1000) out[longest] = LegKind.HIGHWAY to out[longest].second
                g0 = g1
            }
            // Long legs become two roads with a junction between.
            val split = ArrayList<Pair<LegKind, Double>>()
            for ((k, l) in out) {
                val limit = if (k == LegKind.CLASS_VI) 3800.0 else 4500.0
                val n = max(1, (l / limit).toInt() + if (l > limit) 1 else 0).coerceAtMost(8)
                repeat(n) { split += k to l / n }
            }
            return split
        }

        // Where the route has got to as it's laid out.
        private var px = 0.0; private var py = 0.0; private var pth = 0.0; private var ps = 0.0
        /**
         * The way the route is heading overall, relative to [home]: it changes at each junction,
         * zig-zagging so the route keeps making ground instead of coming round on itself.
         */
        private var off = 0.0
        private var home0 = 0.0
        private var total = 0.0
        /**
         * A loop rides out by way of a few waypoints ([guide], the next one [wi]) scattered unevenly
         * round the start, so no two loops are the same shape; once what's left of the ride is about
         * what it takes to get back, it's [homing].
         */
        private val guide = ArrayList<DoubleArray>()
        private var wi = 0
        private var homing = false
        private var guideGap = 0.0
        /** Straight-line distance between the waypoints reached so far, the last one reached, and the ride to it. */
        private var sdone = 0.0; private var lwx = 0.0; private var lwy = 0.0; private var psW = 0.0
        /** Homing, and come round behind the start: in to it now. */
        private var lined = false
        /** Road ridden per metre of straight-line progress: as it's gone so far, once there's enough to tell. */
        private fun slack() = if (sdone > 1500 && psW > 0) (psW / sdone).coerceIn(1.05, 2.4) else HOME_SLACK
        /** A loop got home before its last leg (it ends there). */
        private var arrived = false

        /** The heading the route is making for: straight on, or (a loop) its next waypoint, then home. */
        private fun home(): Double {
            if (!p.loop) return home0
            // Home is a point behind the start, to come in the way the ride set out.
            val ax = -cos(home0) * APPROACH * 1.5; val ay = -sin(home0) * APPROACH * 1.5
            if (!homing && ps + hypot(ax - px, ay - py) * slack() >= total) {
                homing = true
                if (DEBUG) println("gen: homing at %.0f of %.0f m, %.0f m out, waypoint $wi/${guide.size}".format(ps, total, hypot(ax - px, ay - py)))
            }
            // Back with a good deal of the ride still to go: out again.
            if (homing && ps + hypot(ax - px, ay - py) * slack() < total * 0.85 && excursion(ax, ay)) { homing = false; lined = false }
            while (!homing) {
                if (wi >= guide.size && !excursion(ax, ay)) { homing = true; break }
                val w = guide[wi]
                if (hypot(w[0] - px, w[1] - py) < w[2]) {
                    sdone += hypot(px - lwx, py - lwy); lwx = px; lwy = py; psW = ps
                    wi++; continue
                }
                return atan2(w[1] - py, w[0] - px)
            }
            // Round behind the start, then in to it, the way the ride set out.
            if (!lined && hypot(ax - px, ay - py) < 120) lined = true
            return if (lined) atan2(-py, -px) else atan2(ay - py, ax - px)
        }

        /**
         * The waypoints are all ridden and there's ride to spare: a lobe off to the side (two more
         * waypoints), as big as what's left of the ride can take in and still get home. False if
         * there isn't enough left to bother.
         */
        private fun excursion(ax: Double, ay: Double): Boolean {
            val left = (total - ps) / slack()
            val dh = hypot(ax - px, ay - py)
            if (left < dh + 150) return false
            val side = if (rng.nextBoolean()) 1 else -1
            val th = atan2(ay - py, ax - px) + side * (0.7 + 0.8 * rng.nextDouble())
            val th2 = th + side * (0.8 + 0.5 * rng.nextDouble())
            // Out L, across, and home: the whole of it comes to what's left.
            fun path(l: Double): Double {
                val x1 = px + cos(th) * l; val y1 = py + sin(th) * l
                val x2 = px + cos(th2) * l; val y2 = py + sin(th2) * l
                return l + hypot(x2 - x1, y2 - y1) + hypot(ax - x2, ay - y2)
            }
            var lo = 0.0; var hi = left
            repeat(30) { val l = (lo + hi) / 2; if (path(l) > left) hi = l else lo = l }
            if (lo < 100) return false
            val r = max(60.0, lo * 0.25)
            guide += doubleArrayOf(px + cos(th) * lo, py + sin(th) * lo, r)
            guide += doubleArrayOf(px + cos(th2) * lo, py + sin(th2) * lo, r)
            return true
        }

        /**
         * A loop's waypoints: four to eight of them unevenly round a centre off to the side it turns
         * to, near and far, the whole thing often stretched one way; now and then two swap places or
         * the ride cuts back across the middle, so it crosses itself, the way real rides do. Scaled
         * so riding them takes most of the ride's length.
         */
        private fun makeGuide() {
            val spin = if (rng.nextBoolean()) 1.0 else -1.0
            val cx = -sin(home0) * spin; val cy = cos(home0) * spin
            val a0 = atan2(-cy, -cx)
            val k = 4 + rng.nextInt(5)
            val pts = ArrayList<DoubleArray>()
            for (i in 1..k) {
                val a = a0 + spin * (2 * PI * (i + (rng.nextDouble() - 0.5) * 0.6) / (k + 1))
                val r = 0.3 + 1.3 * rng.nextDouble()
                pts += doubleArrayOf(cx + cos(a) * r, cy + sin(a) * r, 0.0)
            }
            if (rng.nextDouble() < 0.6) { val i = rng.nextInt(k - 1); val t = pts[i]; pts[i] = pts[i + 1]; pts[i + 1] = t }
            if (rng.nextDouble() < 0.35) {
                val a = rng.nextDouble() * 2 * PI; val r = 0.3 * rng.nextDouble()
                pts.add(1 + rng.nextInt(pts.size - 1), doubleArrayOf(cx + cos(a) * r, cy + sin(a) * r, 0.0))
            }
            // Stretched along a random axis (about the centre).
            val b = rng.nextDouble() * PI; val squash = 0.45 + 0.55 * rng.nextDouble()
            val ex = cos(b); val ey = sin(b)
            for (q in pts) {
                val u = (q[0] - cx) * ex + (q[1] - cy) * ey; val v = (-(q[0] - cx) * ey + (q[1] - cy) * ex) * squash
                q[0] = cx + u * ex - v * ey; q[1] = cy + u * ey + v * ex
            }
            var len = 0.0; var lx = 0.0; var ly = 0.0
            for (q in pts) { len += hypot(q[0] - lx, q[1] - ly); lx = q[0]; ly = q[1] }
            len += hypot(lx, ly)
            val f = total * GUIDE_SHARE / len
            guideGap = total * GUIDE_SHARE / (pts.size + 1)
            // (Each with how near is near enough to make for the next.)
            for (q in pts) { q[0] *= f; q[1] *= f; q[2] = max(60.0, guideGap * 0.3); guide += q }
        }

        fun walk(): Boolean {
            val plan = legPlan()
            total = plan.sumOf { it.second }
            pth = rng.nextDouble() * 2 * PI
            home0 = pth
            if (p.loop) makeGuide()
            xs += px; ys += py; hd += pth; pk += curKind
            val names = plan.map { names.road(it.first) }
            val tags = plan.indices.map { roadTags(plan[it].first, names[it]) }
            // Where things stood before each leg, so a leg that doesn't fit can be taken back up.
            class Mark(val sizes: IntArray, val state: DoubleArray)
            val marks = ArrayList<Mark>()
            val tries = IntArray(plan.size)
            var backtracks = 0
            val maxBacktracks = 10 + plan.size / 2
            var li = 0
            while (li < plan.size) {
                val (kind, length) = plan[li]
                if (marks.size <= li) marks += Mark(intArrayOf(xs.size, ways.size, occLog.size, routeLog.size, guide.size, selfX.size), doubleArrayOf(px, py, pth, ps, off, wi.toDouble(), if (homing) 1.0 else 0.0, sdone, lwx, lwy, psW, if (lined) 1.0 else 0.0))
                val m = marks[li]
                if (tries[li] > 0) {
                    rollback(m.sizes)
                    px = m.state[0]; py = m.state[1]; pth = m.state[2]; ps = m.state[3]; off = m.state[4]
                    wi = m.state[5].toInt(); homing = m.state[6] > 0
                    sdone = m.state[7]; lwx = m.state[8]; lwy = m.state[9]; psW = m.state[10]; lined = m.state[11] > 0
                }
                // Out of tries here: back up and lay the leg before another way. Out of those too:
                // start again (or, on the last attempt, lay it regardless, so there's always a route).
                if (tries[li] > LEG_TRIES) {
                    if (li > 0 && backtracks < maxBacktracks) {
                        backtracks++
                        marks.removeAt(li); tries[li] = 0
                        li--; tries[li]++
                        legs.removeAt(legs.size - 1); legTags.removeAt(legTags.size - 1)
                        continue
                    }
                    if (attempt < TRIES - 1) { if (DEBUG) println("gen: attempt $attempt gave up at leg $li/${plan.size} $kind, %.0f of %.0f m".format(m.state[3], total)); return false }
                }
                val strict = tries[li] <= LEG_TRIES
                val stubTag = if (li > 0) junction(legs.last().kind, legTags.last()) else Double.NaN
                // Legs end where the plan says, not a leg's length on from wherever the last one ended
                // (each would otherwise overrun by up to a step, which adds up over hundreds of legs).
                val endAt = plan.take(li + 1).sumOf { it.second }
                if (layLeg(kind, endAt, li * 101 + tries[li] * 7919, li == plan.size - 1, strict, stubTag)) {
                    trimStub(stubTag, m.sizes[0])
                    legs += Leg(kind, names[li], m.state[3], ps)
                    legTags += tags[li]
                    li++
                    if (arrived) break
                } else tries[li]++
            }
            if (DEBUG && backtracks > 0) println("gen: attempt $attempt backed up $backtracks times")
            return true
        }

        private fun rollback(mark: IntArray) {
            while (xs.size > mark[0]) { xs.removeAt(xs.size - 1); ys.removeAt(ys.size - 1); hd.removeAt(hd.size - 1); pk.removeAt(pk.size - 1) }
            while (ways.size > mark[1]) ways.removeAt(ways.size - 1)
            while (occLog.size > mark[2]) { val l = occ[occLog.removeAt(occLog.size - 1)]!!; l.removeAt(l.size - 1) }
            while (routeLog.size > mark[3]) { val l = routeOcc[routeLog.removeAt(routeLog.size - 1)]!!; l.removeAt(l.size - 1) }
            while (guide.size > mark[4]) guide.removeAt(guide.size - 1)
            while (selfX.size > mark[5]) selfX.removeAt(selfX.size - 1)
        }

        /** The road we leave carries on past the junction; we turn onto the next one. */
        private fun junction(prevKind: LegKind, prevTags: Map<String, String>): Double {
            val tag = stub(px, py, pth, prevKind, prevTags)
            val mag = PI / 4 + rng.nextDouble() * PI * 0.33
            val sign = if (abs(off) > PI / 4) -Math.signum(off) else if (rng.nextBoolean()) 1.0 else -1.0
            pth += sign * mag
            off = wrap(off + sign * mag * 0.8)
            return tag
        }

        /**
         * Lays one road, to [endAt] along the route, from where the route has got to. False if it comes too close to
         * the route or a road left at a junction ([strict]). The last leg of a loop carries on
         * until it's back at the start, coming in the way the route set out.
         */
        private fun layLeg(kind: LegKind, endAt: Double, legSalt: Int, last: Boolean, strict: Boolean, stubTag: Double): Boolean {
            curStub = stubTag
            curKind = kind; curEnd = endAt; xOld = -1
            // Bends: the road weaves about the way it's going, rougher roads more widely and more
            // often, and never tighter than its kind allows.
            val (kmax, wl, amp) = when (kind) {
                LegKind.HIGHWAY -> Triple(1 / 300.0, 520.0, 0.35); LegKind.PAVED -> Triple(1 / 110.0, 260.0, 0.7)
                LegKind.GRAVEL -> Triple(1 / 60.0, 170.0, 0.9); LegKind.CLASS_VI -> Triple(1 / 28.0, 95.0, 1.15)
            }
            val legSeed = seed + legSalt
            val tw = 0.25 + 0.75 * p.twists
            var t = 0.0
            arrived = false
            while (true) {
                val far = hypot(px, py)
                if (p.loop && homing && (ps + far * 1.1 >= total * 0.99 || far < 600 && ps + far * 1.1 >= total * 0.9)) {
                    // Making for home: every 25 m, once it's within reach, see whether a smooth curve
                    // can bring it in (it may get home a leg or two early, and end there).
                    if (t > 0 && xs.size % 5 == 0 && far < 5000 && closeHome(kmax, strict)) {
                        if (DEBUG) println("gen: home at %.0f of %.0f m".format(ps, total))
                        arrived = true; break
                    }
                }
                if (p.loop && last) {
                    // Overrunning: take a tighter curve home if that's what it takes, and failing that, go straight.
                    if (ps > total * 1.1 && far < 5000 && closeHome(kmax * 2.5, strict = true)) { arrived = true; break }
                    if (ps > total * 1.3) { straightHome(); arrived = true; break }
                }
                else if (ps >= endAt - STEP / 2 && t > 0) break
                val wiggle = amp * tw * (2 * fbm1(t / (wl * (1.4 - 0.6 * p.twists)), legSeed) - 1) * 1.5
                // (A loop keeps nearer its circle: half the zig-zag.)
                val target = home() + (if (p.loop) 0.5 * off else off) + 0.5 * (Noise.value1(ps / 5000, seed + 5) - 0.5) + wiggle
                var k = 0.06 * wrap(target - pth)
                // Keep clear of where the route has already been.
                k += avoid(px, py, pth, xs.size)
                k = k.coerceIn(-kmax, kmax)
                pth += k * STEP
                px += cos(pth) * STEP; py += sin(pth) * STEP
                ps += STEP; t += STEP
                if (strict && tooClose(px, py, xs.size, t)) return false
                addPoint()
            }
            return true
        }

        /**
         * Brings a loop home from where it's got to: a Hermite curve into the start, arriving the
         * way the route set out. Laid if it bends no tighter than the road allows and keeps clear
         * of the route ([strict]); false (and nothing laid) if not.
         */
        private fun closeHome(kmax: Double, strict: Boolean): Boolean {
            val d = hypot(px, py)
            val bearing = atan2(-py, -px)
            if (abs(wrap(bearing - pth)) > PI * 0.6) return false
            val m = d * 1.1
            val m0x = cos(pth) * m; val m0y = sin(pth) * m; val m1x = cos(home0) * m; val m1y = sin(home0) * m
            // Sample finely, then walk it every STEP.
            val n = 400
            val cx = DoubleArray(n + 1); val cy = DoubleArray(n + 1)
            for (i in 0..n) {
                val t = i.toDouble() / n; val t2 = t * t; val t3 = t2 * t
                val h00 = 2 * t3 - 3 * t2 + 1; val h10 = t3 - 2 * t2 + t; val h01 = -2 * t3 + 3 * t2; val h11 = t3 - t2
                cx[i] = h00 * px + h10 * m0x + h11 * m1x; cy[i] = h00 * py + h10 * m0y + h11 * m1y
            }
            val line = Polyline(cx, cy).resample(STEP)
            var prev = pth
            val outX = ArrayList<Double>(); val outY = ArrayList<Double>(); val outH = ArrayList<Double>()
            for (i in 1 until line.size) {
                val x = line.xs[i]; val y = line.ys[i]
                val h = atan2(y - line.ys[i - 1], x - line.xs[i - 1])
                if (abs(wrap(h - prev)) > kmax * 1.4 * STEP + 1e-9) return false
                prev = h
                if (strict && i < line.size - 2 && tooClose(x, y, xs.size + outX.size, 200.0, cross = false)) return false
                outX += x; outY += y; outH += h
            }
            if (abs(wrap(home0 - prev)) > 0.15) return false
            for (i in outX.indices) { px = outX[i]; py = outY[i]; pth = outH[i]; ps += STEP; addPoint() }
            px = 0.0; py = 0.0; xs[xs.size - 1] = 0.0; ys[ys.size - 1] = 0.0
            return true
        }

        private fun addPoint() {
            xs += px; ys += py; hd += pth; pk += curKind
            val k = key(px, py)
            routeOcc.getOrPut(k) { ArrayList() } += xs.size - 1
            routeLog += k
        }

        /** A loop that couldn't find its way home in time: straight back to the start. */
        private fun straightHome(): Boolean {
            if (DEBUG) println("gen: straight home from %.0f m, waypoint $wi/${guide.size}, along %.0f side %.0f".format(hypot(px, py), px * cos(home0) + py * sin(home0), -px * sin(home0) + py * cos(home0)))
            val d = hypot(px, py)
            val n = (d / STEP).toInt()
            val a = atan2(-py, -px)
            val x0 = px; val y0 = py
            for (i in 1..n) { px = x0 * (1 - i.toDouble() / n); py = y0 * (1 - i.toDouble() / n); pth = a; ps += d / n; addPoint() }
            return true
        }

        /** Near the start, where a loop comes home, the route may meet itself. */
        private fun homeGround(j: Int) = p.loop && homing && j * STEP < 100

        /** The stub left at the junction the leg being laid starts from (it's trimmed afterwards instead). */
        private var curStub = Double.NaN

        // The leg being laid, and a crossing of the route's earlier pass under way: the point of it
        // being crossed ([xOld]), where the crossing began ([xFrom]) and which side it came from.
        private var curKind = LegKind.PAVED; private var curEnd = 0.0
        private var xOld = -1; private var xFrom = 0; private var xSide = 0.0
        /** Where the route crosses itself: route indices of the earlier and later pass. */
        private val selfX = ArrayList<IntArray>()

        private fun tooClose(x: Double, y: Double, i: Int, tInLeg: Double, cross: Boolean = true): Boolean {
            val cx = floor(x / CELL).toLong(); val cy = floor(y / CELL).toLong()
            var near = -1; var nearD = limit
            for (a in -1..1) for (b in -1..1) {
                val list = routeOcc[((cx + a) shl 32) or ((cy + b) and 0xffffffffL)] ?: continue
                for (j in list) if (j < i - 60 && !homeGround(j)) {
                    val d = hypot(xs[j] - x, ys[j] - y)
                    if (d < nearD) { nearD = d; near = j }
                }
            }
            // Close to where it's been is all right only to cross it, cleanly, at a crossroads.
            if (near >= 0) {
                if (!cross) return true
                if (xOld >= 0) {
                    if (abs(near - xOld) > 30 || (i - xFrom) * STEP > CROSS_SPAN) return true
                } else {
                    if (!canCross(near, i, tInLeg)) return true
                    xOld = near; xFrom = i; xSide = side(near, x, y)
                }
            } else if (xOld >= 0) {
                // Out the far side: a crossing (if it's square enough where they actually meet). Back
                // out the way it came in: just too close.
                if (side(xOld, x, y) * xSide > 0) return true
                if (!recordCrossing(i, x, y)) return true
                xOld = -1
            }
            // The roads left at junctions (but not the one we just turned off, right at the junction).
            if (tInLeg > 120 && clearance(x, y, limit, curStub) < limit) return true
            return false
        }

        private fun side(j: Int, x: Double, y: Double) = cos(hd[j]) * (y - ys[j]) - sin(hd[j]) * (x - xs[j])

        /**
         * Whether the route, at point [i], may cross its earlier pass at [j]: well across it, clear
         * of junctions, other crossings and the start, and not just a few hundred metres after it
         * was there. (Hero sections and fallen trees keep clear of a crossroads on the Class VI.)
         */
        private fun canCross(j: Int, i: Int, tInLeg: Double): Boolean {
            if (abs(sin(wrap(pth - hd[j]))) < CROSS_SIN) return false
            if ((i - j) * STEP < 1000 || j * STEP < 400) return false
            if (tInLeg < 150 || curEnd - ps < CROSS_SPAN + 100) return false
            val sj = j * STEP
            if (legs.any { abs(it.s0 - sj) < 150 || abs(it.s1 - sj) < 150 }) return false
            for (c in selfX) for (q in c) if (abs(q - j) * STEP < 400 || abs(q - i) * STEP < 400) return false
            return true
        }

        /** The crossing just made, at the closest pair of points of the two passes; false if it's too shallow there. */
        private fun recordCrossing(i: Int, x: Double, y: Double): Boolean {
            var best = Double.MAX_VALUE; var bj = xOld; var bk = xFrom
            for (k in xFrom..i) {
                val kx = if (k < xs.size) xs[k] else x; val ky = if (k < ys.size) ys[k] else y
                for (j in max(0, xOld - 40)..min(xs.size - 1, xOld + 40)) {
                    val d = hypot(xs[j] - kx, ys[j] - ky)
                    if (d < best) { best = d; bj = j; bk = k }
                }
            }
            val hk = if (bk < hd.size) hd[bk] else pth
            if (abs(sin(wrap(hk - hd[bj]))) < CROSS_SIN) return false
            // Away from the crossroads itself, the two roads keep apart (a twisty road can come
            // round to meet the one it just crossed).
            for (k in xFrom..i) {
                val kx = if (k < xs.size) xs[k] else x; val ky = if (k < ys.size) ys[k] else y
                for (j in max(0, xOld - 50)..min(xs.size - 1, xOld + 50))
                    if (abs(j - bj) * STEP > 90 && hypot(xs[j] - kx, ys[j] - ky) < 35) return false
            }
            selfX += intArrayOf(bj, bk)
            return true
        }

        /** How close the route may come to itself: less fussy on later tries. */
        private val limit = max(30.0, 80.0 - attempt * 3.0)

        private fun avoid(x: Double, y: Double, th: Double, i: Int): Double {
            var rx = 0.0; var ry = 0.0
            val cx = floor(x / CELL).toLong(); val cy = floor(y / CELL).toLong()
            for (a in -3..3) for (b in -3..3) {
                val list = routeOcc[((cx + a) shl 32) or ((cy + b) and 0xffffffffL)] ?: continue
                for (j in list) {
                    if (j > i - 80 || p.loop && homing && j * STEP < 600) continue
                    val dx = x - xs[j]; val dy = y - ys[j]; val d = hypot(dx, dy)
                    if (d < 1 || d > 320) continue
                    // Running alongside is what to keep away from; heading across, it may cross.
                    val par = cos(th - hd[j])
                    val w = (1 - d / 320).let { it * it } * (0.15 + 0.85 * par * par)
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

        /** The road the route turned off, carrying on straight for a few hundred metres (its tag in [occ], or NaN for none). */
        private fun stub(x0: Double, y0: Double, th0: Double, kind: LegKind, tags: Map<String, String>): Double {
            val len = 300 + 450 * rng.nextDouble()
            val line = grow(x0, y0, th0, len, kind, seed + nodes.size * 7 + ways.size * 13, skipNear = 90.0) ?: return Double.NaN
            val tag = -100.0 - ways.size
            ways += GenWay(id(), tags, line.first, line.second)
            for (k in line.first.indices) occupy(line.first[k], line.second[k], tag)
            return tag
        }

        /**
         * Cuts the stub [tag] back where it comes within [STUB_CLEAR] of the leg laid since route
         * point [from] (it can run beside the start of the new road for a while), or drops it if
         * that leaves too little.
         */
        private fun trimStub(tag: Double, from: Int) {
            if (tag.isNaN()) return
            // Laid just before the leg, so it's the last way.
            val wi = ways.size - 1
            if (wi < 0 || -100.0 - wi != tag) return
            val w = ways[wi]
            var cut = w.xs.size
            for (k in 12 until w.xs.size) {
                val cx = floor(w.xs[k] / CELL).toLong(); val cy = floor(w.ys[k] / CELL).toLong()
                var hit = false
                for (a in -1..1) for (b in -1..1) for (j in routeOcc[((cx + a) shl 32) or ((cy + b) and 0xffffffffL)] ?: continue)
                    if (j >= from && hypot(xs[j] - w.xs[k], ys[j] - w.ys[k]) < STUB_CLEAR) hit = true
                if (hit) { cut = k - 4; break }
            }
            if (cut >= w.xs.size) return
            // (Its occupancy stays: the ground it would have taken is kept clear all the same.)
            if (cut < 20) ways.removeAt(wi) else ways[wi] = GenWay(w.id, w.tags, w.xs.copyOf(cut), w.ys.copyOf(cut))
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
            // Legs end where the route does (a loop's last leg runs on until it's home).
            val end = (xs.size - 1) * STEP
            legs[legs.size - 1] = legs.last().let { Leg(it.kind, it.name, it.s0, end) }
            val route = Polyline(xs.toDoubleArray(), ys.toDoubleArray())
            val profile = profile()
            routeWays()
            villages()
            water()
            landmarks(profile)
            spaceMarkers(route)
            return RoutePlan(p, route, legs, profile, ways, ponds, nodes, dips, selfX.map { it[0] * STEP to it[1] * STEP }, vistas, peaks, falls)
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
            val out = DoubleArray(n) { i -> var sum = 0.0; var c = 0; for (k in max(0, i - r)..min(n - 1, i + r)) { sum += h[k]; c++ }; sum / c }
            // A loop ends at the height it started at: the difference is spread over the whole ride.
            if (p.loop && n > 1) { val d = out[n - 1] - out[0]; for (i in 0 until n) out[i] -= d * i / (n - 1) }
            meet(out)
            return out
        }

        /**
         * Where the route crosses itself both passes are at one height: each is eased to meet the
         * other (gently: over as far as keeps the extra grade under 3%), and level across the
         * crossroads. A loop's two ends are held together the same way.
         */
        private fun meet(out: DoubleArray) {
            val n = out.size
            if (selfX.isEmpty() || n < 2) return
            val pairs = selfX.map { it[0].coerceIn(0, n - 1) to it[1].coerceIn(0, n - 1) } + (if (p.loop) listOf(0 to n - 1) else emptyList())
            repeat(12) {
                for ((a, b) in pairs) {
                    val target = (out[a] + out[b]) / 2
                    for (c in intArrayOf(a, b)) {
                        val d = target - out[c]
                        if (abs(d) < 1e-4) continue
                        val reach = max(150.0, abs(d) / 0.03)
                        val m = (reach / STEP).toInt()
                        for (k in max(0, c - m)..min(n - 1, c + m)) out[k] += d * (1 - Noise.smoothstep(40.0, reach, abs(k - c) * STEP))
                    }
                }
            }
            for ((a, b) in pairs) {
                val h = (out[a] + out[b]) / 2
                for (c in intArrayOf(a, b)) for (k in max(0, c - 12)..min(n - 1, c + 12))
                    out[k] += (h - out[k]) * (1 - Noise.smoothstep(25.0, 60.0, abs(k - c) * STEP))
            }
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
            // Where the route crosses this road (metres along it), for what's built on it to keep clear of.
            val at = selfX.flatMap { it.toList() }.filter { it > i0 && it < i1 }.sorted().map { (it - i0) * STEP }
            val t = if (at.isEmpty()) tags else tags + (CROSSROADS to at.joinToString(",") { "%.0f".format(java.util.Locale.ROOT, it) })
            ways += GenWay(id(), t, DoubleArray(i1 - i0 + 1) { xs[i0 + it] }, DoubleArray(i1 - i0 + 1) { ys[i0 + it] })
        }

        /** Where brooks cross the route, and which of them are rivers under a bridge. */
        private fun planCrossings() {
            if (p.water <= 0.0) return
            val len = (xs.size - 1) * STEP
            val junctions = legs.drop(1).map { it.s0 }
            val crossroads = selfX.flatMap { listOf(it[0] * STEP, it[1] * STEP) }
            fun okAt(s: Double) = s > 150 && s < len - 150 && junctions.none { abs(it - s) < 120 } && crossings.none { abs(it - s) < 300 } &&
                crossroads.none { abs(it - s) < 250 }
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

        /**
         * Towns every 40 to 60 km of a long ride, villages between (as many as the slider asks),
         * each with side roads (and so houses and farms), a church, a store and a historical
         * marker; and now and then a lone side road elsewhere along the maintained roads.
         */
        private fun villages() {
            if (p.villages <= 0.0) return
            val maintained = legs.filter { it.kind != LegKind.CLASS_VI }
            val total = maintained.sumOf { it.length }
            if (total < 300) return
            val len = (xs.size - 1) * STEP
            fun free(s: Double, gap: Double, taken: List<Double>) =
                taken.none { abs(it - s) < gap } && crossings.none { abs(it - s) < 150 } && s > 300 && s < len - 300
            // Towns on long rides, on a maintained road as near the planned spot as there is one.
            val towns = ArrayList<Double>()
            if (len > 30_000) {
                var want = 20_000 + 25_000 * rng.nextDouble()
                while (want < len - 15_000) {
                    val near = maintained.filter { it.length > 600 }.minByOrNull { l -> abs((l.s0 + l.s1) / 2 - want) }
                    if (near != null && abs((near.s0 + near.s1) / 2 - want) < 15_000) {
                        val s = (near.s0 + near.s1) / 2 + (near.length / 2 - 300) * (rng.nextDouble() - 0.5)
                        if (free(s, 20_000.0, towns)) towns += s
                    }
                    want += 40_000 + 20_000 * rng.nextDouble()
                }
            }
            val count = max(if (p.villages >= 0.3 && towns.isEmpty()) 1 else 0, (p.villages * total / 6500).roundToInt())
            val villages = ArrayList<Double>()
            repeat(count * 4) {
                if (villages.size >= count) return@repeat
                val leg = pickWeighted(maintained) ?: return@repeat
                if (leg.length < 300) return@repeat
                val s = leg.s0 + 120 + (leg.length - 240) * rng.nextDouble()
                if (!free(s, 2500.0, villages + towns)) return@repeat
                villages += s
            }
            for (s in towns.map { it to true } + villages.sorted().map { it to false }) settle(s.first, s.second)
            fuelStops()
            // A few lone side roads (farms and camps) between villages.
            val lone = (p.villages * total / 2200).roundToInt()
            repeat(lone) {
                val leg = pickWeighted(maintained) ?: return@repeat
                if (leg.length > 300) sideRoad(leg.s0 + 120 + (leg.length - 240) * rng.nextDouble(), leg)
            }
        }

        /** A village (or, [town], a bigger place) on the route at [s]. */
        private fun settle(s: Double, town: Boolean) {
            val name = if (town) names.town() else names.village()
            val leg = legs.firstOrNull { s >= it.s0 && s <= it.s1 } ?: return
            val lanes = if (town) 6 + (p.villages * 4).toInt() + rng.nextInt(3) else 2 + (p.villages * 3).toInt() + rng.nextInt(2)
            val spacing = if (town) 150.0 else 130.0
            repeat(lanes) { k -> sideRoad(s + (k - lanes / 2.0) * spacing + rng.nextDouble() * 60, leg) }
            val (px0, py0, _) = at(s)
            nodes += GenNode(id(), mapOf("place" to if (town) "town" else "village", "name" to name, MARKER to "yes"), px0, py0)
            val (cx, cy, ch) = at(s + 40)
            val side = if (rng.nextBoolean()) 1 else -1
            nodes += GenNode(id(), mapOf("amenity" to "place_of_worship", "religion" to "christian", "name" to "$name ${names.pick(CHURCHES)}"),
                cx - sin(ch) * side * 32, cy + cos(ch) * side * 32)
            val (sx, sy, sh2) = at(s - 70)
            nodes += GenNode(id(), mapOf("shop" to "general", "name" to "$name General Store"), sx + sin(sh2) * side * 25, sy - cos(sh2) * side * 25)
            val (mx, my, _) = at(s + 160)
            nodes += GenNode(id(), mapOf("historic" to "marker", "name" to "$name ${names.pick(HISTORY)}"), mx, my)
        }

        /** Where fuel can be had along the route (metres along it). */
        private val fuelAt = ArrayList<Double>()

        /** A gas station by a paved road at [s] along the route, named after [place] or not. */
        private fun gasStation(s: Double, place: String?) {
            if (fuelAt.any { abs(it - s) < 1500 }) return
            val (x, y, h) = at(s)
            val side = if (rng.nextBoolean()) 1 else -1
            val name = if (place != null && rng.nextDouble() < 0.5) "$place Gas & Grocery" else names.pick(FUEL_NAMES)
            nodes += GenNode(id(), mapOf("amenity" to "fuel", "name" to name), x - sin(h) * side * 20, y + cos(h) * side * 20)
            fuelAt += s
        }

        /**
         * Gas stations: in every town on a paved road, in some villages on one, and (so no part
         * of a long ride is out of reach of fuel) on the paved road nearest the middle of any long
         * stretch without; never on gravel or Class VI.
         */
        private fun fuelStops() {
            val len = (xs.size - 1) * STEP
            val places = nodes.filter { it.tags["place"] == "town" || it.tags["place"] == "village" }
            for (n in places) {
                val s = projectAlong(n.x, n.y)
                val leg = legs.firstOrNull { s >= it.s0 && s <= it.s1 } ?: continue
                if (!leg.kind.paved) continue
                val town = n.tags["place"] == "town"
                if (!town && rng.nextDouble() > 0.45) continue
                // Out at the edge of town, on the paved road.
                for (off in doubleArrayOf(260.0, -260.0, 380.0, -380.0)) {
                    val at = s + off
                    if (at > leg.s0 + 40 && at < leg.s1 - 40 && crossings.none { abs(it - at) < 120 }) { gasStation(at, n.tags["name"]); break }
                }
            }
            // No stretch longer than FUEL_GAP without (from the start, where the tank's full).
            val paved = legs.filter { it.kind.paved && it.length > 200 }
            repeat(40) {
                val stops = (listOf(0.0) + fuelAt.sorted() + listOf(len))
                val gap = stops.zipWithNext().firstOrNull { (a, b) -> b - a > FUEL_GAP } ?: return
                val mid = (gap.first + gap.second) / 2
                val leg = paved.filter { l -> l.s1 > gap.first + 2000 && l.s0 < gap.second - 2000 }.minByOrNull { l -> abs((l.s0 + l.s1) / 2 - mid) } ?: return
                val at = ((leg.s0 + leg.s1) / 2).coerceIn(leg.s0 + 60, leg.s1 - 60).let { a -> if (abs(a - mid) > FUEL_GAP / 2) a else mid.coerceIn(leg.s0 + 60, leg.s1 - 60) }
                val before = fuelAt.size
                gasStation(at, null)
                if (fuelAt.size == before) return
            }
        }

        /** Metres along the route nearest (x, y). */
        private fun projectAlong(x: Double, y: Double): Double {
            var best = 0; var bd = Double.MAX_VALUE
            for (i in xs.indices step 2) { val d = (xs[i] - x) * (xs[i] - x) + (ys[i] - y) * (ys[i] - y); if (d < bd) { bd = d; best = i } }
            return best * STEP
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

        private val fallsSpots = ArrayList<DoubleArray>()

        /** Distance on the map from (x, y) to the nearest place already marked. */
        private fun markedNear(x: Double, y: Double): Double =
            nodes.filter { it.tags[MARKER] == "yes" }.minOfOrNull { hypot(it.x - x, it.y - y) } ?: Double.MAX_VALUE

        /** Falls at spot (x, y, upstream heading, brook width). */
        private fun addFalls(spot: DoubleArray) {
            val fx = spot[0]; val fy = spot[1]; val up = spot[2]
            val height = (13 + 12 * rng.nextDouble()) * (0.75 + 0.5 * p.hills)
            val fw = max(10.0, spot[3] * 3.0 + 5 * rng.nextDouble())
            falls += GenFalls(fx, fy, up, height, fw)
            nodes += GenNode(id(), mapOf("waterway" to "waterfall", "name" to names.word() + " Falls", MARKER to "yes",
                "nwadv:height" to "%.1f".format(java.util.Locale.US, height), "nwadv:width" to "%.1f".format(java.util.Locale.US, fw),
                "nwadv:up" to "%.4f".format(java.util.Locale.US, up)), fx, fy)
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
                // Falls a little way upstream on a hilly route, in sight of the road: the brook
                // comes over a ledge between the trees.
                if (p.hills >= 0.3 && !river && a != null) {
                    val i = (1 until a.first.size).firstOrNull { hypot(a.first[it] - x, a.second[it] - y) >= FALLS_OFF }
                    if (i != null && i + 3 < a.first.size && a.first.size > 12) {
                        val spot = doubleArrayOf(a.first[i], a.second[i], atan2(a.second[i + 3] - a.second[i], a.first[i + 3] - a.first[i]), width)
                        if (rng.nextDouble() < 0.12) addFalls(spot) else fallsSpots += spot
                    }
                }
            }
            // Every hilly route has falls somewhere.
            // (Away from the villages, so it's a sight of its own.)
            if (falls.isEmpty() && fallsSpots.isNotEmpty()) addFalls(fallsSpots.maxBy { sp -> markedNear(sp[0], sp[1]) })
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

        /**
         * Overlooks at high points (with the land falling away below), erratics beside the dirt
         * roads (now and then a big one with a name), and a summit with a fire tower at the top
         * of each long stretch of the ride.
         */
        private fun landmarks(profile: DoubleArray) {
            if (p.villages <= 0.0 && p.hills <= 0.0) return
            val len = (xs.size - 1) * STEP
            // Overlooks: the highest point in each stretch.
            val n = max(1, (len / 6000).roundToInt())
            if (p.hills >= 0.2) for (k in 0 until n) {
                val i0 = (k * profile.size / n).coerceAtLeast(30); val i1 = ((k + 1) * profile.size / n).coerceAtMost(profile.size - 30)
                if (i1 <= i0) continue
                // The high points of the stretch, highest first: the first with a view out over
                // open country (no other part of the route in it) gets the overlook.
                val picks = ArrayList<Int>()
                for (i in (i0 until i1).sortedByDescending { profile[it] }) {
                    if (picks.size >= 6) break
                    if (picks.any { abs(it - i) < 60 } || legs.drop(1).any { abs(it.s0 - i * STEP) < 100 }) continue
                    val (px, py, _) = at(i * STEP)
                    if (markedNear(px, py) < MARKER_GAP + 50) continue
                    picks += i
                }
                var placed = false
                for (best in picks) {
                    val (x, y, h) = at(best * STEP)
                    val side = if (rng.nextBoolean()) 1 else -1
                    val dir = vista(x, y, h, side, 1.0) ?: continue
                    overlook(x, y, dir)
                    placed = true
                    break
                }
                // Twisty country with no long view clear of the route: a smaller one, a hollow off
                // the highest point.
                if (!placed && picks.isNotEmpty()) {
                    val (x, y, h) = at(picks[0] * STEP)
                    val dir = h + (if (rng.nextBoolean()) 1 else -1) * PI / 2
                    overlook(x, y, dir)
                    dips += GenDip(x + cos(dir) * 330, y + sin(dir) * 330, 230.0, 25 + 45 * p.hills)
                }
            }
            // Erratics beside the dirt roads; one in a dozen kilometres or so is one people know by name.
            val dirt = legs.filter { !it.kind.paved && it.length > 300 }
            val dirtLen = dirt.sumOf { it.length }
            val boulders = (max(p.villages, 0.3) * dirtLen / 2500).roundToInt()
            val named = max(if (dirtLen > 1500) 1 else 0, (dirtLen / 12_000).roundToInt())
            repeat(boulders) { k ->
                val leg = pickWeighted(dirt) ?: return@repeat
                val s = leg.s0 + 100 + (leg.length - 200) * rng.nextDouble()
                val (x, y, h) = at(s)
                val side = if (rng.nextBoolean()) 1 else -1
                val big = k < named
                val tags = HashMap<String, String>()
                tags["natural"] = "stone"
                tags["height"] = "%.0f".format(java.util.Locale.US, if (big) 7.0 + 3 * rng.nextDouble() else 4.0 + 4 * rng.nextDouble())
                if (big) { tags["name"] = names.word() + " Rock"; tags[MARKER] = "yes" }
                nodes += GenNode(id(), tags, x - sin(h) * side * 26, y + cos(h) * side * 26)
            }
            // A summit, with a fire tower, at the top of the ride (and of every 60 km or so of a long one).
            if (p.villages >= 0.2 || p.hills >= 0.3) {
                val stretches = max(1, (len / 60_000).roundToInt())
                for (k in 0 until stretches) {
                    val i0 = max(30, k * profile.size / stretches); val i1 = min(profile.size - 30, (k + 1) * profile.size / stretches)
                    if (i1 - i0 < 70) continue
                    var best = -1
                    for (i in i0 until i1) {
                        if (best >= 0 && profile[i] <= profile[best]) continue
                        val (px, py, _) = at(i * STEP)
                        if (markedNear(px, py) >= MARKER_GAP + 50 || best < 0) best = i
                    }
                    val (x, y, h) = at(best * STEP)
                    val side = if (rng.nextBoolean()) 1 else -1
                    val word = names.word()
                    val tx = x - sin(h) * side * 70; val ty = y + cos(h) * side * 70
                    val dir = vista(x, y, h, side, 0.7)
                    val tags = HashMap(mapOf("natural" to "peak", "name" to "$word Mountain", "ele" to "%.0f".format(java.util.Locale.US, profile[best] + 12), MARKER to "yes"))
                    if (dir != null) tags["nwadv:view"] = "%.4f".format(java.util.Locale.US, dir)
                    nodes += GenNode(id(), tags, tx, ty)
                    if (p.villages >= 0.2) nodes += GenNode(id(), mapOf("man_made" to "tower", "tower:type" to "observation", "height" to "18", "name" to "$word Mountain Fire Tower"), tx, ty)
                }
            }
        }

        private fun overlook(x: Double, y: Double, dir: Double) {
            val tags = HashMap(mapOf("tourism" to "viewpoint", "name" to names.word() + " Overlook", MARKER to "yes"))
            tags["nwadv:view"] = "%.4f".format(java.util.Locale.US, dir)
            nodes += GenNode(id(), tags, x + cos(dir) * 14, y + sin(dir) * 14)
        }

        /**
         * A view from (x, y) on the route (heading [h]): the direction, off to one side (trying
         * [side] first), in which the country lies open for a few kilometres with no other part of
         * the route in it. There the land falls away into a valley ([scale] of the full depth),
         * with a hamlet down in it and mountains standing beyond. Null where there's no such view.
         */
        private fun vista(x: Double, y: Double, h: Double, side: Int, scale: Double): Double? {
            var best: Double? = null; var bestScore = 0.0
            for (sd in intArrayOf(side, -side)) for (off in doubleArrayOf(0.0, 0.35, -0.35, 0.7, -0.7)) {
                val dir = h + sd * PI / 2 + off
                var score = Double.MAX_VALUE
                var r = 350.0
                while (r <= 3400 && score > 0) {
                    for (a in doubleArrayOf(-0.4, 0.0, 0.4)) {
                        val c = routeClearance(x + cos(dir + a) * r, y + sin(dir + a) * r, 420.0)
                        score = min(score, c - min(r * 0.6, 320.0))
                    }
                    r += 175.0
                }
                if (score > bestScore) { bestScore = score; best = dir }
            }
            val dir = best ?: return null
            vistas += GenVista(x, y, dir, (70 + 150 * p.hills) * scale, 0.5)
            // Mountains beyond, the biggest straight ahead.
            val n = 2 + rng.nextInt(2)
            for (k in 0 until n) {
                val a = dir + if (k == 0) (rng.nextDouble() - 0.5) * 0.3 else (if (k % 2 == 1) 1 else -1) * (0.35 + 0.35 * rng.nextDouble())
                val r = 4600 + 3200 * rng.nextDouble()
                val px = x + cos(a) * r; val py = y + sin(a) * r
                if (routeClearance(px, py, 1600.0) < 1500) continue
                peaks += GenPeak(px, py, (260 + 420 * rng.nextDouble()) * (0.55 + 0.6 * p.hills) * if (k == 0) 1.15 else 0.85, 1500 + 1100 * rng.nextDouble())
            }
            // A hamlet in the valley: a church spire and a few houses to pick out from up here.
            val ha = dir + (rng.nextDouble() - 0.5) * 0.35; val hr = 1500 + 800 * rng.nextDouble()
            nodes += GenNode(id(), mapOf("place" to "hamlet", "name" to names.village()), x + cos(ha) * hr, y + sin(ha) * hr)
            return dir
        }

        /**
         * Keeps the marked places (the ones the GPS shows and the ride announces) apart: a town or
         * village over a summit, over falls, over an overlook, over a boulder, at least
         * [MARKER_GAP] metres apart along the route and on the map. The others are still there,
         * just not marked.
         */
        private fun spaceMarkers(route: Polyline) {
            fun rank(t: Map<String, String>) = when {
                t["place"] == "town" -> 0; t["place"] == "village" -> 1; t["natural"] == "peak" -> 2
                t["waterway"] == "waterfall" -> 3; t["tourism"] == "viewpoint" -> 4; else -> 5
            }
            val o = DoubleArray(2)
            val marked = nodes.withIndex().filter { it.value.tags[MARKER] == "yes" }
                .map { (i, nd) -> route.project(nd.x, nd.y, 0.0, Double.MAX_VALUE, o); Triple(i, o[0], rank(nd.tags)) }
                .sortedWith(compareBy({ it.third }, { it.second }))
            val kept = ArrayList<Triple<Int, Double, Int>>()
            for (m in marked) {
                val nd = nodes[m.first]
                val clash = kept.any { k -> abs(k.second - m.second) < MARKER_GAP || hypot(nodes[k.first].x - nd.x, nodes[k.first].y - nd.y) < MARKER_GAP * 0.6 }
                if (!clash || m.third <= 1 && kept.none { abs(it.second - m.second) < 1000 }) kept += m
                else nodes[m.first] = GenNode(nd.id, nd.tags - MARKER, nd.x, nd.y)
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
    /** How far up a brook from the road its falls are (m): close enough to see from the crossing. */
    private const val FALLS_OFF = 48.0
    private val DEBUG = System.getProperty("nwadv.genDebug") != null
    /** Tries at laying each leg before starting the route again. */
    private const val LEG_TRIES = 8
    /** How far behind the start a loop lines up to come home. */
    private const val APPROACH = 220.0
    /** Road ridden per metre of straight-line distance, making for home (until the ride shows otherwise). */
    private const val HOME_SLACK = 1.15
    /** A loop's waypoints take this much of its length to ride round (the rest is bends). */
    private const val GUIDE_SHARE = 0.8
    /** The route crosses itself at no shallower than 50 degrees... */
    private const val CROSS_SIN = 0.766
    /** ...and gets across within this many metres of first coming near. */
    private const val CROSS_SPAN = 260.0
    /** How close the road carrying on past a junction may come to the road the route turned onto. */
    private const val STUB_CLEAR = 70.0
    private const val MIN_LEG = 250.0
    /** Tag on the places the GPS marks and the ride announces. */
    const val MARKER = "nwadv:marker"
    /** Tag on a road the route crosses: where, in metres along it ("120,2210"). */
    const val CROSSROADS = "nwadv:crossroads"

    /** The [CROSSROADS] of a way's tags. */
    fun crossroads(tags: Map<String, String>): List<Double> =
        tags[CROSSROADS]?.split(",")?.mapNotNull { it.trim().toDoubleOrNull() } ?: emptyList()
    /** Longest stretch of a route (m) without a gas station, where there's a paved road to put one on. */
    const val FUEL_GAP = 120_000.0
    private val FUEL_NAMES = listOf("Granite State Fuel", "Pine Tree Gas", "Notch Fuel Stop", "Moose Country Store", "North Country Fuel",
        "Kettle Pond Gas", "Old Stage Fuel & Deli", "Ridgeline Gas", "Birch Hill Fuel", "Covered Bridge Gas")

    /** How close (m) two marked places may be. */
    const val MARKER_GAP = 1500.0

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
        fun town() = unique { pick(TOWN_A) + pick(TOWN_B) }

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
