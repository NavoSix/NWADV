package com.northwoodsadv.ride.screens

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.ScreenAdapter
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.utils.Align
import com.northwoodsadv.ride.NwadvGame
import com.northwoodsadv.ride.gen.RouteParams
import com.northwoodsadv.ride.physics.Difficulty
import com.northwoodsadv.ride.physics.SteerMode
import com.northwoodsadv.ride.render.Season

/**
 * Between choosing a route and riding it: the play mode (free ride or Adventure), the riding
 * assists, the conditions (season, time of day, how fast it passes) and the group on tabs, then *Confirm and start*. Choices are remembered for
 * the next ride.
 */
class RideSetupScreen(
    private val game: NwadvGame,
    private val params: RouteParams,
    /** Where Back goes: the menu, or the generator the route came from. */
    private val back: () -> Unit = { game.toMenu() },
) : ScreenAdapter() {
    private enum class Tab(val label: String) { MODE("Mode"), ASSISTS("Riding assists"), CONDITIONS("Conditions"), GROUP("Group ride") }
    private var tab = Tab.MODE

    override fun render(delta: Float) {
        Gdx.gl.glClearColor(0.07f, 0.1f, 0.08f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
        if (Gdx.input.isKeyJustPressed(Input.Keys.ESCAPE) || Gdx.input.isKeyJustPressed(Input.Keys.BACK)) { back(); return }
        val ui = game.ui
        val s = game.settings
        val u = ui.u
        ui.begin()
        ui.text("RIDE SETUP", u * 3, ui.h - u * 2.5f, ORANGE, Align.left, ui.big)
        val bike = com.northwoodsadv.ride.bikes.Bikes.byId(s.bikeId)
        val save = s.rideSave(params.saveKey)?.takeIf { it.routeHash == params.identity }
        val where = if (save != null) "continuing at ${s.distance(save.along)}" else "from the start"
        ui.text("${params.title} (${params.summary(s.imperial)}) on ${bike.shortDisplayName}, $where", u * 3, ui.h - u * 8.5f, Color.LIGHT_GRAY, Align.left, ui.font, ui.w - u * 6)

        // Tabs.
        val x0 = u * 3; val w = ui.w - u * 6
        val tabH = u * 4.2f
        var y = ui.h - u * 16f
        val tabW = (w - u) / Tab.entries.size
        for ((k, t) in Tab.entries.withIndex())
            if (ui.button(t.label, x0 + k * (tabW + u), y, tabW, tabH, active = t == tab)) tab = t
        ui.rect(x0, y - u * 0.5f, w, u * 0.25f, ORANGE)

        // Toggles, two to a row, below the tabs and above the buttons at the bottom.
        val btnH = u * 4.6f
        val rows = 4
        val sh = minOf(u * 5.2f, (y - u * 1.6f - (u * 3 + btnH + u * 1.5f) - (rows - 1) * u * 0.8f) / rows)
        var sy = y - u * 1.6f - sh
        var col = 0
        val tw = (w - u) / 2
        fun toggle(label: String, value: String, onClick: () -> Unit) {
            if (ui.button("$label\n$value", x0 + col * (tw + u), sy, tw, sh)) { onClick(); s.save() }
            col++
            if (col == 2) { col = 0; sy -= sh + u * 0.8f }
        }
        when (tab) {
            Tab.MODE -> {
                toggle("Play mode", if (s.adventure) "Adventure mode" else "Free ride") { s.adventure = !s.adventure }
                val tank = "%s tank".format(if (s.imperial) "%.1f gal".format(bike.spec.fuelTankL / com.northwoodsadv.ride.physics.Fuel.US_GALLON) else "%.0f L".format(bike.spec.fuelTankL))
                val note = if (!s.adventure) "Free ride: just ride. No fuel to watch."
                    else "Adventure mode: ${bike.shortDisplayName} sets off with a full $tank and burns fuel like the real bike, " +
                        "more at high revs, wide open throttle and high speed. Gas stations are on paved roads near towns: pull up at the pumps " +
                        "and fill up. Run dry and you'll have to call a clubmate to bring a can."
                ui.text(note, x0, sy - u * 1.5f, Color.LIGHT_GRAY, Align.left, ui.font, w, true)
            }
            Tab.ASSISTS -> {
                val a = s.assists
                toggle("Difficulty", s.difficulty.label) { s.difficulty = Difficulty.entries[(s.difficulty.ordinal + 1) % Difficulty.entries.size] }
                toggle("Steering", a.steerMode.label) { a.steerMode = if (a.steerMode == SteerMode.LEAN) SteerMode.COUNTERSTEER else SteerMode.LEAN }
                toggle("ABS", when { a.absFront && a.absRear -> "On"; a.absFront -> "Front only"; else -> "Off" }) {
                    when {
                        a.absFront && a.absRear -> a.absRear = false
                        a.absFront -> a.absFront = false
                        else -> { a.absFront = true; a.absRear = true }
                    }
                }
                toggle("Traction control", if (a.tractionControl) "On" else "Off") { a.tractionControl = !a.tractionControl }
                toggle("Wheelie control", if (a.wheelieControl) "On" else "Off") { a.wheelieControl = !a.wheelieControl }
                toggle("Gears", if (a.autoShift) "Auto shift" else "Manual") { a.autoShift = !a.autoShift }
                toggle("Walking pace", if (a.lowSpeedBalance) "Feet down" else "Off") { a.lowSpeedBalance = !a.lowSpeedBalance }
            }
            Tab.CONDITIONS -> {
                toggle("Season", if (s.season == Season.FALL) "Fall foliage" else "Summer") { s.season = if (s.season == Season.FALL) Season.SUMMER else Season.FALL }
                toggle("Start time", START_TIMES.firstOrNull { it.first == s.startHour }?.second ?: "Morning") {
                    val i = START_TIMES.indexOfFirst { it.first == s.startHour }
                    s.startHour = START_TIMES[(i + 1) % START_TIMES.size].first
                }
                toggle("Time speed", TIME_SPEEDS.firstOrNull { it.first == s.timeSpeed }?.second ?: "30x") {
                    val i = TIME_SPEEDS.indexOfFirst { it.first == s.timeSpeed }
                    s.timeSpeed = TIME_SPEEDS[(i + 1) % TIME_SPEEDS.size].first
                }
            }
            Tab.GROUP -> {
                val n = s.groupRiders
                toggle("Riders with you", if (n == 0) "None: riding alone" else if (n == 1) "1 rider" else "$n riders") {
                    s.groupRiders = (s.groupRiders + 1) % (com.northwoodsadv.ride.group.GroupRide.MAX_RIDERS + 1)
                    s.groupSlot = s.groupSlot.coerceAtMost(s.groupRiders)
                }
                if (n > 0) toggle("Your place", placeName(s.groupSlot.coerceAtMost(n), n)) { s.groupSlot = (s.groupSlot.coerceAtMost(n) + 1) % (n + 1) }
                if (n > 0) toggle("Their pace", s.groupPace.label) {
                    val all = GROUP_PACES
                    s.groupPace = all[(all.indexOf(s.groupPace) + 1) % all.size]
                }
                val note = if (n == 0) "Add riders from the club to ride as a group."
                    else PACE_NOTES[s.groupPace] + " They keep about two seconds apart on tarmac, more on dirt, and take hero sections one at a time; " +
                        "those in front wait for the rest. Pass someone and you take their place; change places from the pause menu."
                ui.text(note, x0, if (n > 0) sy - u * 1.5f else y - u * 1.6f - sh - u * 1.5f, Color.LIGHT_GRAY, Align.left, ui.font, w, true)
            }
        }

        if (ui.button("Back", x0, u * 3, w * 0.25f, btnH)) { ui.endFrame(); back(); return }
        if (ui.button("Confirm and start", x0 + w * 0.6f, u * 3, w * 0.4f, btnH, active = true)) {
            ui.endFrame(); game.beginRide(params); return
        }
        ui.endFrame()
    }

    companion object {
        /** "Leading", "2nd", ..., "Sweep (at the back)" for a place in a group of [riders] + 1. */
        fun placeName(slot: Int, riders: Int): String = when {
            slot == 0 -> "Leading"
            slot == riders -> "Sweep (at the back)"
            else -> "${slot + 1}${if (slot + 1 == 2) "nd" else if (slot + 1 == 3) "rd" else "th"} in line"
        }
        val GROUP_PACES = listOf(com.northwoodsadv.ride.physics.RidingStyle.LEISURELY, com.northwoodsadv.ride.physics.RidingStyle.SPIRITED, com.northwoodsadv.ride.physics.RidingStyle.QUICK)
        private val PACE_NOTES = mapOf(
            com.northwoodsadv.ride.physics.RidingStyle.LEISURELY to "Leisurely: at the speed limits, easy in the corners, picking their way through the Class VI.",
            com.northwoodsadv.ride.physics.RidingStyle.SPIRITED to "Spirited: quicker on the straights and the long sweepers, and a good clip on the Class VI.",
            com.northwoodsadv.ride.physics.RidingStyle.QUICK to "Quick: well over the limits, and the Class VI as fast as it goes; a fall now and then.",
            com.northwoodsadv.ride.physics.RidingStyle.STEADY to "",
        )
        private val ORANGE = Color(0.95f, 0.6f, 0.2f, 1f)
        /** Start-of-ride times: hour of day, or -1 for the real clock. */
        val START_TIMES = listOf(9.0 to "Morning", 13.0 to "Afternoon", 17.75 to "Golden hour", 21.5 to "Night", 5.5 to "Dawn", -1.0 to "Real clock")
        /** How fast the day passes (1 = real time; 60x = a day in 24 minutes). */
        val TIME_SPEEDS = listOf(1.0 to "Real time", 10.0 to "10x", 30.0 to "30x", 60.0 to "60x", 120.0 to "120x")
    }
}
