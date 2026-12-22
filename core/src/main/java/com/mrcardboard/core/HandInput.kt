package com.mrcardboard.core

import android.opengl.Matrix
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import kotlin.math.hypot
import kotlin.math.sqrt

data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    fun length(): Float = sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-6f) Vec3(x / len, y / len, z / len) else Vec3(0f, 0f, -1f)
    }
    fun dot(o: Vec3): Float = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3): Vec3 = Vec3(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x
    )
}

data class Ray(val origin: Vec3, val dir: Vec3)

data class HandState(
    val x: Float,
    val y: Float,
    val pinching: Boolean,
    val handScale: Float,
    val thumbX: Float,
    val thumbY: Float,
    val indexX: Float,
    val indexY: Float,
    val timestampMs: Long
)

class HandInputProcessor(
    private val onHands: (List<HandState>) -> Unit
) {
    companion object {
        private const val PINCH_DOWN_RATIO = 0.25f
        private const val PINCH_UP_RATIO = 0.35f
        private const val EMA_ALPHA = 0.5f
    }

    private class TrackedHand {
        var hasSmoothed = false
        var smoothX = 0.5f
        var smoothY = 0.5f
        var isPinching = false
    }

    private val slots = Array(2) { TrackedHand() }

    fun onHandResult(result: HandLandmarkerResult) {
        val hands = result.landmarks()
        val now = SystemClock.uptimeMillis()
        if (hands.isEmpty()) {
            for (s in slots) {
                s.hasSmoothed = false
                s.isPinching = false
            }
            onHands(emptyList())
            return
        }

        val out = ArrayList<HandState>(hands.size)
        for (i in hands.indices) {
            if (i >= slots.size) break
            val lm = hands[i]
            if (lm.size < 10) continue

            val slot = slots[i]
            val wrist = lm[0]
            val thumb = lm[4]
            val index = lm[8]
            val middleMcp = lm[9]

            val handScale = hypot(
                (wrist.x() - middleMcp.x()).toDouble(),
                (wrist.y() - middleMcp.y()).toDouble()
            ).toFloat().coerceAtLeast(0.001f)

            val pinchDist = hypot(
                (thumb.x() - index.x()).toDouble(),
                (thumb.y() - index.y()).toDouble()
            ).toFloat()

            val ratio = pinchDist / handScale
            slot.isPinching = if (slot.isPinching) {
                ratio < PINCH_UP_RATIO
            } else {
                ratio < PINCH_DOWN_RATIO
            }

            val rawX = if (slot.isPinching) (thumb.x() + index.x()) * 0.5f else index.x()
            val rawY = if (slot.isPinching) (thumb.y() + index.y()) * 0.5f else index.y()

            if (!slot.hasSmoothed) {
                slot.smoothX = rawX
                slot.smoothY = rawY
                slot.hasSmoothed = true
            } else {
                slot.smoothX += EMA_ALPHA * (rawX - slot.smoothX)
                slot.smoothY += EMA_ALPHA * (rawY - slot.smoothY)
            }

            out.add(
                HandState(
                    x = slot.smoothX,
                    y = slot.smoothY,
                    pinching = slot.isPinching,
                    handScale = handScale,
                    thumbX = thumb.x(),
                    thumbY = thumb.y(),
                    indexX = index.x(),
                    indexY = index.y(),
                    timestampMs = now
                )
            )
        }
        for (j in hands.size until slots.size) {
            slots[j].hasSmoothed = false
            slots[j].isPinching = false
        }
        onHands(out)
    }
}

class PanelTouchMapper(
    private val panelWidth: Int,
    private val panelHeight: Int,
    private val onMotionEvent: (MotionEvent) -> Unit
) {
    private var touchActive = false
    private var downTime = 0L
    private var lastPx = 0f
    private var lastPy = 0f

    fun update(uv: Pair<Float, Float>?, pinching: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (pinching) {
            if (!touchActive) {
                if (uv != null) {
                    val px = (uv.first.coerceIn(0f, 1f)) * panelWidth
                    val py = (uv.second.coerceIn(0f, 1f)) * panelHeight
                    touchActive = true
                    downTime = now
                    lastPx = px
                    lastPy = py
                    emit(downTime, now, MotionEvent.ACTION_DOWN, px, py)
                }
            } else {
                // Stabilize cursor for the first 90ms of a pinch so clicks don't jitter off buttons
                if (now - downTime > 90L && uv != null) {
                    lastPx = (uv.first.coerceIn(0f, 1f)) * panelWidth
                    lastPy = (uv.second.coerceIn(0f, 1f)) * panelHeight
                }
                emit(downTime, now, MotionEvent.ACTION_MOVE, lastPx, lastPy)
            }
        } else {
            release()
        }
    }

    fun release() {
        if (touchActive) {
            touchActive = false
            val now = SystemClock.uptimeMillis()
            emit(downTime, now, MotionEvent.ACTION_UP, lastPx, lastPy)
        }
    }

    private fun emit(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        onMotionEvent(ev)
    }
}

object HandMath {
    const val HAND_DEPTH_K = 0.25f * 0.18f

    fun handRay(state: HandState, view: FloatArray, proj: FloatArray): Ray {
        val ndcX = state.x * 2f - 1f
        val ndcY = 1f - state.y * 2f

        val invProj = FloatArray(16)
        val invView = FloatArray(16)
        if (!Matrix.invertM(invProj, 0, proj, 0) || !Matrix.invertM(invView, 0, view, 0)) {
            return Ray(Vec3(0f, 0f, 0f), Vec3(0f, 0f, -1f))
        }

        val clip = floatArrayOf(ndcX, ndcY, -1f, 1f)
        val eye = FloatArray(4)
        Matrix.multiplyMV(eye, 0, invProj, 0, clip, 0)
        val eyeDir = floatArrayOf(eye[0], eye[1], -1f, 0f)
        val worldDir = FloatArray(4)
        Matrix.multiplyMV(worldDir, 0, invView, 0, eyeDir, 0)

        val origin = Vec3(invView[12], invView[13], invView[14])
        val dir = Vec3(worldDir[0], worldDir[1], worldDir[2]).normalized()
        return Ray(origin, dir)
    }

    fun handWorldPos(state: HandState, view: FloatArray, proj: FloatArray): Vec3 {
        val ray = handRay(state, view, proj)
        val depth = (HAND_DEPTH_K / state.handScale.coerceAtLeast(0.03f)).coerceIn(0.2f, 0.8f)
        return ray.origin + ray.dir * depth
    }
}
