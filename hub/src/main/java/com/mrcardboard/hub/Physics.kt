package com.mrcardboard.hub

import com.mrcardboard.core.Vec3
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class SphereBody(
    var pos: Vec3,
    var vel: Vec3 = Vec3(0f, 0f, 0f),
    val radius: Float = 0.05f,
    var active: Boolean = true,
    var held: Boolean = false
)

data class BoxBody(
    var pos: Vec3,
    var vel: Vec3 = Vec3(0f, 0f, 0f),
    val halfExtents: Vec3,
    var isStatic: Boolean = false,
    var knocked: Boolean = false,
    var tiltDeg: Float = 0f
)

object Physics {
    const val GRAVITY = -9.8f
    const val FLOOR_Y = -1.2f
    const val RESTITUTION = 0.4f
    const val FRICTION = 0.85f

    fun step(
        dt: Float,
        spheres: List<SphereBody>,
        boxes: List<BoxBody>,
        onBoxHit: (BoxBody) -> Unit = {}
    ) {
        val clampedDt = dt.coerceIn(0.001f, 0.033f)

        for (s in spheres) {
            if (!s.active || s.held) continue
            s.vel = Vec3(s.vel.x, s.vel.y + GRAVITY * clampedDt, s.vel.z)
            s.pos = s.pos + s.vel * clampedDt

            if (s.pos.y - s.radius < FLOOR_Y) {
                s.pos = Vec3(s.pos.x, FLOOR_Y + s.radius, s.pos.z)
                s.vel = Vec3(s.vel.x * FRICTION, -s.vel.y * RESTITUTION, s.vel.z * FRICTION)
            }
        }

        for (b in boxes) {
            if (b.isStatic) continue
            if (b.knocked || b.vel.length() > 0.01f) {
                b.vel = Vec3(b.vel.x, b.vel.y + GRAVITY * clampedDt, b.vel.z)
                b.pos = b.pos + b.vel * clampedDt
                if (b.pos.y - b.halfExtents.y < FLOOR_Y) {
                    b.pos = Vec3(b.pos.x, FLOOR_Y + b.halfExtents.y, b.pos.z)
                    b.vel = Vec3(b.vel.x * 0.7f, -b.vel.y * 0.25f, b.vel.z * 0.7f)
                }
                if (b.knocked && b.tiltDeg < 80f) {
                    b.tiltDeg = (b.tiltDeg + 220f * clampedDt).coerceAtMost(80f)
                }
            }
        }

        // Sphere vs AABB collisions
        for (s in spheres) {
            if (!s.active || s.held) continue
            for (b in boxes) {
                val cx = max(b.pos.x - b.halfExtents.x, min(s.pos.x, b.pos.x + b.halfExtents.x))
                val cy = max(b.pos.y - b.halfExtents.y, min(s.pos.y, b.pos.y + b.halfExtents.y))
                val cz = max(b.pos.z - b.halfExtents.z, min(s.pos.z, b.pos.z + b.halfExtents.z))

                val dx = s.pos.x - cx
                val dy = s.pos.y - cy
                val dz = s.pos.z - cz
                val distSq = dx * dx + dy * dy + dz * dz
                if (distSq < s.radius * s.radius) {
                    val dist = sqrt(distSq).coerceAtLeast(1e-4f)
                    val nx = dx / dist
                    val ny = dy / dist
                    val nz = dz / dist
                    val normal = Vec3(nx, ny, nz)

                    val overlap = s.radius - dist
                    s.pos = s.pos + normal * overlap

                    val vn = s.vel.dot(normal)
                    if (vn < 0f) {
                        if (!b.isStatic) {
                            b.vel = b.vel + s.vel * 0.65f + Vec3(0f, 0.8f, -0.5f)
                            if (!b.knocked) {
                                b.knocked = true
                                onBoxHit(b)
                            }
                        }
                        s.vel = (s.vel - normal * ((1f + RESTITUTION) * vn)) * FRICTION
                    }
                }
            }
        }
    }
}
