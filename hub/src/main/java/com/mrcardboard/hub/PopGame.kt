package com.mrcardboard.hub

import android.opengl.Matrix
import com.mrcardboard.core.HandMath
import com.mrcardboard.core.HandState
import com.mrcardboard.core.Mesh
import com.mrcardboard.core.SoundFx
import com.mrcardboard.core.Vec3
import kotlin.random.Random

class PopGame(
    private val onScoreOrTimerChanged: (score: Int, timeLeftSec: Int) -> Unit
) {
    companion object {
        private const val ROUND_DURATION = 60f
        private const val MAX_BALLOONS = 8
    }

    private data class Balloon(
        var pos: Vec3,
        val speedY: Float,
        val radius: Float,
        val r: Float,
        val g: Float,
        val b: Float
    )

    private val balloons = mutableListOf<Balloon>()
    private var score = 0
    private var timeLeft = ROUND_DURATION
    private var lastReportedSec = -1
    private var spawnTimer = 0f
    private val model = FloatArray(16)

    private val palette = listOf(
        Triple(0.95f, 0.25f, 0.30f),
        Triple(0.20f, 0.78f, 0.98f),
        Triple(0.25f, 0.90f, 0.42f),
        Triple(0.98f, 0.80f, 0.18f),
        Triple(0.85f, 0.35f, 0.95f)
    )

    init {
        reset()
    }

    fun reset() {
        balloons.clear()
        score = 0
        timeLeft = ROUND_DURATION
        lastReportedSec = -1
        spawnTimer = 0f
        repeat(5) { spawnBalloon() }
        notifyHud(force = true)
    }

    private fun spawnBalloon() {
        val color = palette[Random.nextInt(palette.size)]
        val x = Random.nextFloat() * 2.4f - 1.2f
        val y = -1.1f - Random.nextFloat() * 0.4f
        val z = -(1.5f + Random.nextFloat() * 2.2f)
        val radius = 0.14f + Random.nextFloat() * 0.08f
        val speed = 0.28f + Random.nextFloat() * 0.28f
        balloons.add(Balloon(Vec3(x, y, z), speed, radius, color.first, color.second, color.third))
    }

    fun update(dt: Float, hands: List<HandState>, view: FloatArray, proj: FloatArray) {
        if (timeLeft > 0f) {
            timeLeft = (timeLeft - dt).coerceAtLeast(0f)
        }

        spawnTimer += dt
        if (spawnTimer > 0.75f && balloons.size < MAX_BALLOONS && timeLeft > 0f) {
            spawnTimer = 0f
            spawnBalloon()
        }

        val iter = balloons.iterator()
        while (iter.hasNext()) {
            val b = iter.next()
            b.pos = Vec3(b.pos.x, b.pos.y + b.speedY * dt, b.pos.z)
            if (b.pos.y > 1.8f) {
                iter.remove()
                continue
            }

            if (timeLeft > 0f && isHitByAnyHand(b, hands, view, proj)) {
                iter.remove()
                score += 10
                SoundFx.playPop()
                notifyHud(force = true)
            }
        }

        notifyHud(force = false)
    }

    private fun isHitByAnyHand(
        b: Balloon,
        hands: List<HandState>,
        view: FloatArray,
        proj: FloatArray
    ): Boolean {
        for (h in hands) {
            // Ray-sphere intersection so pointing + pinching pops balloons at any distance
            val ray = HandMath.handRay(h, view, proj)
            val oc = b.pos - ray.origin
            val t = oc.dot(ray.dir)
            if (t > 0f) {
                val closest = ray.origin + ray.dir * t
                val dist = (b.pos - closest).length()
                if (dist <= b.radius * 1.25f && (h.pinching || dist <= b.radius * 0.85f)) {
                    return true
                }
            }
        }
        return false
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
        drawFn: (Mesh, FloatArray, Float, Float, Float) -> Unit
    ) {
        for (b in balloons) {
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, b.pos.x, b.pos.y, b.pos.z)
            Matrix.scaleM(model, 0, b.radius, b.radius * 1.18f, b.radius)
            drawFn(sphereMesh, model, b.r, b.g, b.b)
        }
    }
}
