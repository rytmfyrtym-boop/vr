package com.mrcardboard.app

import android.graphics.RectF
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import kotlin.math.hypot

class InputInjector(
    private val panelWidth: Int,
    private val panelHeight: Int,
    private val getPanelRect: () -> RectF,
    private val onCursorUpdated: (CursorState) -> Unit,
    private val onMotionEvent: (MotionEvent) -> Unit
) {
    companion object {
        private const val PINCH_DOWN_RATIO = 0.25f
        private const val PINCH_UP_RATIO = 0.35f
        private const val EMA_ALPHA = 0.5f
    }

    private var hasSmoothed = false
    private var smoothX = 0.5f
    private var smoothY = 0.5f
    private var isPinching = false
    private var touchActive = false
    private var downTime = 0L
    private var lastPanelX = 0f
    private var lastPanelY = 0f

    fun onHandResult(result: HandLandmarkerResult) {
        val hands = result.landmarks()
        if (hands.isEmpty()) {
            releaseIfActive()
            hasSmoothed = false
            isPinching = false
            onCursorUpdated(CursorState(visible = false))
            return
        }

        val panelRect = getPanelRect()

        // Pick first hand whose cursor is inside the panel, otherwise first detected hand
        var chosenIndex = 0
        for (i in hands.indices) {
            val lm = hands[i]
            if (lm.size < 10) continue
            val ix = lm[8].x()
            val iy = lm[8].y()
            if (panelRect.contains(ix, iy)) {
                chosenIndex = i
                break
            }
        }

        val lm = hands[chosenIndex]
        if (lm.size < 10) {
            releaseIfActive()
            onCursorUpdated(CursorState(visible = false))
            return
        }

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
        isPinching = if (isPinching) {
            ratio < PINCH_UP_RATIO
        } else {
            ratio < PINCH_DOWN_RATIO
        }

        val rawX = if (isPinching) (thumb.x() + index.x()) * 0.5f else index.x()
        val rawY = if (isPinching) (thumb.y() + index.y()) * 0.5f else index.y()

        if (!hasSmoothed) {
            smoothX = rawX
            smoothY = rawY
            hasSmoothed = true
        } else {
            smoothX += EMA_ALPHA * (rawX - smoothX)
            smoothY += EMA_ALPHA * (rawY - smoothY)
        }

        onCursorUpdated(
            CursorState(
                visible = true,
                x = smoothX,
                y = smoothY,
                pinching = isPinching,
                thumbX = thumb.x(),
                thumbY = thumb.y(),
                indexX = index.x(),
                indexY = index.y()
            )
        )

        val insidePanel = panelRect.contains(smoothX, smoothY)
        val px = ((smoothX - panelRect.left) / panelRect.width()).coerceIn(0f, 1f) * panelWidth
        val py = ((smoothY - panelRect.top) / panelRect.height()).coerceIn(0f, 1f) * panelHeight

        val now = SystemClock.uptimeMillis()
        if (isPinching) {
            if (!touchActive && insidePanel) {
                touchActive = true
                downTime = now
                lastPanelX = px
                lastPanelY = py
                emitEvent(downTime, now, MotionEvent.ACTION_DOWN, px, py)
            } else if (touchActive) {
                lastPanelX = px
                lastPanelY = py
                emitEvent(downTime, now, MotionEvent.ACTION_MOVE, px, py)
            }
        } else {
            if (touchActive) {
                touchActive = false
                emitEvent(downTime, now, MotionEvent.ACTION_UP, lastPanelX, lastPanelY)
            }
        }
    }

    private fun releaseIfActive() {
        if (touchActive) {
            touchActive = false
            val now = SystemClock.uptimeMillis()
            emitEvent(downTime, now, MotionEvent.ACTION_UP, lastPanelX, lastPanelY)
        }
    }

    private fun emitEvent(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        onMotionEvent(event)
    }
}
