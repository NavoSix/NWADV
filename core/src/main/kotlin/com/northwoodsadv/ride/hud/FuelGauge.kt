package com.northwoodsadv.ride.hud

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.utils.Align
import com.northwoodsadv.ride.Settings
import com.northwoodsadv.ride.physics.Fuel
import com.northwoodsadv.ride.ui.Ui

/**
 * Adventure mode's fuel gauge: a bar from E to F (amber on reserve, red nearly dry), what's in
 * the tank, how far it'll go at the recent rate, and how far it is to the next gas station on
 * the route.
 */
class FuelGauge(private val settings: Settings) {
    /** Height (pixels) of the gauge for [ui]. */
    fun height(ui: Ui) = ui.u * 1.2f + ui.lineHeight() + ui.u * 1.6f

    fun draw(ui: Ui, fuel: Fuel, cx: Float, y: Float, nextStation: Double?, time: Float) {
        val u = ui.u
        val w = u * 40f; val h = height(ui)
        val x = cx - w / 2
        ui.rect(x, y, w, h, Ui.PANEL)
        val f = fuel.fraction.toFloat().coerceIn(0f, 1f)
        val col = when {
            fuel.litres < Fuel.SPUTTER * 3 -> if ((time * 2.5f).toInt() % 2 == 0) RED else DARK_RED
            fuel.onReserve -> AMBER
            else -> GREEN
        }
        // The bar, with a tick where the reserve starts.
        val bx = x + u * 2.6f; val bw = w - u * 5.2f; val by = y + h - u * 1.7f
        ui.text("E", x + u * 0.8f, by + u * 0.55f + ui.lineHeight() / 2, Color.LIGHT_GRAY)
        ui.text("F", x + w - u * 0.15f, by + u * 0.55f + ui.lineHeight() / 2, Color.LIGHT_GRAY, Align.right)
        ui.shapes.begin(ShapeRenderer.ShapeType.Filled)
        ui.shapes.color = Color(0.2f, 0.2f, 0.2f, 1f); ui.shapes.rect(bx, by, bw, u * 1.1f)
        ui.shapes.color = col; ui.shapes.rect(bx, by, bw * f, u * 1.1f)
        ui.shapes.color = Color(0.9f, 0.9f, 0.9f, 0.6f)
        val r = (fuel.spec.fuelReserveL / fuel.capacity).toFloat()
        ui.shapes.rect(bx + bw * r - u * 0.08f, by - u * 0.2f, u * 0.16f, u * 1.5f)
        for (k in 1..3) ui.shapes.rect(bx + bw * k / 4f - u * 0.05f, by, u * 0.1f, u * 0.4f)
        ui.shapes.end()
        // In the tank, range, and the next fuel.
        val ty = by - u * 0.4f
        val left = when {
            fuel.empty -> "OUT OF FUEL"
            fuel.onReserve -> "RESERVE " + volume(fuel.litres)
            else -> volume(fuel.litres)
        }
        ui.text(left, x + u * 0.8f, ty, if (fuel.onReserve) col else Color.WHITE)
        val gas = when {
            nextStation == null -> "no gas ahead"
            nextStation < 60 -> "gas here"
            else -> "gas " + settings.distance(nextStation)
        }
        val right = (if (fuel.empty) "" else "range " + settings.distance(fuel.range) + "  ") + gas
        ui.text(right, x + w - u * 0.8f, ty, Color.LIGHT_GRAY, Align.right)
    }

    fun volume(l: Double) = if (settings.imperial) "%.1f gal".format(l / Fuel.US_GALLON) else "%.1f L".format(l)

    companion object {
        private val GREEN = Color(0.4f, 0.85f, 0.4f, 1f)
        private val AMBER = Color(1f, 0.7f, 0.15f, 1f)
        private val RED = Color(1f, 0.25f, 0.2f, 1f)
        private val DARK_RED = Color(0.5f, 0.1f, 0.1f, 1f)
    }
}
