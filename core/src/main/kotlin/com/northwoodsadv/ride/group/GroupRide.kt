package com.northwoodsadv.ride.group

import com.northwoodsadv.ride.bikes.BikeModel
import com.northwoodsadv.ride.geo.Polyline
import com.northwoodsadv.ride.osm.RoadKind
import com.northwoodsadv.ride.physics.Assists
import com.northwoodsadv.ride.physics.Autopilot
import com.northwoodsadv.ride.physics.BikeContact
import com.northwoodsadv.ride.physics.Motorcycle
import com.northwoodsadv.ride.physics.RiderInput
import com.northwoodsadv.ride.world.Ground
import com.northwoodsadv.ride.world.GroundSample
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/**
 * Riding in a group: up to [MAX_RIDERS] computer riders strung out along the route ahead of
 * and behind the player, who rides at [playerSlot] (0 = leading). Each keeps a gap to the rider
 * in front that suits the speed and the going (two seconds on tarmac, more on dirt, a good
 * long gap through a hero section), and anyone ahead of a slower rider eases off, then pulls
 * over and waits, so the group stays together. Riders who can't be placed behind the player at
 * the start (the route begins where you are) roll out from the start once there's room.
 */
class GroupRide(
    private val route: Polyline,
    private val ground: Ground,
    models: List<Pair<BikeModel, String?>>,
    playerSlot: Int,
    playerAlong: Double,
    seed: Long = 1,
    /** How briskly the group rides. */
    val style: com.northwoodsadv.ride.physics.RidingStyle = com.northwoodsadv.ride.physics.RidingStyle.LEISURELY,
    /** The sights and places along the way, for a computer leader to stop at. */
    landmarks: List<com.northwoodsadv.ride.world.Landmark> = emptyList(),
) {
    class Rider(slot: Int, val model: BikeModel, val paint: String?, ground: Ground, route: Polyline) {
        /** Place in the line, 0 at the front; changes when someone is passed (a faller, mostly). */
        var slot = slot; internal set
        val bike = Motorcycle(model.spec, ground)
        val pilot = Autopilot(route, ground)
        val input = RiderInput()
        /** Rolled out onto the route yet (followers who started off the end of it wait). */
        var joined = false
        var along = 0.0
        internal var crashTimer = 0.0
        internal var stuckTimer = 0.0
        /** How brisk this rider is (their own pace, within a few per cent of the others'). */
        internal var pace = 1.0
        /** The speed limit being ridden to, eased down so nobody grabs a handful of brake mid-rock garden. */
        internal var cap = Double.MAX_VALUE
        internal var waiting = false
        /** Times put back on the route (after a crash, or caught up when hopelessly left behind). */
        var resets = 0; internal set
        var crashes = 0; internal set
    }

    /** The computer riders, front to back (the player's place is a gap in [slot] numbering). */
    val riders: List<Rider>
    /** The player's place in the line (0 = leading). Moves up when they pass someone. */
    var playerSlot = playerSlot; private set
    val size get() = riders.size + 1
    private val assists = Assists() // the defaults: everything on, feet down at a stop
    private val gs = GroundSample()
    private val p = DoubleArray(3)
    private var playerAlong = playerAlong
    private var playerSpeed = 0.0
    private val pressed = BooleanArray(MAX_RIDERS + 1)
    /** Development: told of crashes and riders put back. */
    var log: ((String) -> Unit)? = null

    init {
        require(models.size in 0..MAX_RIDERS)
        val rnd = java.util.Random(seed)
        riders = models.mapIndexed { i, (m, paint) ->
            Rider(if (i < playerSlot) i else i + 1, m, paint, ground, route).apply { pace = 0.95 + 0.08 * rnd.nextDouble(); pilot.style = style }
        }
        placeAround(playerAlong)
    }

    // --- stops at the sights -----------------------------------------------------------------

    /** Where a computer leader will pull over (none when the player leads: that's up to them). */
    val stops: List<RideStop> = RideStops.plan(route, landmarks, style, seed) { at -> (-2..6).none { inHero(at + it * 10.0) } }
    private val done = HashSet<RideStop>()
    /** The stop the leader has pulled over at, or null. */
    var atStop: RideStop? = null; private set
    private var stopWaited = 0.0
    /** Seconds the group has been gathered at [atStop]: it moves on once this reaches the stop's length. */
    var stopGathered = 0.0; private set
    private var stopReady = false

    /** The next stop ahead of the leader, if the leader is one of ours. */
    private fun nextStop(leader: Rider): RideStop? =
        if (playerSlot == 0) null else stops.firstOrNull { it !in done && it.along > leader.along - 8 }

    /** A line for the HUD about a stop: coming up, waiting for everyone, or how long until moving on. */
    val notice: String? get() {
        val leader = at(0) ?: return null
        atStop?.let { st ->
            return if (!stopReady) "Pulled over: ${st.kind.lowercase()}, ${st.name}. Waiting for everyone"
            else "Stopped: ${st.kind.lowercase()}, ${st.name}. Moving on in %d:%02d".format(
                (st.seconds - stopGathered).toInt().coerceAtLeast(0) / 60, (st.seconds - stopGathered).toInt().coerceAtLeast(0) % 60)
        }
        val st = nextStop(leader) ?: return null
        return if (st.along - leader.along < 500) "Lead rider pulling over ahead: ${st.kind.lowercase()}, ${st.name}" else null
    }

    private fun updateStop(dt: Double) {
        val st = atStop ?: return
        val leader = at(0)
        // Overtaken (the player rode on past): the stop's over.
        if (leader == null || leader.along > st.along + 15) { endStop(st); return }
        stopWaited += dt
        // Everyone in, stopped, behind the leader: or they've waited long enough for stragglers.
        val gathered = (1 until size).all { k ->
            val sl = slotState(k) ?: return@all true
            sl.second < 1.0 && st.along - sl.first < 40.0 + k * 30.0
        }
        if (gathered || stopWaited > GATHER_WAIT) stopReady = true
        if (stopReady) stopGathered += dt
        if (stopGathered >= st.seconds) endStop(st)
    }

    private fun endStop(st: RideStop) {
        done += st; atStop = null; stopWaited = 0.0; stopGathered = 0.0; stopReady = false
        log?.invoke("left the stop at ${st.name}")
    }

    /** The leader's share of a stop: slow to a halt at it, then hold there. Returns a speed cap. */
    private fun stopCap(r: Rider, u: Double): Double {
        if (r.slot != 0) return Double.MAX_VALUE
        if (atStop != null) return 0.0
        val st = nextStop(r) ?: return Double.MAX_VALUE
        val left = st.along - r.along
        if (left > u * u / 2.4 + 30) return Double.MAX_VALUE
        if (left < 2.0 && u < 0.6) { atStop = st; log?.invoke("stopped at ${st.name} (${st.kind}) at %.0f".format(r.along)); return 0.0 }
        return kotlin.math.sqrt(2 * 1.2 * max(0.0, left - 1.0))
    }

    /** Whether [r] is coming to, or stopped at, the group's stop (to pull over to the side). */
    private fun pullingOver(r: Rider): Boolean {
        val leader = at(0) ?: return false
        val st = atStop ?: nextStop(leader) ?: return false
        if (atStop == null && st.along - leader.along > 120) return false
        return r.along in st.along - 60.0 - r.slot * 40.0..st.along + 5
    }

    /** Put everyone in formation around the player at [at] (start of a ride, back to the start). */
    fun placeAround(at: Double) {
        playerAlong = at
        atStop = null; stopWaited = 0.0; stopGathered = 0.0; stopReady = false
        for (r in riders) {
            val s = at + (playerSlot - r.slot) * START_GAP
            if (s < 0 || s > route.length) { r.joined = false; r.along = s.coerceIn(0.0, route.length); continue }
            putOnRoute(r, s)
        }
    }

    /** The player moves to [slot] (from the pause menu): the group re-forms around them, stopped. */
    fun moveTo(slot: Int, at: Double) {
        val others = riders.sortedBy { it.slot }
        playerSlot = slot.coerceIn(0, riders.size)
        for ((i, r) in others.withIndex()) r.slot = if (i < playerSlot) i else i + 1
        placeAround(at)
    }

    /** Whoever is at [slot] (null: the player). */
    private fun at(slot: Int): Rider? = riders.firstOrNull { it.slot == slot }

    /**
     * Someone who has fallen or pulled up gets passed: the line is re-ordered so that each rider
     * follows whoever is actually in front of them, and nobody tries to ghost back through.
     */
    private fun reorder() {
        for (i in 0 until size - 1) {
            val a = slotState(i) ?: continue; val b = slotState(i + 1) ?: continue
            if (b.first <= a.first + PASSED) continue
            val ra = at(i); val rb = at(i + 1)
            if (ra == null) playerSlot = i + 1 else ra.slot = i + 1
            if (rb == null) playerSlot = i else rb.slot = i
            log?.invoke("slot ${i + 1} passed slot $i")
        }
    }

    /**
     * After the player is put back on the route (a fall, Reset): riders meant to be behind who
     * are now ahead are moved back behind, out of sight.
     */
    fun playerRespawned(at: Double) {
        playerAlong = at
        for (r in riders) {
            if (r.slot < playerSlot || !r.joined) continue
            val want = at - (r.slot - playerSlot) * START_GAP
            if (r.along > at - 4) { if (want >= 0) putOnRoute(r, want) else r.joined = false }
        }
    }

    /** Everyone has parked and got off (Enjoy the view): nobody moves until [unpark]. */
    var parked = false; private set

    fun park() { parked = true }

    /**
     * Back on the bikes after a stop to look around: the stop there (if any) is done with, and
     * everyone is set back on the road in their places around the player at [at], stopped.
     */
    fun unpark(at: Double) {
        if (!parked) return
        parked = false
        atStop?.let { endStop(it) }
        stops.filter { abs(it.along - at) < 400 }.forEach { done += it }
        playerAlong = at
        for (r in riders) {
            if (!r.joined) continue
            val s = at + (playerSlot - r.slot) * START_GAP
            if (s < 0 || s > route.length) { r.joined = false; r.along = s.coerceIn(0.0, route.length); continue }
            putOnRoute(r, s)
        }
    }

    fun update(dt: Double, player: Motorcycle, playerAlong: Double) {
        this.playerAlong = playerAlong
        this.player = player
        playerSpeed = player.forwardSpeed
        if (parked) return
        reorder()
        updateStop(dt)
        // Pressure passes up the line: someone close behind, or close behind someone who is
        // being pushed, means the riders in front pick up the pace.
        for (slot in size - 2 downTo 0) {
            val me = slotState(slot); val back = slotState(slot + 1)
            pressed[slot] = me != null && back != null && run {
                val gap = me.first - back.first
                val want = gapFor(back.first, max(back.second, 0.0))
                gap < 0.7 * want || (pressed[slot + 1] && gap < 1.3 * want)
            }
        }
        for (r in riders) {
            if (!r.joined) { tryJoin(r); continue }
            val crash = r.bike.crash
            if (crash != null) {
                r.crashTimer += dt
                if (r.crashTimer > 2.6) { r.crashes++; log?.invoke("slot ${r.slot} crashed at %.0f: $crash".format(r.along)); putOnRoute(r, r.along + 5) }
                continue
            }
            steer(r, dt)
            r.pilot.drive(r.bike, assists, r.input)
            r.bike.update(dt, r.input, assists)
            r.along = r.pilot.along
            // Wedged against something with nothing telling it to wait: back on the road a bit on.
            if (r.bike.speed < 0.4 && r.pilot.speedCap > 2) r.stuckTimer += dt else r.stuckTimer = 0.0
            if (r.stuckTimer > 8) { log?.invoke("slot ${r.slot} stuck at %.0f".format(r.along)); putOnRoute(r, r.along + 6) }
            catchUp(r)
        }
        // Bikes that touch push each other about, or go down together.
        for ((i, a) in riders.withIndex()) {
            if (!a.joined) continue
            if (BikeContact.resolve(player, a.bike)) touched("player", a)
            for (k in i + 1 until riders.size) if (riders[k].joined && BikeContact.resolve(a.bike, riders[k].bike)) touched("slot ${riders[k].slot}", a)
        }
    }

    /** Times bikes have touched (development). */
    var contacts = 0; private set

    private fun touched(who: String, r: Rider) {
        contacts++
        if (contacts % 60 == 1) log?.invoke("$who touched slot ${r.slot} at %.0f (u %.1f, %s)".format(r.along, r.bike.forwardSpeed, r.bike.crash ?: "up"))
    }

    /** Where the rider in front of the player is along the route, and their speed (null when leading). */
    fun aheadOfPlayer(): Pair<Double, Double>? = slotState(playerSlot - 1)

    /**
     * A speed limit for the player's own auto-ride, so it rides in the group like the others:
     * holding back from the rider in front. No limit when leading.
     */
    fun playerCap(along: Double, speed: Double): Double {
        val (a, v) = aheadOfPlayer() ?: return Double.MAX_VALUE
        val gap = a - along
        val want = gapFor(along, max(speed, 0.0))
        if (gap < MIN_GAP) return 0.0
        if (gap < 0.5 * want) return if (speed < 1.5) 0.0 else max(0.0, v)
        val cap = max(0.0, max(v, 0.0) + FOLLOW_GAIN * (gap - 0.8 * want))
        return max(cap, CRAWL)
    }

    /** The along-route position and speed of whoever rides at [slot], or null if nobody's there yet. */
    private fun slotState(slot: Int): Pair<Double, Double>? {
        if (slot == playerSlot) return playerAlong to playerSpeed
        val r = at(slot) ?: return null
        return if (r.joined && r.bike.crash == null) r.along to r.bike.forwardSpeed else if (r.joined) r.along to 0.0 else null
    }

    private fun steer(r: Rider, dt: Double) {
        val u = max(r.bike.forwardSpeed, 0.0)
        ground.sample(r.bike.x, r.bike.y, gs, false)
        val kind = ground.roads.getOrNull(gs.road)?.spec?.kind
        // On the rough stuff nobody hurries, and nobody stops in the middle of it unless they must.
        val rough = kind == null || kind == RoadKind.CLASS_VI || kind == RoadKind.TRAIL
        var cap = Double.MAX_VALUE
        var pace = r.pace
        var mustStop = false
        // In a hero section or just out of one: keep going (slowly) rather than stop on it or block its exit.
        val heroNear = inHero(r.along) || (1..5).any { inHero(r.along - it * 10.0) }
        // Follow the rider in front at a gap that suits the speed and the going there.
        slotState(r.slot - 1)?.let { (aAlong, aSpeed) ->
            val gap = aAlong - r.along
            val want = max(gapFor(r.along, u), gapFor(aAlong, u))
            val e = gap - want
            cap = min(cap, max(0.0, max(aSpeed, 0.0) + FOLLOW_GAIN * e))
            if (gap < (if (heroNear) 0.3 else 0.5) * want || gap < MIN_GAP) mustStop = true
            // A hero section just ahead with someone still in it: wait at the bottom, one at a time.
            if (!inHero(r.along)) {
                val entry = heroAhead(r.along)
                if (entry != null && inHero(aAlong - 4)) {
                    cap = min(cap, kotlin.math.sqrt(2 * 1.5 * max(0.0, entry - 4)))
                    if (entry < 8) mustStop = true
                }
            }
            // Dropped back: a touch quicker than their own comfortable pace to close up.
            if (e > 0) pace *= 1 + (e * 0.01).coerceAtMost(0.3)
        }
        // Wait for the rider behind: ease to their speed once the gap stretches, then stop.
        slotState(r.slot + 1)?.let { (bAlong, bSpeed) ->
            val gap = r.along - bAlong
            val want = max(gapFor(bAlong, max(bSpeed, 0.0)), gapFor(r.along, u))
            val slack = 0.35 * want + 6
            val e = gap - want
            if (e > 0) cap = min(cap, max(0.0, max(bSpeed, 0.0) * 1.1 + 0.4 * (slack - e)))
            if (e > 3 * slack && !heroNear) mustStop = true
        } ?: run {
            // The back marker not on the road yet (still to roll out at the start): wait for them.
            if (riders.any { !it.joined && it.slot > r.slot }) {
                val behindStart = r.along - riders.count { !it.joined && it.slot > r.slot } * START_GAP
                if (behindStart > START_GAP) { cap = 0.0; mustStop = true }
            }
        }
        // The end of the route: everyone pulls up in a line short of it.
        val stopAt = route.length - END_ROOM - r.slot * START_GAP
        val left = stopAt - r.along
        if (left < u * u / 3.0 + 40) { cap = min(cap, kotlin.math.sqrt(2 * 1.5 * max(0.0, left))); if (left < 2) mustStop = true }
        val sc = stopCap(r, u)
        if (sc < cap) { cap = sc; if (sc == 0.0) mustStop = true }
        if ((rough || heroNear) && !mustStop) cap = max(cap, CRAWL)
        // Once stopped, wait until there's room to get properly going rather than inching along.
        if (r.waiting && cap < RESTART) cap = 0.0
        r.waiting = cap < 0.6 && u < 1.0
        if (pressed[r.slot]) pace *= PRESSED_PACE
        // Eased: at most a gentle stop's worth of slowing a second (instant when it lifts).
        r.cap = if (cap >= r.cap) cap else max(cap, min(r.cap, u + 1.0) - CAP_DECEL * dt)
        r.pilot.speedCap = r.cap
        r.pilot.pace = pace.coerceAtMost(if (rough) 1.08 else 1.3)
        // Staggered on paved roads at speed, single file on dirt and in the woods.
        val paved = kind == RoadKind.HIGHWAY || kind == RoadKind.MAJOR || kind == RoadKind.MINOR
        r.pilot.lateral = when {
            // Pulling over at a stop: off to the right-hand side of the road, single file.
            pullingOver(r) -> -((ground.roads.getOrNull(gs.road)?.spec?.width ?: 4.0) / 2 - 0.9).coerceIn(0.6, 2.6)
            paved && u > 9 -> if (r.slot % 2 == 0) STAGGER else -STAGGER
            else -> 0.0
        }
    }

    private fun inHero(s: Double): Boolean {
        route.pointAt(s, p)
        ground.sample(p[0], p[1], gs, false)
        val road = ground.roads.getOrNull(gs.road) ?: return false
        return road.heroAt(gs.along) != null
    }

    /** Metres to the start of a hero section within [HERO_LOOK] ahead of [s], or null. */
    private fun heroAhead(s: Double): Double? {
        var d = 4.0
        while (d <= HERO_LOOK) { if (inHero(s + d)) return d; d += 4 }
        return null
    }

    /** Gap (m) to leave to the rider in front at [s] along the route, riding at [speed]. */
    fun gapFor(s: Double, speed: Double): Double {
        route.pointAt(s, p)
        ground.sample(p[0], p[1], gs, false)
        val road = ground.roads.getOrNull(gs.road)
        if (road != null && road.heroAt(gs.along) != null) return HERO_GAP // one at a time over the worst of it
        val (seconds, least) = when (road?.spec?.kind) {
            RoadKind.HIGHWAY, RoadKind.MAJOR, RoadKind.MINOR -> 2.0 to 14.0
            RoadKind.SERVICE -> 2.0 to 12.0
            RoadKind.GRAVEL -> 2.5 to 16.0
            RoadKind.CLASS_VI -> 3.0 to 18.0 + 10.0 * road.spec.roughness
            RoadKind.TRAIL, null -> 3.0 to 20.0
        }
        return max(least, seconds * speed)
    }

    /** Followers at the start of the route roll out once the rider in front has room. */
    private fun tryJoin(r: Rider) {
        if (r.slot < playerSlot) {
            // A leader whose place is past the end of the route (resumed near the finish): not this time.
            return
        }
        val (aAlong, _) = slotState(r.slot - 1) ?: return
        if (aAlong >= gapFor(0.0, 0.0)) putOnRoute(r, 0.0)
    }

    /**
     * Left well behind (a fall, a wrong move at a hero section): back in their place in the group,
     * but only while out of sight behind the player.
     */
    private fun catchUp(r: Rider) {
        if (r.slot < playerSlot) return // riders in front wait instead
        val ref = slotState(r.slot - 1) ?: return
        if (ref.first - r.along < LOST) return
        val s = ref.first - max(gapFor(ref.first, max(ref.second, 0.0)), 25.0)
        if (s >= 0 && s < playerAlong - 20 && playerAlong - r.along > LOST) {
            log?.invoke("slot ${r.slot} caught up from %.0f to %.0f".format(r.along, s)); putOnRoute(r, s)
        }
    }

    private var player: Motorcycle? = null

    /** Somewhere along the route at about [s] that's clear of the other bikes (stepping back if not). */
    private fun clearSpot(r: Rider, s: Double): Double {
        var at = s
        repeat(12) {
            route.pointAt(at, p)
            val busy = riders.any { it !== r && it.joined && near(it.bike, p) } || player?.let { near(it, p) } == true
            if (!busy || at <= 0) return at
            at = (at - 4).coerceAtLeast(0.0)
        }
        return at
    }

    private fun near(m: Motorcycle, q: DoubleArray) = (m.x - q[0]) * (m.x - q[0]) + (m.y - q[1]) * (m.y - q[1]) < 3.5 * 3.5

    private fun putOnRoute(r: Rider, s0: Double) {
        val s = clearSpot(r, s0)
        route.pointAt(s, p)
        val x = p[0]; val y = p[1]
        val q = route.pointAt(s + 4, DoubleArray(3))
        r.bike.reset(x, y, atan2(q[1] - y, q[0] - x))
        r.along = s; r.joined = true; r.cap = 0.0; r.crashTimer = 0.0; r.stuckTimer = 0.0; r.resets++
        r.pilot.relocate(s)
    }

    /** Along-route gaps front to back (positive: in order), the player included; null where a rider isn't out yet. */
    fun gaps(): List<Double?> {
        val order = (0 until size).map { slotState(it)?.first }
        return (0 until size - 1).map { i -> val a = order[i]; val b = order[i + 1]; if (a != null && b != null) a - b else null }
    }

    companion object {
        const val MAX_RIDERS = 4
        /** Spacing when the group is set out at a standstill. */
        const val START_GAP = 14.0
        const val HERO_GAP = 45.0
        /** Longest (s) a stopped leader waits for the group to gather before the stop clock starts anyway. */
        const val GATHER_WAIT = 150.0
        /** The front rider stops this far short of the end of the route. */
        const val END_ROOM = 8.0
        /** How far ahead a rider looks for a hero section to wait at. */
        const val HERO_LOOK = 40.0
        const val FOLLOW_GAIN = 0.35
        const val STAGGER = 0.9
        /** m/s² the speed limit from the group may fall at. */
        const val CAP_DECEL = 2.0
        /** Walking pace kept up on rough ground rather than stopping on it (m/s). */
        const val CRAWL = 2.2
        /** A rider who has stopped sets off again once they may do this (m/s). */
        const val RESTART = 2.0
        /** Never closer than this (m) to the rider in front, whatever the ground. */
        const val MIN_GAP = 7.0
        /** This far past the rider in front (m) and the two swap places in the line. */
        const val PASSED = 3.0
        /** A leader with the group close behind rides this much quicker than their own pace. */
        const val PRESSED_PACE = 1.2
        /** Further than this behind the rider in front and they're put back in place (when out of sight). */
        const val LOST = 160.0
    }
}
