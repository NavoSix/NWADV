package com.northwoodsadv.ride.render

import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.utils.Disposable

/**
 * A rider off the bike, standing in riding kit and helmet: arms by their sides, or one arm up
 * (waving for a photo). Model space as for the bikes: +X the way they face, +Y up, +Z to their
 * right, origin on the ground between their feet.
 */
class RiderFigure(helmet: Int = 0xf0f0f0) : Disposable {
    enum class Pose { STAND, WAVE, THUMBS }

    private val meshes = Pose.entries.associateWith { build(it, helmet) }
    private val m = Matrix4()

    private fun build(pose: Pose, helmetColor: Int): Mesh {
        val b = MeshBuilder(1024)
        val jacket = MeshBuilder.color(0xd8d23a); val pants = MeshBuilder.color(0x30343a); val boot = MeshBuilder.color(0x141414)
        val glove = MeshBuilder.color(0x1e1e1e); val helmet = MeshBuilder.color(helmetColor); val visor = MeshBuilder.color(0x20262c)
        val stripe = MeshBuilder.color(0xc8ccd0)
        for (side in floatArrayOf(-1f, 1f)) {
            b.box(0.04f, 0.08f, side * 0.12f, 0.14f, 0.08f, 0.06f, boot)                          // boots
            b.beam(0f, 0.14f, side * 0.12f, 0f, 0.5f, side * 0.115f, 0.075f, boot)               // boot shafts
            b.beam(0f, 0.48f, side * 0.115f, 0f, 0.95f, side * 0.11f, 0.085f, pants)              // legs
        }
        b.beam(0f, 0.9f, 0f, 0f, 1.47f, 0f, 0.17f, jacket)                                          // body
        b.box(0f, 1.2f, 0f, 0.175f, 0.025f, 0.175f, stripe)                                         // reflective band
        b.box(0f, 1.5f, 0f, 0.09f, 0.05f, 0.09f, MeshBuilder.color(0x30343a))                       // collar
        fun arm(side: Float, hx: Float, hy: Float, hz: Float) {
            b.beam(0f, 1.42f, side * 0.22f, hx, hy, hz, 0.05f, jacket)
            b.blob(hx, hy, hz, 0.055f, 0.055f, 0.055f, glove)
        }
        when (pose) {
            Pose.STAND -> { arm(-1f, 0.04f, 0.88f, -0.28f); arm(1f, 0.04f, 0.88f, 0.28f) }
            Pose.WAVE -> { arm(-1f, 0.04f, 0.88f, -0.28f); arm(1f, 0.08f, 1.95f, 0.52f) }
            Pose.THUMBS -> {
                arm(-1f, 0.04f, 0.88f, -0.28f)
                // Elbow bent, fist out front, thumb up.
                b.beam(0f, 1.42f, 0.22f, 0.12f, 1.12f, 0.27f, 0.05f, jacket)
                b.beam(0.12f, 1.12f, 0.27f, 0.42f, 1.22f, 0.2f, 0.048f, jacket)
                b.blob(0.46f, 1.23f, 0.2f, 0.06f, 0.06f, 0.06f, glove)
                b.box(0.46f, 1.32f, 0.2f, 0.02f, 0.05f, 0.02f, glove)
            }
        }
        b.blob(0.02f, 1.68f, 0f, 0.15f, 0.16f, 0.14f, helmet)                                      // helmet
        b.box(0.13f, 1.67f, 0f, 0.035f, 0.055f, 0.1f, visor)                                        // visor
        b.box(0.12f, 1.81f, 0f, 0.07f, 0.012f, 0.1f, helmet)                                        // peak
        val mesh = Mesh(true, b.vertCount, b.idxCount, ChunkManager.ATTRS)
        mesh.setVertices(b.verts, 0, b.vertCount * MeshBuilder.STRIDE)
        mesh.setIndices(b.idx, 0, b.idxCount)
        return mesh
    }

    /** Draw at render-space (x, y, z) facing [yaw] (world heading: 0 east, anticlockwise). */
    fun render(shader: ShaderProgram, x: Float, y: Float, z: Float, yaw: Float, pose: Pose = Pose.STAND) {
        m.idt().translate(x, y, z).rotateRad(0f, 1f, 0f, yaw)
        shader.setUniformf("u_useModel", 1f)
        shader.setUniformMatrix("u_model", m)
        meshes.getValue(pose).render(shader, GL20.GL_TRIANGLES)
        shader.setUniformf("u_useModel", 0f)
    }

    override fun dispose() { meshes.values.forEach { it.dispose() } }
}
