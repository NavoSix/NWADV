package com.northwoodsadv.ride.physics

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Two bikes touching. Each is a stadium shape seen from above: the line from the rear tyre to
 * the front tyre, [HALF_WIDTH] either side (bars, panniers, the rider's knees). A brush at
 * walking pace pushes them apart and evens out their speeds across the contact; closing faster
 * than [FALL_SPEED] brings both down. A fallen bike is a dead weight: riding into it is the same.
 */
object BikeContact {
    const val HALF_WIDTH = 0.42
    /** Closing speed (m/s) across the contact that puts both riders down (about 7 mph). */
    const val FALL_SPEED = 3.0
    private const val RESTITUTION = 0.15

    private val pa = DoubleArray(4); private val pb = DoubleArray(4); private val c = DoubleArray(4)

    /** Resolve contact between [a] and [b]; returns true if they touched. */
    fun resolve(a: Motorcycle, b: Motorcycle): Boolean {
        // Quick reject: further apart than two bike lengths, or one well above the other.
        val dx0 = a.x - b.x; val dy0 = a.y - b.y
        if (dx0 * dx0 + dy0 * dy0 > 36.0 || abs(a.z - b.z) > 1.2) return false
        line(a, pa); line(b, pb)
        closest(pa, pb, c)
        var nx = c[0] - c[2]; var ny = c[1] - c[3]
        val d = sqrt(nx * nx + ny * ny)
        val depth = 2 * HALF_WIDTH - d
        if (depth <= 0) return false
        if (d > 1e-6) { nx /= d; ny /= d } else { nx = -sin(b.yaw); ny = cos(b.yaw) }
        // Closing speed along the normal (from b towards a).
        val closing = -((a.vx - b.vx) * nx + (a.vy - b.vy) * ny)
        val aDown = a.crash != null; val bDown = b.crash != null
        if (closing > FALL_SPEED) { a.fall(CrashReason.COLLIDED); b.fall(CrashReason.COLLIDED) }
        // Mass shares: a fallen bike doesn't get shoved along the road.
        val ma = if (aDown) 1e6 else a.spec.mass; val mb = if (bDown) 1e6 else b.spec.mass
        val wa = mb / (ma + mb); val wb = ma / (ma + mb)
        val j = if (closing > 0) closing * (1 + RESTITUTION) else 0.0
        if (!aDown) a.knock(nx * depth * wa, ny * depth * wa, nx * j * wa, ny * j * wa)
        if (!bDown) b.knock(-nx * depth * wb, -ny * depth * wb, -nx * j * wb, -ny * j * wb)
        return true
    }

    /** Rear tyre to front tyre on the ground: (x0, y0, x1, y1). */
    private fun line(m: Motorcycle, out: DoubleArray) {
        val cy = cos(m.yaw); val sy = sin(m.yaw)
        out[0] = m.x - cy * (m.spec.cgToRear + m.spec.rearRadius * 0.6); out[1] = m.y - sy * (m.spec.cgToRear + m.spec.rearRadius * 0.6)
        out[2] = m.x + cy * (m.spec.cgToFront + m.spec.frontRadius * 0.8); out[3] = m.y + sy * (m.spec.cgToFront + m.spec.frontRadius * 0.8)
    }

    /** Closest points between segments p and q: (px, py, qx, qy). */
    private fun closest(p: DoubleArray, q: DoubleArray, out: DoubleArray) {
        val d1x = p[2] - p[0]; val d1y = p[3] - p[1]
        val d2x = q[2] - q[0]; val d2y = q[3] - q[1]
        val rx = p[0] - q[0]; val ry = p[1] - q[1]
        val a = d1x * d1x + d1y * d1y; val e = d2x * d2x + d2y * d2y
        val f = d2x * rx + d2y * ry
        val cc = d1x * rx + d1y * ry
        val b = d1x * d2x + d1y * d2y
        val den = a * e - b * b
        var s = if (den > 1e-9) ((b * f - cc * e) / den).coerceIn(0.0, 1.0) else 0.0
        var t = (b * s + f) / e
        if (t < 0) { t = 0.0; s = (-cc / a).coerceIn(0.0, 1.0) }
        else if (t > 1) { t = 1.0; s = ((b - cc) / a).coerceIn(0.0, 1.0) }
        out[0] = p[0] + d1x * s; out[1] = p[1] + d1y * s
        out[2] = q[0] + d2x * t; out[3] = q[1] + d2y * t
    }

}
