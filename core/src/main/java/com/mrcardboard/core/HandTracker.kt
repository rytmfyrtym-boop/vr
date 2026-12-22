package com.mrcardboard.core

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult

class HandTracker(
    private val context: Context,
    private val onResult: (HandLandmarkerResult) -> Unit,
    private val onModelMissing: () -> Unit
) {
    companion object {
        private const val TAG = "HandTracker"
        private const val MODEL_ASSET = "hand_landmarker.task"
    }

    private var landmarker: HandLandmarker? = null
    private var reusableBitmap: Bitmap? = null
    private var lastTimestampMs = 0L

    fun init() {
        if (!assetExists(MODEL_ASSET)) {
            Log.w(TAG, "Model asset $MODEL_ASSET not found")
            onModelMissing()
            return
        }

        landmarker = createLandmarker(Delegate.GPU) ?: createLandmarker(Delegate.CPU)
        if (landmarker == null) {
            Log.e(TAG, "Failed to initialize HandLandmarker on both GPU and CPU")
        }
    }

    private fun assetExists(name: String): Boolean {
        return try {
            context.assets.open(name).use { true }
        } catch (_: Exception) {
            false
        }
    }

    private fun createLandmarker(delegate: Delegate): HandLandmarker? {
        return try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(MODEL_ASSET)
                .setDelegate(delegate)
                .build()

            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumHands(2)
                .setMinHandDetectionConfidence(0.5f)
                .setMinHandPresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setResultListener { result, _ ->
                    onResult(result)
                }
                .setErrorListener { error ->
                    Log.e(TAG, "HandLandmarker runtime error", error)
                }
                .build()

            HandLandmarker.createFromOptions(context, options)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to create HandLandmarker with delegate $delegate", e)
            null
        }
    }

    fun processImageProxy(imageProxy: ImageProxy) {
        val activeLandmarker = landmarker
        if (activeLandmarker == null) {
            imageProxy.close()
            return
        }

        try {
            val width = imageProxy.width
            val height = imageProxy.height
            val plane = imageProxy.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width

            val bitmapWidth = width + rowPadding / pixelStride
            var bmp = reusableBitmap
            if (bmp == null || bmp.width != bitmapWidth || bmp.height != height) {
                bmp?.recycle()
                bmp = Bitmap.createBitmap(bitmapWidth, height, Bitmap.Config.ARGB_8888)
                reusableBitmap = bmp
            }
            buffer.rewind()
            bmp.copyPixelsFromBuffer(buffer)

            val cropped = if (bitmapWidth != width) {
                Bitmap.createBitmap(bmp, 0, 0, width, height)
            } else {
                bmp
            }

            val mpImage = BitmapImageBuilder(cropped).build()
            val processingOptions = ImageProcessingOptions.builder()
                .setRotationDegrees(imageProxy.imageInfo.rotationDegrees)
                .build()

            val now = SystemClock.uptimeMillis()
            val timestamp = if (now <= lastTimestampMs) lastTimestampMs + 1 else now
            lastTimestampMs = timestamp

            activeLandmarker.detectAsync(mpImage, processingOptions, timestamp)

            if (cropped !== bmp) {
                cropped.recycle()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error processing frame", e)
        } finally {
            imageProxy.close()
        }
    }

    fun close() {
        landmarker?.close()
        landmarker = null
        reusableBitmap?.recycle()
        reusableBitmap = null
    }
}
