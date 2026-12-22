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
    val grabbing: Boolean,
    val handScale: Float,
    val thumbX: Float,
    val thumbY: Float,
    val indexX: Float,
    val indexY: Float,
    val landmarks: List<Pair<Float, Float>>,
    val timestampMs: Long
)

class HandInputProcessor(
    private val onHands: (List<HandState>) -> Unit
) {
    companion object {
        private const val PINCH_DOWN_RATIO = 0.28f
        private const val PINCH_UP_RATIO = 0.38f
        private const val GRAB_DOWN_RATIO = 1.32f
        private const val GRAB_UP_RATIO = 1.55f
        private const val EMA_ALPHA = 0.45f
    }

    private class TrackedHand {
        var hasSmoothed = false
        var smoothX = 0.5f
        var smoothY = 0.5f
        var isPinching = false
        var isGrabbing = false
    }

    private val slots = Array(2) { TrackedHand() }

    fun onHandResult(result: HandLandmarkerResult) {
        val hands = result.landmarks()
        val now = SystemClock.uptimeMillis()
        if (hands.isEmpty()) {
            for (s in slots) {
                s.hasSmoothed = false
                s.isPinching = false
                s.isGrabbing = false
            }
            onHands(emptyList())
            return
        }

        val out = ArrayList<HandState>(hands.size)
        for (i in hands.indices) {
            if (i >= slots.size) break
            val lm = hands[i]
            if (lm.size < 21) continue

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

            val pinchRatio = pinchDist / handScale
            slot.isPinching = if (slot.isPinching) {
                pinchRatio < PINCH_UP_RATIO
            } else {
                pinchRatio < PINCH_DOWN_RATIO
            }

            // Fist / grab detection: average distance of 4 fingertips (8,12,16,20) to wrist (0)
            val tipIndices = intArrayOf(8, 12, 16, 20)
            var tipSum = 0f
            for (ti in tipIndices) {
                tipSum += hypot(
                    (lm[ti].x() - wrist.x()).toDouble(),
                    (lm[ti].y() - wrist.y()).toDouble()
                ).toFloat()
            }
            val grabRatio = (tipSum / 4f) / handScale
            slot.isGrabbing = if (slot.isGrabbing) {
                grabRatio < GRAB_UP_RATIO
            } else {
                grabRatio < GRAB_DOWN_RATIO
            }

            // Always track the index fingertip so cursor NEVER jumps during a pinch
            val rawX = index.x()
            val rawY = index.y()

            if (!slot.hasSmoothed) {
                slot.smoothX = rawX
                slot.smoothY = rawY
                slot.hasSmoothed = true
            } else {
                slot.smoothX += EMA_ALPHA * (rawX - slot.smoothX)
                slot.smoothY += EMA_ALPHA * (rawY - slot.smoothY)
            }

            val pts = ArrayList<Pair<Float, Float>>(21)
            for (k in 0 until 21) {
                pts.add(lm[k].x() to lm[k].y())
            }

            out.add(
                HandState(
                    x = slot.smoothX,
                    y = slot.smoothY,
                    pinching = slot.isPinching,
                    grabbing = slot.isGrabbing,
                    handScale = handScale,
                    thumbX = thumb.x(),
                    thumbY = thumb.y(),
                    indexX = index.x(),
                    indexY = index.y(),
                    landmarks = pts,
                    timestampMs = now
                )
            )
        }
        for (j in hands.size until slots.size) {
            slots[j].hasSmoothed = false
            slots[j].isPinching = false
            slots[j].isGrabbing = false
        }
        onHands(out)
    }
}

class PanelTouchMapper(
    private val panelWidth: Int,
    private val panelHeight: Int,
    private val onMotionEvent: (MotionEvent) -> Unit
) {
    companion object {
        private const val DWELL_RADIUS_PX = 42f
        private const val DWELL_TIME_MS = 550L
        private const val DWELL_COOLDOWN_MS = 850L
    }

    private var touchActive = false
    private var downTime = 0L
    private var lastPx = 0f
    private var lastPy = 0f

    // Dwell-click state (tap by holding index finger on a button)
    private var dwellAnchorX = 0f
    private var dwellAnchorY = 0f
    private var dwellStartMs = 0L
    private var lastDwellClickMs = 0L

    fun update(uv: Pair<Float, Float>?, pinching: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (pinching) {
            dwellStartMs = 0L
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
                if (now - downTime > 110L && uv != null) {
                    lastPx = (uv.first.coerceIn(0f, 1f)) * panelWidth
                    lastPy = (uv.second.coerceIn(0f, 1f)) * panelHeight
                }
                emit(downTime, now, MotionEvent.ACTION_MOVE, lastPx, lastPy)
            }
        } else {
            release()
            if (uv != null) {
                val px = (uv.first.coerceIn(0f, 1f)) * panelWidth
                val py = (uv.second.coerceIn(0f, 1f)) * panelHeight
                if (dwellStartMs == 0L || hypot((px - dwellAnchorX).toDouble(), (py - dwellAnchorY).toDouble()) > DWELL_RADIUS_PX) {
                    dwellAnchorX = px
                    dwellAnchorY = py
                    dwellStartMs = now
                } else if (now - dwellStartMs >= DWELL_TIME_MS && now - lastDwellClickMs >= DWELL_COOLDOWN_MS) {
                    lastDwellClickMs = now
                    dwellStartMs = now
                    SoundFx.playClick()
                    emit(now, now, MotionEvent.ACTION_DOWN, px, py)
                    emit(now, now + 20L, MotionEvent.ACTION_UP, px, py)
                }
            } else {
                dwellStartMs = 0L
            }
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
