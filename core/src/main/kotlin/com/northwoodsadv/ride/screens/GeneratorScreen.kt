package com.northwoodsadv.ride.screens

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.ScreenAdapter
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.utils.Align
import com.northwoodsadv.ride.NwadvGame
import com.northwoodsadv.ride.gen.LegKind
import com.northwoodsadv.ride.gen.RouteGenerator
import com.northwoodsadv.ride.gen.RouteParams
import com.northwoodsadv.ride.gen.RoutePlan
import com.northwoodsadv.ride.geo.Polyline
import com.northwoodsadv.ride.osm.RoadClassifier
import com.northwoodsadv.ride.world.HeroSections
import com.northwoodsadv.ride.world.Road
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Make a route: a seed and sliders on the right, and on the left a map of the route it makes
 * (roads coloured by surface, hero sections in orange, brooks, ponds and landmarks) over its
 * elevation profile. The preview is planned on a worker thread as the sliders move.
 */
class GeneratorScreen(private val game: NwadvGame) : ScreenAdapter() {
    private var params = game.settings.generator

    private class Preview(val plan: RoutePlan, val heroes: List<DoubleArray>, val heroCount: Int,
                          /** Roads off the route (side roads, and roads the route turns off) and waterways. */
                          val others: List<com.northwoodsadv.ride.gen.GenWay>)
    @Volatile private var preview: Preview? = null
    @Volatile private var requested: RouteParams? = null
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "route-preview").apply { isDaemon = true } }

    init { request() }

    private fun request() {
        if (requested == params) return
        val p = params
        requested = p
        worker.execute {
            if (requested != p) return@execute // already superseded by a newer setting
            val plan = RouteGenerator.plan(p)
            // Hero sections, worked out exactly as the world will place them on each Class VI road.
            val spans = ArrayList<DoubleArray>(); var count = 0
            for (w in plan.ways) {
                if (w.tags["highway"] != "track") continue
                val spec = RoadClassifier.classify(w.tags) ?: continue
                val line = Polyline(w.xs, w.ys)
                for (h in HeroSections.place(spec, line.length, Road.seedFor(w.id), RouteGenerator.crossroads(w.tags))) {
                    count++
                    val n = 12
                    val pts = DoubleArray((n + 1) * 2)
                    val q = DoubleArray(3)
                    for (k in 0..n) { line.pointAt(h.s0 + h.length * k / n, q); pts[2 * k] = q[0]; pts[2 * k + 1] = q[1] }
                    spans += pts
                }
            }
            val others = plan.ways.filter { it.tags["waterway"] != null || !isRoute(plan, it.xs, it.ys) }
            if (requested == p) preview = Preview(plan, spans, count, others)
        }
    }

    override fun render(delta: Float) {
        Gdx.gl.glClearColor(0.07f, 0.1f, 0.08f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
        if (Gdx.input.isKeyJustPressed(Input.Keys.ESCAPE) || Gdx.input.isKeyJustPressed(Input.Keys.BACK)) { leave(); return }
        val ui = game.ui
        val s = game.settings
        val u = ui.u
        ui.begin()
        ui.text("ROUTE GENERATOR", u * 3, ui.h - u * 2.5f, ORANGE, Align.left, ui.big)

        // --- settings, right ---------------------------------------------------------------------
        val rx = ui.w * 0.58f; val rw = ui.w - rx - u * 3
        var ry = ui.h - u * 8.5f
        val bh = u * 4.2f
        ui.text("Seed ${params.seed}", rx, ry - bh / 2 + ui.lineHeight() / 2, Color.WHITE)
        val bw = u * 4.5f
        val randW = u * 9f
        if (ui.button("<", rx + rw - randW - 2 * (bw + u * 0.5f), ry - bh, bw, bh)) set(params.copy(seed = max(1, params.seed - 1)))
        if (ui.button(">", rx + rw - randW - (bw + u * 0.5f), ry - bh, bw, bh)) set(params.copy(seed = params.seed + 1))
        if (ui.button("Random", rx + rw - randW, ry - bh, randW, bh)) set(params.copy(seed = RouteParams.randomSeed()))
        ry -= bh + u
        // One-way, or a loop back to where it starts.
        val tw = (rw - u * 0.5f) / 2
        if (ui.button("One-way", rx, ry - bh, tw, bh, active = !params.loop)) set(params.copy(loop = false))
        if (ui.button("Loop", rx + tw + u * 0.5f, ry - bh, tw, bh, active = params.loop)) set(params.copy(loop = true))
        ry -= bh + u

        val btnH = u * 4.6f
        val gap = u * 0.6f
        val colW = (rw - gap) / 2
        val rows = 4
        val sh = ((ry - (u * 3 + btnH + u * 1.2f)) - (rows - 1) * gap) / rows
        var k = 0
        fun slider(label: String, text: String, v: Double, apply: (Double) -> RouteParams) {
            val x = rx + (k % 2) * (colW + gap); val y = ry - (k / 2 + 1) * sh - (k / 2) * gap
            val nv = ui.setting(label, text, v.toFloat(), x, y, colW, sh).toDouble()
            if (nv != v) set(apply(nv))
            k++
        }
        // Length goes up by ratios, so a quick ride and a week on the road both get room on the slider.
        val span = Math.log(RouteParams.MAX_MILES / RouteParams.MIN_MILES)
        slider("Length", s.distance(params.meters), Math.log(params.miles / RouteParams.MIN_MILES) / span) {
            params.copy(miles = niceMiles(RouteParams.MIN_MILES * Math.exp(it * span)))
        }
        slider("Hills", words(params.hills, "Flat", "Rolling", "Hilly", "Steep"), params.hills) { params.copy(hills = round(it)) }
        slider("Pavement", pct(params.pavement), params.pavement) { params.copy(pavement = round(it)) }
        slider("Twists", words(params.twists, "Straight", "Winding", "Twisty", "Tight"), params.twists) { params.copy(twists = round(it)) }
        slider("Class VI", pct(params.classVI), params.classVI) { params.copy(classVI = round(it)) }
        slider("Water", words(params.water, "Dry", "A few brooks", "Wet", "Soggy"), params.water) { params.copy(water = round(it)) }
        slider("Heroes", words(params.heroes, "None", "Rare", "Some", "Plenty"), params.heroes) { params.copy(heroes = round(it)) }
        slider("Villages", words(params.villages, "None", "Remote", "Some", "Busy"), params.villages) { params.copy(villages = round(it)) }

        if (ui.button("Back", rx, u * 3, rw * 0.3f, btnH)) { ui.endFrame(); leave(); return }
        if (ui.button("Ride this route", rx + rw * 0.4f, u * 3, rw * 0.6f, btnH, active = true)) {
            s.generator = params
            val p = params
            ui.endFrame(); game.openRoute(p) { game.setScreen(GeneratorScreen(game)) }; return
        }

        // --- preview, left -----------------------------------------------------------------------
        val px = u * 3; val pw = ui.w * 0.58f - u * 6
        val statsH = u * 5f; val profH = u * 9f
        val mapTop = ui.h - u * 8.5f
        val mapBottom = u * 3 + statsH + profH + u
        val ph = mapTop - mapBottom
        ui.rect(px, mapBottom, pw, ph, MAP_BG)
        val pv = preview
        if (pv == null) ui.text("Laying out the route...", px, mapBottom + ph / 2, Color.GRAY, Align.center, ui.font, pw)
        else {
            drawMap(pv, px, mapBottom, pw, ph)
            drawProfile(pv.plan, px, u * 3 + statsH, pw, profH)
            drawStats(pv, px, u * 3 + statsH - u * 0.8f, pw)
            if (pv.plan.params != params) ui.text("Updating...", px + pw - u, mapTop - u * 0.8f, Color.GRAY, Align.right)
        }
        request()
        ui.endFrame()
    }

    private fun set(p: RouteParams) { params = p }

    private fun leave() { game.settings.generator = params; game.toMenu() }

    private fun round(v: Double) = Math.round(v * 20) / 20.0
    /** Half miles on short rides, up to tens of miles on long ones. */
    private fun niceMiles(m: Double): Double {
        val q = when { m < 10 -> 0.5; m < 40 -> 1.0; m < 150 -> 5.0; else -> 10.0 }
        return (Math.round(m / q) * q).coerceIn(RouteParams.MIN_MILES, RouteParams.MAX_MILES)
    }
    private fun pct(v: Double) = "${(v * 100).toInt()}%"
    private fun words(v: Double, a: String, b: String, c: String, d: String) = when {
        v < 0.05 -> a; v < 0.4 -> b; v < 0.75 -> c; else -> d
    }

    private fun drawMap(pv: Preview, x: Float, y: Float, w: Float, h: Float) {
        val plan = pv.plan
        val ui = game.ui
        val u = ui.u
        // Fit everything with a margin, same scale both ways.
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (i in 0 until plan.route.size) {
            minX = min(minX, plan.route.xs[i]); maxX = max(maxX, plan.route.xs[i])
            minY = min(minY, plan.route.ys[i]); maxY = max(maxY, plan.route.ys[i])
        }
        val pad = u * 2
        val legend = u * 2.4f // keep the route clear of the legend strip along the bottom
        val scale = min((w - 2 * pad) / max(1.0, maxX - minX), (h - legend - 2 * pad) / max(1.0, maxY - minY))
        val cx = (minX + maxX) / 2; val cy = (minY + maxY) / 2
        fun sx(e: Double) = (x + w / 2 + (e - cx) * scale).toFloat()
        fun sy(n: Double) = (y + legend + (h - legend) / 2 + (n - cy) * scale).toFloat()
        val sh = ui.shapes
        Gdx.gl.glEnable(GL20.GL_SCISSOR_TEST)
        Gdx.gl.glScissor(x.toInt(), y.toInt(), w.toInt(), h.toInt())
        sh.begin(ShapeRenderer.ShapeType.Filled)
        // Ponds.
        sh.color = WATER
        for (p in plan.ponds) {
            val n = p.radii.size
            for (k in 0 until n) {
                val a0 = k * 2 * Math.PI / n; val a1 = (k + 1) * 2 * Math.PI / n
                sh.triangle(sx(p.cx), sy(p.cy), sx(p.cx + Math.cos(a0) * p.radii[k]), sy(p.cy + Math.sin(a0) * p.radii[k]),
                    sx(p.cx + Math.cos(a1) * p.radii[(k + 1) % n]), sy(p.cy + Math.sin(a1) * p.radii[(k + 1) % n]))
            }
        }
        // Brooks, then roads off the route (a long ride's map is too small for every bend: a point
        // every couple of pixels).
        val px2 = 2 / scale
        for (wy in pv.others) {
            val water = wy.tags["waterway"] != null
            sh.color = if (water) WATER else SIDE
            line(sh, wy.xs, wy.ys, ::sx, ::sy, if (water) (if (wy.tags["waterway"] == "river") u * 0.5f else u * 0.22f) else u * 0.25f, px2)
        }
        // The route, by leg.
        val q = DoubleArray(3)
        for (leg in plan.legs) {
            sh.color = kindColor(leg.kind)
            var s = leg.s0
            plan.route.pointAt(s, q); var lx = sx(q[0]); var ly = sy(q[1])
            val step = max(5.0, px2)
            while (s < leg.s1) {
                s = min(leg.s1, s + step)
                plan.route.pointAt(s, q)
                val nx = sx(q[0]); val ny = sy(q[1])
                sh.rectLine(lx, ly, nx, ny, u * 0.45f)
                lx = nx; ly = ny
            }
        }
        // Hero sections.
        sh.color = HERO
        for (pts in pv.heroes) for (k in 0 until pts.size / 2 - 1)
            sh.rectLine(sx(pts[2 * k]), sy(pts[2 * k + 1]), sx(pts[2 * k + 2]), sy(pts[2 * k + 3]), u * 0.8f)
        // Towns and sights (the places the GPS marks), finish and start (the same place on a loop).
        // (On a long ride's map the sights, then the villages, would crowd the route out.)
        val sights = RouteGenerator.MARKER_GAP * scale > u * 1.5
        val villages = 2500 * scale > u * 1.5
        for (n in plan.nodes) {
            if (n.tags[RouteGenerator.MARKER] == null) continue
            val town = n.tags["place"] != null
            if (!town && !sights || n.tags["place"] == "village" && !villages) continue
            sh.color = if (town) Color.WHITE else LANDMARK
            sh.circle(sx(n.x), sy(n.y), u * if (town) 0.5f else 0.35f, 10)
        }
        plan.route.pointAt(plan.route.length, q)
        sh.color = Color.WHITE; sh.circle(sx(q[0]), sy(q[1]), u * 0.75f, 12)
        sh.color = FINISH; sh.circle(sx(q[0]), sy(q[1]), u * 0.55f, 12)
        plan.route.pointAt(0.0, q)
        val r = if (plan.params.loop) 0.3f else 0.55f
        if (!plan.params.loop) { sh.color = Color.WHITE; sh.circle(sx(q[0]), sy(q[1]), u * 0.75f, 12) }
        sh.color = START; sh.circle(sx(q[0]), sy(q[1]), u * r, 12)
        sh.end()
        Gdx.gl.glDisable(GL20.GL_SCISSOR_TEST)
        // Legend, on a backing so it reads over the map.
        var lx = x + u
        val ly = y + u * 1.6f
        ui.rect(x, y, w, u * 2.4f, Color(0.06f, 0.09f, 0.07f, 0.8f))
        for ((label, c) in listOf("Highway" to kindColor(LegKind.HIGHWAY), "Paved" to kindColor(LegKind.PAVED), "Gravel" to kindColor(LegKind.GRAVEL),
            "Class VI" to kindColor(LegKind.CLASS_VI), "Hero" to HERO)) {
            ui.rect(lx, ly - u * 0.9f, u * 1.2f, u * 0.8f, c)
            ui.text(label, lx + u * 1.6f, ly, Color.LIGHT_GRAY)
            lx += ui.textWidth(label) + u * 3.4f
        }
    }

    /** Is this way one of the route's own roads (its middle on the route)? */
    private fun isRoute(plan: RoutePlan, xs: DoubleArray, ys: DoubleArray): Boolean {
        val o = DoubleArray(2)
        plan.route.project(xs[xs.size / 2], ys[xs.size / 2], 0.0, Double.MAX_VALUE, o)
        return o[1] < 1.0
    }

    private fun line(sh: ShapeRenderer, xs: DoubleArray, ys: DoubleArray, sx: (Double) -> Float, sy: (Double) -> Float, width: Float, minLen: Double) {
        if (xs.size < 2) return
        val step = max(max(1, xs.size / 120), (minLen / 5).toInt())
        var i = 0
        while (i < xs.size - 1) {
            val j = min(xs.size - 1, i + step)
            sh.rectLine(sx(xs[i]), sy(ys[i]), sx(xs[j]), sy(ys[j]), width)
            i = j
        }
    }

    private fun drawProfile(plan: RoutePlan, x: Float, y: Float, w: Float, h: Float) {
        val ui = game.ui
        ui.rect(x, y, w, h, MAP_BG)
        val lo = plan.profile.min(); val hi = plan.profile.max()
        val range = max(30.0, hi - lo)
        val cols = (w / 3).toInt()
        val len = plan.route.length
        val sh = ui.shapes
        sh.begin(ShapeRenderer.ShapeType.Filled)
        for (c in 0 until cols) {
            val s = len * (c + 0.5) / cols
            val top = y + h * 0.08f + (h * 0.84f * ((plan.heightAt(s) - lo) / range)).toFloat()
            sh.color = kindColor(plan.legAt(s).kind)
            sh.rect(x + c * w / cols, y, w / cols + 0.5f, top - y)
        }
        sh.end()
        val s = game.settings
        val u = ui.u
        for ((label, ty) in listOf(s.elevation(hi) to y + h - u * 0.4f, s.elevation(lo) to y + u * 1.8f)) {
            ui.rect(x + u * 0.3f, ty - ui.lineHeight() - u * 0.1f, ui.textWidth(label) + u * 0.8f, ui.lineHeight() + u * 0.3f, Color(0.06f, 0.09f, 0.07f, 0.75f))
            ui.text(label, x + u * 0.7f, ty, Color.LIGHT_GRAY)
        }
    }

    private fun drawStats(pv: Preview, x: Float, y: Float, w: Float) {
        val s = game.settings
        val plan = pv.plan
        val paved = plan.lengthOf(LegKind.HIGHWAY) + plan.lengthOf(LegKind.PAVED)
        val climbFt = if (s.imperial) "%,d ft".format((plan.climb * 3.28084).toInt()) else "%,d m".format(plan.climb.toInt())
        val towns = plan.nodes.count { it.tags["place"] == "town" }; val villages = plan.nodes.count { it.tags["place"] == "village" }
        fun d(m: Double) = if (s.imperial && m > 100 * RouteParams.MILE || !s.imperial && m > 150_000) s.distance(m).replace(Regex("\\.\\d"), "") else s.distance(m)
        // Units once, on the total: "498 mi loop: 174 paved, 173 gravel, 151 Class VI".
        val unit = d(plan.route.length).substringAfter(' ')
        fun n(m: Double) = d(m).let { if (it.substringAfter(' ') == unit) it.substringBefore(' ') else it }
        val line1 = "${d(plan.route.length)}${if (plan.params.loop) " loop" else ""}: ${n(paved)} paved, ${n(plan.lengthOf(LegKind.GRAVEL))} gravel, " +
            "${n(plan.lengthOf(LegKind.CLASS_VI))} Class VI"
        fun count(k: Int, what: String) = if (k == 0) "" else "$k $what${if (k == 1) "" else "s"}"
        val parts = listOf("$climbFt climbing", count(pv.heroCount, "hero section"), count(towns, "town"), count(villages, "village"),
            count(plan.waterCrossings, "brook")).filter { it.isNotEmpty() }
        // As much as fits on the line.
        var line2 = parts[0]
        for (p in parts.drop(1)) { val t = "$line2, $p"; if (game.ui.textWidth(t) <= w) line2 = t else break }
        game.ui.text(line1, x, y, Color.WHITE, Align.left, game.ui.font, w)
        game.ui.text(line2, x, y - game.ui.lineHeight() - game.ui.u * 0.3f, Color.LIGHT_GRAY, Align.left, game.ui.font, w)
    }

    override fun dispose() { worker.shutdownNow() }

    private companion object {
        val ORANGE = Color(0.95f, 0.6f, 0.2f, 1f)
        val MAP_BG = Color(0.11f, 0.17f, 0.12f, 1f)
        val WATER = Color(0.35f, 0.55f, 0.85f, 1f)
        val SIDE = Color(0.45f, 0.47f, 0.43f, 1f)
        val HERO = Color(1f, 0.55f, 0.1f, 1f)
        val LANDMARK = Color(0.95f, 0.85f, 0.35f, 1f)
        val START = Color(0.3f, 0.8f, 0.35f, 1f)
        val FINISH = Color(0.85f, 0.25f, 0.2f, 1f)

        fun kindColor(k: LegKind) = when (k) {
            LegKind.HIGHWAY -> Color(0.92f, 0.92f, 0.88f, 1f)
            LegKind.PAVED -> Color(0.62f, 0.64f, 0.66f, 1f)
            LegKind.GRAVEL -> Color(0.80f, 0.66f, 0.42f, 1f)
            LegKind.CLASS_VI -> Color(0.62f, 0.36f, 0.20f, 1f)
        }
    }
}
