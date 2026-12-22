package com.mrcardboard.hub

import android.opengl.Matrix
import com.mrcardboard.core.HandMath
import com.mrcardboard.core.HandState
import com.mrcardboard.core.Mesh
import com.mrcardboard.core.SoundFx
import com.mrcardboard.core.Vec3
import java.util.ArrayDeque

class BallsGame(
    private val onScoreOrTimerChanged: (score: Int, timeLeftSec: Int) -> Unit
) {
    companion object {
        private const val THROW_GAIN = 3.0f
        private const val FORWARD_BOOST = 1.5f
        private const val ROUND_DURATION = 60f
        private const val TABLE_Y = -0.4f
        private const val TABLE_Z = -2.0f
    }

    private data class TargetDisc(val pos: Vec3, val radius: Float, var hitCooldown: Float = 0f)
    private data class PosSample(val pos: Vec3, val timeMs: Long)

    private val spheres = mutableListOf<SphereBody>()
    private val cans = mutableListOf<BoxBody>()
    private val tableBox = BoxBody(
        pos = Vec3(0f, TABLE_Y - 0.05f, TABLE_Z),
        halfExtents = Vec3(0.65f, 0.05f, 0.35f),
        isStatic = true
    )
    private val targets = listOf(
        TargetDisc(Vec3(-0.9f, 0.35f, -3.6f), 0.32f),
        TargetDisc(Vec3(0.0f, 0.55f, -4.2f), 0.35f),
        TargetDisc(Vec3(0.9f, 0.35f, -3.6f), 0.32f)
    )

    private var heldBall: SphereBody? = null
    private val handHistory = ArrayDeque<PosSample>()
    private var score = 0
    private var timeLeft = ROUND_DURATION
    private var lastReportedSec = -1
    private val model = FloatArray(16)

    init {
        reset()
    }

    fun reset() {
        spheres.clear()
        cans.clear()
        heldBall = null
        handHistory.clear()
        score = 0
        timeLeft = ROUND_DURATION
        lastReportedSec = -1

        // 3 balls on a shelf directly in front at z = -0.4m
        for (i in -1..1) {
            spheres.add(SphereBody(pos = Vec3(i * 0.14f, -0.25f, -0.4f), radius = 0.05f, active = false))
        }

        // Pyramid of 6 cans (3 + 2 + 1) on the table
        val canHalf = Vec3(0.06f, 0.09f, 0.06f)
        val baseY = TABLE_Y + canHalf.y
        val spacing = 0.15f
        // Bottom row (3)
        for (i in -1..1) {
            cans.add(BoxBody(pos = Vec3(i * spacing, baseY, TABLE_Z), halfExtents = canHalf))
        }
        // Middle row (2)
        for (i in 0..1) {
            cans.add(BoxBody(pos = Vec3((i - 0.5f) * spacing, baseY + canHalf.y * 2f, TABLE_Z), halfExtents = canHalf))
        }
        // Top row (1)
        cans.add(BoxBody(pos = Vec3(0f, baseY + canHalf.y * 4f, TABLE_Z), halfExtents = canHalf))

        notifyHud(force = true)
    }

    fun update(dt: Float, hands: List<HandState>, view: FloatArray, proj: FloatArray) {
        if (timeLeft > 0f) {
            timeLeft = (timeLeft - dt).coerceAtLeast(0f)
        }

        for (t in targets) {
            if (t.hitCooldown > 0f) t.hitCooldown = (t.hitCooldown - dt).coerceAtLeast(0f)
        }

        val primaryHand = hands.firstOrNull()
        if (primaryHand != null && timeLeft > 0f) {
            val worldPos = HandMath.handWorldPos(primaryHand, view, proj)
            val now = primaryHand.timestampMs

            if (primaryHand.grabbing || primaryHand.pinching) {
                if (heldBall == null) {
                    val nearest = spheres.minByOrNull { (it.pos - worldPos).length() }
                    val picked = if (nearest != null && (nearest.pos - worldPos).length() < 0.15f) {
                        nearest
                    } else {
                        SphereBody(pos = worldPos, radius = 0.05f).also {
                            if (spheres.size > 12) spheres.removeAt(0)
                            spheres.add(it)
                        }
                    }
                    picked.held = true
                    picked.active = true
                    picked.vel = Vec3(0f, 0f, 0f)
                    heldBall = picked
                    handHistory.clear()
                }
                heldBall?.pos = worldPos
                handHistory.addLast(PosSample(worldPos, now))
                while (handHistory.size > 2 && now - handHistory.first().timeMs > 120L) {
                    handHistory.removeFirst()
                }
            } else {
                releaseBall(view)
            }
        } else {
            releaseBall(view)
        }

        val allBoxes = ArrayList<BoxBody>(cans.size + 1).apply {
            add(tableBox)
            addAll(cans)
        }

        Physics.step(dt, spheres, allBoxes) { _ ->
            score += 10
            SoundFx.playHit()
            notifyHud(force = true)
        }

        // Check target disc hits
        for (s in spheres) {
            if (!s.active || s.held) continue
            for (t in targets) {
                if (t.hitCooldown > 0f) continue
                val d = (s.pos - t.pos).length()
                if (d < t.radius + s.radius) {
                    t.hitCooldown = 0.6f
                    score += 25
                    SoundFx.playTarget()
                    s.vel = Vec3(s.vel.x * 0.3f, s.vel.y * 0.3f, -s.vel.z * 0.4f)
                    notifyHud(force = true)
                }
            }
        }

        notifyHud(force = false)
    }

    private fun releaseBall(view: FloatArray) {
        val ball = heldBall ?: return
        heldBall = null
        ball.held = false
        ball.active = true

        var vel = Vec3(0f, 0f, 0f)
        if (handHistory.size >= 2) {
            val first = handHistory.first()
            val last = handHistory.last()
            val dtSec = ((last.timeMs - first.timeMs) / 1000f).coerceAtLeast(0.016f)
            vel = (last.pos - first.pos) * (THROW_GAIN / dtSec)
        }

        // Forward boost along gaze (-Z in view space -> row 2 of view matrix negated)
        val forward = Vec3(-view[2], -view[6], -view[10]).normalized()
        ball.vel = vel + forward * FORWARD_BOOST + Vec3(0f, 0.6f, 0f)
        handHistory.clear()
    }

    private fun notifyHud(force: Boolean) {
        val sec = timeLeft.toInt()
        if (force || sec != lastReportedSec) {
            lastReportedSec = sec
            onScoreOrTimerChanged(score, sec)
        }
    }

    fun draw(
        sphereMesh: Mesh,
        cubeMesh: Mesh,
        view: FloatArray,
        proj: FloatArray,
        drawFn: (Mesh, FloatArray, Float, Float, Float) -> Unit
    ) {
        // Table
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, tableBox.pos.x, tableBox.pos.y, tableBox.pos.z)
        Matrix.scaleM(model, 0, tableBox.halfExtents.x * 2f, tableBox.halfExtents.y * 2f, tableBox.halfExtents.z * 2f)
        drawFn(cubeMesh, model, 0.35f, 0.28f, 0.22f)

        // Cans
        for (c in cans) {
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, c.pos.x, c.pos.y, c.pos.z)
            if (c.tiltDeg > 0f) Matrix.rotateM(model, 0, c.tiltDeg, 1f, 0f, 0f)
            Matrix.scaleM(model, 0, c.halfExtents.x * 2f, c.halfExtents.y * 2f, c.halfExtents.z * 2f)
            if (c.knocked) {
                drawFn(cubeMesh, model, 0.95f, 0.55f, 0.20f)
            } else {
                drawFn(cubeMesh, model, 0.90f, 0.18f, 0.20f)
            }
        }

        // Targets
        for (t in targets) {
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, t.pos.x, t.pos.y, t.pos.z)
            Matrix.scaleM(model, 0, t.radius, t.radius, 0.04f)
            if (t.hitCooldown > 0f) {
                drawFn(sphereMesh, model, 0.2f, 0.95f, 0.35f)
            } else {
                drawFn(sphereMesh, model, 0.2f, 0.65f, 0.98f)
            }
        }

        // Balls
        for (s in spheres) {
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, s.pos.x, s.pos.y, s.pos.z)
            Matrix.scaleM(model, 0, s.radius, s.radius, s.radius)
            if (s.held) {
                drawFn(sphereMesh, model, 0.3f, 0.95f, 0.45f)
            } else {
                drawFn(sphereMesh, model, 0.98f, 0.85f, 0.22f)
            }
        }
    }
}
