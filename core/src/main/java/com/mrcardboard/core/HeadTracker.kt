package com.mrcardboard.core

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.Matrix
import kotlin.math.atan2

class HeadTracker(context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val rawMatrix = FloatArray(16)
    private val remapped = FloatArray(16)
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

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rawMatrix, event.values)
        SensorManager.remapCoordinateSystem(
            rawMatrix,
            SensorManager.AXIS_Y,
            SensorManager.AXIS_MINUS_X,
            remapped
        )

        // Extract current yaw from forward vector (-Z in view space)
        val fx = -remapped[2]
        val fz = -remapped[10]
        val yawRad = atan2(fx.toDouble(), (-fz).toDouble())
        currentYawDeg = Math.toDegrees(yawRad).toFloat()

        if (needsInitialRecenter) {
            needsInitialRecenter = false
            yawOffsetDeg = currentYawDeg
        }

        Matrix.setRotateM(yawCorrection, 0, yawOffsetDeg, 0f, 1f, 0f)
        Matrix.multiplyMM(combined, 0, remapped, 0, yawCorrection, 0)
        viewMatrix = combined.copyOf()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
