package com.northwoodsadv.ride.screens

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.ScreenAdapter
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.utils.Align
import com.northwoodsadv.ride.NwadvGame
import com.northwoodsadv.ride.gen.RouteParams

/**
 * The start: the Northwoods Sampler, the route generator, the rider's recent routes, and the
 * bike, units and achievements.
 */
class MenuScreen(private val game: NwadvGame, private var message: String? = null) : ScreenAdapter() {
    private var scroll = 0f

    override fun render(delta: Float) {
        Gdx.gl.glClearColor(0.07f, 0.1f, 0.08f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
        val ui = game.ui
        val s = game.settings
        val u = ui.u
        ui.begin()
        ui.text("NORTHWOODS ADV", u * 3, ui.h - u * 2.5f, Color(0.95f, 0.6f, 0.2f, 1f), Align.left, ui.big)
        ui.text("Ride New Hampshire back roads, from the highway to the roughest Class VI", u * 3, ui.h - u * 8.5f, Color.LIGHT_GRAY)

        // Rides.
        val colW = ui.w * 0.48f
        var y = ui.h - u * 17f
        val bh = u * 4.6f
        fun label(p: RouteParams, top: String, sub: String = p.summary(s.imperial)): String {
            val save = s.rideSave(p.saveKey)?.takeIf { it.routeHash == p.encode().hashCode() }
            return if (save != null) "$top\nContinue at ${s.distance(save.along)}" else "$top\n$sub"
        }
        val sampler = RouteParams.SAMPLER
        val samplerSub = "${s.distance(sampler.meters)} of everything: highway, gravel, Class VI, hero sections"
        if (ui.button(label(sampler, "Ride the ${sampler.title}", samplerSub), u * 3, y, colW, bh * 1.15f, active = true)) { game.openRoute(sampler); ui.endFrame(); return }
        y -= bh * 1.15f + u
        if (ui.button("Generate a route...", u * 3, y, colW, bh)) { game.setScreen(GeneratorScreen(game)); ui.endFrame(); return }
        y -= bh + u * 1.5f
        val recent = s.recentRoutes()
        if (recent.isNotEmpty()) {
            ui.text("Your routes", u * 3, y, Color.GRAY)
            y -= u * 2.2f
            scroll = (scroll - ui.scroll * u * 3).coerceIn(0f, maxOf(0f, recent.size * (bh + u) - (y - u * 6)))
            var ry = y - bh + scroll
            for (p in recent) {
                if (ry < u * 6 || ry > y) { ry -= bh + u; continue }
                if (ui.button(label(p, p.title), u * 3, ry, colW, bh)) { game.openRoute(p); ui.endFrame(); return }
                ry -= bh + u
            }
        }

        // The bike, units and achievements. Assists and conditions are set when a ride is chosen.
        val sx = ui.w * 0.56f; val sw = ui.w * 0.40f
        var sy = ui.h - u * 17f
        val bikeName = com.northwoodsadv.ride.bikes.Bikes.byId(s.bikeId).shortDisplayName
        if (ui.button("Bike\n$bikeName", sx, sy, sw, u * 5.2f)) { game.setScreen(BikeSelectScreen(game)); ui.endFrame(); return }
        sy -= u * 5.2f + u
        if (ui.button("Units\n${if (s.imperial) "Imperial" else "Metric"}", sx, sy, sw, u * 5.2f)) { s.imperial = !s.imperial; s.save() }
        sy -= u * 5.2f + u
        if (ui.button("Achievements", sx, sy + u * 0.6f, sw, u * 4.6f)) { game.setScreen(AchievementsScreen(game)); ui.endFrame(); return }
        ui.text("Pick a ride to set the assists, season and time of day.", sx, sy - u * 2.5f, Color.GRAY, Align.left, ui.font, sw, true)

        message?.let { ui.text(it, u * 3, u * 5.5f, Color(1f, 0.5f, 0.4f, 1f), Align.left, ui.font, ui.w - u * 6, true) }
        ui.endFrame()
    }
}
