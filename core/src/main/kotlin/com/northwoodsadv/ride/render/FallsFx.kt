package com.northwoodsadv.ride.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.utils.Disposable
import com.northwoodsadv.ride.world.Ground
import com.northwoodsadv.ride.world.Noise
import com.northwoodsadv.ride.world.Prop
import com.northwoodsadv.ride.world.PropKind
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The moving part of the falls near the rider: white streaks pouring down the face, faster as
 * they fall, and spray billowing up off the pool. Drawn each frame as one small blended mesh
 * over the falls' still geometry.
 */
class FallsFx(private val ground: Ground) : Disposable {
    private class Falls(val p: Prop, val base: Double, val drop: Double)

    private val all: List<Falls> = ground.scenery.props.filter { it.kind == PropKind.WATERFALL }.map { p ->
        val c = cos(p.heading); val s = sin(p.heading)
        val base = ground.height(p.x + c * 4, p.y + s * 4, false)
        val top = ground.height(p.x - c * 4, p.y - s * 4, false)
        Falls(p, base, max(1.0, top - base))
    }
    private val mb = MeshBuilder(4096)
    private var mesh: Mesh? = null
    private var time = 0.0

    fun update(dt: Double) { time += dt }

    internal fun build(camE: Double, camN: Double, originE: Double, originN: Double, baseH: Double): MeshBuilder {
        mb.clear()
        for (f in all) {
            val p = f.p
            if (hypot(p.x - camE, p.y - camN) > RANGE) continue
            val c = cos(p.heading); val s = sin(p.heading)
            fun put(u: Double, v: Double, y: Double, du: Double, dv: Double, dy: Double, w: Double, col: Float) {
                // A flat quad across the face (v), w wide, from (u, v, y) to (u + du, v + dv, y + dy).
                val x0 = p.x + u * c - v * s; val y0 = p.y + u * s + v * c
                val x1 = p.x + (u + du) * c - (v + dv) * s; val y1 = p.y + (u + du) * s + (v + dv) * c
                val lx = -s * w; val ly = c * w
                val a = mb.vertex((x0 - lx - originE).toFloat(), (y - baseH).toFloat(), (-(y0 - ly - originN)).toFloat(), 0f, 1f, 0f, col)
                val b = mb.vertex((x0 + lx - originE).toFloat(), (y - baseH).toFloat(), (-(y0 + ly - originN)).toFloat(), 0f, 1f, 0f, col)
                val e = mb.vertex((x1 + lx - originE).toFloat(), (y + dy - baseH).toFloat(), (-(y1 + ly - originN)).toFloat(), 0f, 1f, 0f, col)
                val g = mb.vertex((x1 - lx - originE).toFloat(), (y + dy - baseH).toFloat(), (-(y1 - ly - originN)).toFloat(), 0f, 1f, 0f, col)
                mb.quad(a, b, e, g)
            }
            val hw = p.hz * 0.85
            // Streaks: each lane has a few, falling from the lip and speeding up (free fall from
            // the lip, so they bunch at the top and stretch out lower down).
            val lanes = max(6, (hw * 2 / 0.45).toInt())
            val fallTime = sqrt(2 * f.drop / 9.81) + 0.15
            for (k in 0 until lanes) {
                val v = -hw + (k + 0.5) * hw * 2 / lanes
                for (j in 0 until 3) {
                    val ph = ((time / fallTime + Noise.rand(p.seed, k * 3 + j, 61)) % 1.0)
                    val t = ph * fallTime
                    val drop = 0.5 * 9.81 * t * t
                    if (drop > f.drop) continue
                    val len = (0.6 + 9.81 * t * 0.12).coerceAtMost(2.2)
                    val y = f.base + f.drop + 0.2 - drop
                    val bow = -0.2 + 1.7 * (drop / f.drop)
                    val a = (0.75 * (1 - ph * 0.5)).toFloat()
                    put(bow, v, y, 0.05, 0.0, -len.coerceAtMost(y - f.base), 0.11, MeshBuilder.color(0.97f, 0.99f, 1f, a))
                }
            }
            // Spray off the pool: puffs rising and spreading, fading as they go.
            for (k in 0 until SPRAY) {
                val ph = (time * 0.35 + Noise.rand(p.seed, k, 62)) % 1.0
                val v = (Noise.rand(p.seed, k, 63) * 2 - 1) * hw
                val u = 1.6 + ph * 3.5 + Noise.rand(p.seed, k, 64)
                val y = f.base + 0.2 + ph * (1.5 + f.drop * 0.25)
                val r = 0.6 + ph * 2.2
                val a = (0.32 * (1 - ph) * (1 - ph)).toFloat()
                val col = MeshBuilder.color(0.93f, 0.96f, 0.97f, a)
                put(u, v, y - r, 0.0, 0.0, r * 2, r, col)
                put(u - r, v, y, r * 2, 0.0, 0.0, r, col)
            }
        }
        return mb
    }

    fun render(shader: ShaderProgram, camE: Double, camN: Double, originE: Double, originN: Double, baseH: Double) {
        if (all.isEmpty()) return
        build(camE, camN, originE, originN, baseH)
        if (mb.idxCount == 0) return
        val m = mesh ?: Mesh(false, MAX_VERTS, MAX_VERTS * 3 / 2, ChunkManager.ATTRS).also { mesh = it }
        val verts = mb.vertCount.coerceAtMost(MAX_VERTS)
        m.setVertices(mb.verts, 0, verts * MeshBuilder.STRIDE)
        m.setIndices(mb.idx, 0, (verts * 3 / 2).coerceAtMost(mb.idxCount))
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        shader.setUniformf("u_mode", ChunkManager.MODE_FX)
        shader.setUniformf("u_offset", 0f, 0f, 0f)
        m.render(shader, GL20.GL_TRIANGLES, 0, (verts * 3 / 2).coerceAtMost(mb.idxCount))
        shader.setUniformf("u_mode", ChunkManager.MODE_OBJECT)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
    }

    override fun dispose() { mesh?.dispose() }

    companion object {
        /** Falls further than this from the camera (m) just show their still water. */
        const val RANGE = 450.0
        private const val SPRAY = 22
        const val MAX_VERTS = 12_000
    }
}
