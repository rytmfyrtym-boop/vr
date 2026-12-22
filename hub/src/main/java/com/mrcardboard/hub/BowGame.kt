package com.mrcardboard.hub

import android.opengl.Matrix
import com.mrcardboard.core.HandMath
import com.mrcardboard.core.HandState
import com.mrcardboard.core.Mesh
import com.mrcardboard.core.SoundFx
import com.mrcardboard.core.Vec3
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot

class BowGame(
    private val onScoreChanged: (score: Int) -> Unit
) {
    private data class Arrow(
        var pos: Vec3,
        var vel: Vec3,
        var stuck: Boolean = false
    )

    private data class BowTarget(val pos: Vec3, val radius: Float)

    private val targets = listOf(
        BowTarget(Vec3(-1.3f, 0.2f, -4.5f), 0.45f),
        BowTarget(Vec3(0.0f, 0.4f, -6.0f), 0.55f),
        BowTarget(Vec3(1.5f, 0.3f, -7.8f), 0.65f)
    )

    private val arrows = mutableListOf<Arrow>()
    private var score = 0
    private var drawing = false
    private var drawAmount = 0f
    private var bowPos = Vec3(-0.2f, -0.1f, -0.45f)
    private var aimDir = Vec3(0f, 0f, -1f)
    private val model = FloatArray(16)

    init {
        reset()
    }

    fun reset() {
        arrows.clear()
        score = 0
        drawing = false
        drawAmount = 0f
        onScoreChanged(score)
    }

    fun update(dt: Float, hands: List<HandState>, view: FloatArray, proj: FloatArray) {
        val clampedDt = dt.coerceIn(0.001f, 0.033f)

        if (hands.size >= 2) {
            // Leftmost hand in frame = bow, other hand = string
            val sorted = hands.sortedBy { it.x }
            val bowHand = sorted[0]
            val drawHand = sorted[1]
            bowPos = HandMath.handWorldPos(bowHand, view, proj)
            val drawPos = HandMath.handWorldPos(drawHand, view, proj)
            val dist = (bowPos - drawPos).length()

            if (drawHand.grabbing || drawHand.pinching) {
                if (!drawing && dist < 0.28f) {
                    drawing = true
                }
                if (drawing) {
                    drawAmount = (dist / 0.5f).coerceIn(0f, 1f)
                    aimDir = (bowPos - drawPos).normalized()
                }
            } else if (drawing) {
                fireArrow()
                drawing = false
                drawAmount = 0f
            }
        } else if (hands.size == 1) {
            // Single-hand fallback: pinch builds draw over 1s, aims along hand ray
            val h = hands[0]
            val ray = HandMath.handRay(h, view, proj)
            bowPos = HandMath.handWorldPos(h, view, proj)
            aimDir = ray.dir
            if (h.grabbing || h.pinching) {
                drawing = true
                drawAmount = (drawAmount + clampedDt).coerceIn(0f, 1f)
            } else if (drawing) {
                fireArrow()
                drawing = false
                drawAmount = 0f
            }
        } else {
            if (drawing) {
                fireArrow()
                drawing = false
                drawAmount = 0f
            }
        }

        // Update arrows
        for (a in arrows) {
            if (a.stuck) continue
            a.vel = Vec3(a.vel.x, a.vel.y + Physics.GRAVITY * clampedDt, a.vel.z)
            a.pos = a.pos + a.vel * clampedDt

            if (a.pos.y < Physics.FLOOR_Y) {
                a.pos = Vec3(a.pos.x, Physics.FLOOR_Y, a.pos.z)
                a.stuck = true
                continue
            }

            for (t in targets) {
                if (kotlin.math.abs(a.pos.z - t.pos.z) < 0.25f) {
                    val r = hypot((a.pos.x - t.pos.x).toDouble(), (a.pos.y - t.pos.y).toDouble()).toFloat()
                    if (r <= t.radius) {
                        a.stuck = true
                        val pts = when {
                            r < t.radius * 0.33f -> 50
                            r < t.radius * 0.66f -> 20
                            else -> 10
                        }
                        score += pts
                        SoundFx.playTarget()
                        onScoreChanged(score)
                        break
                    }
                }
            }
        }
    }

    private fun fireArrow() {
        val speed = 8f + 22f * drawAmount
        if (arrows.size > 20) arrows.removeAt(0)
        arrows.add(Arrow(pos = bowPos, vel = aimDir * speed))
        SoundFx.playBowRelease()
    }

    fun draw(
        sphereMesh: Mesh,
        cubeMesh: Mesh,
        view: FloatArray,
        proj: FloatArray,
        drawFn: (Mesh, FloatArray, Float, Float, Float) -> Unit
    ) {
        // Targets (outer red, inner white/gold)
        for (t in targets) {
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, t.pos.x, t.pos.y, t.pos.z)
            Matrix.scaleM(model, 0, t.radius, t.radius, 0.04f)
            drawFn(sphereMesh, model, 0.90f, 0.20f, 0.20f)

            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, t.pos.x, t.pos.y, t.pos.z + 0.03f)
            Matrix.scaleM(model, 0, t.radius * 0.35f, t.radius * 0.35f, 0.03f)
            drawFn(sphereMesh, model, 0.98f, 0.85f, 0.15f)
        }

        // Bow limbs at bowPos
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, bowPos.x, bowPos.y + 0.18f, bowPos.z)
        Matrix.rotateM(model, 0, -18f, 1f, 0f, 0f)
        Matrix.scaleM(model, 0, 0.025f, 0.32f, 0.03f)
        drawFn(cubeMesh, model, 0.62f, 0.42f, 0.22f)

        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, bowPos.x, bowPos.y - 0.18f, bowPos.z)
        Matrix.rotateM(model, 0, 18f, 1f, 0f, 0f)
        Matrix.scaleM(model, 0, 0.025f, 0.32f, 0.03f)
        drawFn(cubeMesh, model, 0.62f, 0.42f, 0.22f)

        // Arrow being drawn
        if (drawing) {
            val nockPos = bowPos - aimDir * (drawAmount * 0.35f)
            drawOrientedArrow(cubeMesh, nockPos, aimDir, drawFn, 0.25f, 0.95f, 0.45f)
        }

        // Flying & stuck arrows
        for (a in arrows) {
            drawOrientedArrow(cubeMesh, a.pos, a.vel.normalized(), drawFn, 0.95f, 0.90f, 0.70f)
        }
    }

    private fun drawOrientedArrow(
        cubeMesh: Mesh,
        pos: Vec3,
        dir: Vec3,
        drawFn: (Mesh, FloatArray, Float, Float, Float) -> Unit,
        r: Float,
        g: Float,
        b: Float
    ) {
        val yaw = Math.toDegrees(atan2(dir.x.toDouble(), (-dir.z).toDouble())).toFloat()
        val pitch = Math.toDegrees(asin(dir.y.coerceIn(-1f, 1f).toDouble())).toFloat()

        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, pos.x, pos.y, pos.z)
        Matrix.rotateM(model, 0, -yaw, 0f, 1f, 0f)
        Matrix.rotateM(model, 0, pitch, 1f, 0f, 0f)
        Matrix.scaleM(model, 0, 0.018f, 0.018f, 0.60f)
        drawFn(cubeMesh, model, r, g, b)
    }
}
