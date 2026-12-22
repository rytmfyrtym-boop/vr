package com.mrcardboard.core

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.Matrix
import android.view.Surface
import android.view.WindowManager
import kotlin.math.atan2

class HeadTracker(private val context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val rawMatrix = FloatArray(16)
    private val remapped = FloatArray(16)
    private val transposed = FloatArray(16)
    private val glWorldToAndroidWorld = FloatArray(16).apply {
        Matrix.setRotateM(this, 0, 90f, 1f, 0f, 0f)
    }
    private val baseView = FloatArray(16)
    private val yawCorrection = FloatArray(16)
    private val combined = FloatArray(16)

    @Volatile
    private var yawOffsetDeg: Float = 0f

    @Volatile
    private var currentYawDeg: Float = 0f

    @Volatile
    private var viewMatrix: FloatArray = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

    @Volatile
    private var needsInitialRecenter = true

    fun start() {
        sensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    fun recenter() {
        yawOffsetDeg = currentYawDeg
    }

    fun getViewMatrix(out: FloatArray) {
        System.arraycopy(viewMatrix, 0, out, 0, 16)
    }

    @Suppress("DEPRECATION")
    private fun getDisplayRotation(): Int {
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.defaultDisplay?.rotation ?: Surface.ROTATION_90
        } catch (_: Exception) {
            Surface.ROTATION_90
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rawMatrix, event.values)

        val rotation = getDisplayRotation()
        when (rotation) {
            Surface.ROTATION_270 -> {
                SensorManager.remapCoordinateSystem(
                    rawMatrix,
                    SensorManager.AXIS_Y,
                    SensorManager.AXIS_MINUS_X,
                    remapped
                )
            }
            else -> {
                // Default landscape (ROTATION_90): +X is old -Y, +Y is old +X
                SensorManager.remapCoordinateSystem(
                    rawMatrix,
                    SensorManager.AXIS_MINUS_Y,
                    SensorManager.AXIS_X,
                    remapped
                )
            }
        }

        // remapped is device -> Android world; transpose gives Android world -> camera
        Matrix.transposeM(transposed, 0, remapped, 0)
        // Convert OpenGL world (+Y up, -Z forward) -> Android world (+Z up, +Y north) -> camera
        Matrix.multiplyMM(baseView, 0, transposed, 0, glWorldToAndroidWorld, 0)

        // Forward look direction in OpenGL world space is -row2 of baseView (column-major: elements 2, 6, 10)
        val fx = -baseView[2]
        val fz = -baseView[10]
        val yawRad = atan2(fx.toDouble(), (-fz).toDouble())
        currentYawDeg = Math.toDegrees(yawRad).toFloat()

        if (needsInitialRecenter) {
            needsInitialRecenter = false
            yawOffsetDeg = currentYawDeg
        }

        Matrix.setRotateM(yawCorrection, 0, -yawOffsetDeg, 0f, 1f, 0f)
        Matrix.multiplyMM(combined, 0, baseView, 0, yawCorrection, 0)
        viewMatrix = combined.copyOf()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
