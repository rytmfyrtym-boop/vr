package com.mrcardboard.core

import android.app.Presentation
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.MotionEvent
import android.view.Surface
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class VrPanel(
    private val context: Context,
    val pixelWidth: Int,
    val pixelHeight: Int,
    private val layoutResId: Int,
    private val onPresentationCreated: (Presentation) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile var center: Vec3 = Vec3(0f, 0f, -2.0f)
    @Volatile var worldWidth: Float = 2.0f
    @Volatile var visible: Boolean = true

    val worldHeight: Float
        get() = worldWidth * (pixelHeight.toFloat() / pixelWidth.toFloat())

    private var texId = 0
    private var surfaceTexture: SurfaceTexture? = null
    private val frameAvailable = AtomicBoolean(false)
    private val texMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    private var virtualSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: InnerPresentation? = null

    private val touchMapper = PanelTouchMapper(pixelWidth, pixelHeight) { ev ->
        dispatchTouch(ev)
    }

    private val quadPos: FloatBuffer = GlUtil.createFloatBuffer(
        floatArrayOf(
            -0.5f, -0.5f, 0f,
             0.5f, -0.5f, 0f,
            -0.5f,  0.5f, 0f,
             0.5f,  0.5f, 0f
        )
    )

    private val quadTex: FloatBuffer = GlUtil.createFloatBuffer(
        floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )
    )

    fun initGl() {
        texId = GlUtil.createOesTexture()
        val st = SurfaceTexture(texId).apply {
            setDefaultBufferSize(pixelWidth, pixelHeight)
            setOnFrameAvailableListener { frameAvailable.set(true) }
        }
        surfaceTexture = st
        attachVirtualDisplay(st)
    }

    private fun attachVirtualDisplay(st: SurfaceTexture) {
        mainHandler.post {
            releaseDisplayInternal()
            val surface = Surface(st)
            virtualSurface = surface
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val vd = dm.createVirtualDisplay(
                "vr-panel-${hashCode()}",
                pixelWidth,
                pixelHeight,
                240,
                surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            )
            virtualDisplay = vd
            val pres = InnerPresentation(context, vd.display)
            presentation = pres
            pres.show()
        }
    }

    fun draw(oes3dProgram: Int, view: FloatArray, proj: FloatArray, alpha: Float = 0.96f) {
        if (!visible || texId == 0) return

        if (frameAvailable.compareAndSet(true, false)) {
            surfaceTexture?.let {
                it.updateTexImage()
                it.getTransformMatrix(texMatrix)
            }
        }

        val c = center
        val w = worldWidth
        val h = worldHeight

        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, c.x, c.y, c.z)
        Matrix.scaleM(modelMatrix, 0, w, h, 1f)

        val vp = FloatArray(16)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        Matrix.multiplyMM(mvpMatrix, 0, vp, 0, modelMatrix, 0)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        GLES30.glUseProgram(oes3dProgram)
        val uMVP = GLES30.glGetUniformLocation(oes3dProgram, "uMVP")
        val uTexMatrix = GLES30.glGetUniformLocation(oes3dProgram, "uTexMatrix")
        val uAlpha = GLES30.glGetUniformLocation(oes3dProgram, "uAlpha")
        val sTexture = GLES30.glGetUniformLocation(oes3dProgram, "sTexture")

        GLES30.glUniformMatrix4fv(uMVP, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)
        GLES30.glUniform1f(uAlpha, alpha)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES30.glUniform1i(sTexture, 0)

        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, quadPos)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, quadTex)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /**
     * Intersects a world ray with this axis-aligned panel facing +Z at `center`.
     * Returns (u, v) in [0..1] (top-left origin for Android touch) or null if miss.
     */
    fun intersectRay(ray: Ray): Pair<Float, Float>? {
        if (!visible) return null
        val c = center
        if (abs(ray.dir.z) < 1e-5f) return null
        val t = (c.z - ray.origin.z) / ray.dir.z
        if (t <= 0f) return null
        val hitX = ray.origin.x + ray.dir.x * t
        val hitY = ray.origin.y + ray.dir.y * t
        val halfW = worldWidth * 0.5f
        val halfH = worldHeight * 0.5f
        val u = (hitX - (c.x - halfW)) / worldWidth
        val v = ((c.y + halfH) - hitY) / worldHeight
        if (u < 0f || u > 1f || v < 0f || v > 1f) return null
        return u to v
    }

    fun handleHandInput(hands: List<HandState>, view: FloatArray, proj: FloatArray): Boolean {
        if (!visible || hands.isEmpty()) {
            touchMapper.release()
            return false
        }
        for (h in hands) {
            val uv = intersectRay(HandMath.handRay(h, view, proj))
            if (uv != null) {
                touchMapper.update(uv, h.pinching)
                return true
            }
        }
        // If any hand is still pinching, keep drag alive or release if not
        val anyPinching = hands.any { it.pinching }
        if (anyPinching) {
            touchMapper.update(null, true)
        } else {
            touchMapper.release()
        }
        return false
    }

    private fun dispatchTouch(event: MotionEvent) {
        val delay = (event.eventTime - SystemClock.uptimeMillis()).coerceIn(0L, 120L)
        val task = Runnable {
            val view = presentation?.window?.decorView
            if (view != null && view.width > 0 && view.height > 0) {
                val sx = view.width.toFloat() / pixelWidth.toFloat()
                val sy = view.height.toFloat() / pixelHeight.toFloat()
                if (sx != 1f || sy != 1f) {
                    val now = SystemClock.uptimeMillis()
                    val scaled = MotionEvent.obtain(
                        event.downTime,
                        now,
                        event.action,
                        event.x * sx,
                        event.y * sy,
                        0
                    )
                    scaled.source = event.source
                    view.dispatchTouchEvent(scaled)
                    scaled.recycle()
                } else {
                    view.dispatchTouchEvent(event)
                }
            }
            event.recycle()
        }
        if (delay > 0L) {
            mainHandler.postDelayed(task, delay)
        } else {
            mainHandler.post(task)
        }
    }

    fun release() {
        touchMapper.release()
        mainHandler.post { releaseDisplayInternal() }
        surfaceTexture?.release()
        surfaceTexture = null
    }

    private fun releaseDisplayInternal() {
        presentation?.dismiss()
        presentation = null
        virtualDisplay?.release()
        virtualDisplay = null
        virtualSurface?.release()
        virtualSurface = null
    }

    private inner class InnerPresentation(
        outerContext: Context,
        display: Display
    ) : Presentation(outerContext, display) {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            setContentView(layoutResId)
            onPresentationCreated(this)
        }
    }
}
