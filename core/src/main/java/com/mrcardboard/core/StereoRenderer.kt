package com.mrcardboard.core

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

abstract class StereoRenderer(
    private val headTracker: HeadTracker,
    private val onCameraSurfaceReady: (SurfaceTexture) -> Unit
) : GLSurfaceView.Renderer {

    companion object {
        const val FBO_WIDTH = 1280
        const val FBO_HEIGHT = 960
    }

    @Volatile var k1: Float = 0.22f
    @Volatile var k2: Float = 0.10f
    @Volatile var ipdOffset: Float = 0.0f
    @Volatile var showCamera: Boolean = true
    @Volatile var latestHands: List<HandState> = emptyList()

    @Volatile
    var lastViewMatrix: FloatArray = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
        private set

    val projMatrix: FloatArray = FloatArray(16).apply {
        Matrix.perspectiveM(
            this,
            0,
            90f,
            FBO_WIDTH.toFloat() / FBO_HEIGHT.toFloat(),
            0.05f,
            50f
        )
    }

    protected var oes3dProgram = 0
        private set
    protected var lit3dProgram = 0
        private set

    private var screenWidth = 1920
    private var screenHeight = 1080
    private var oesProgram = 0
    private var distortionProgram = 0
    private var pointProgram = 0
    private var fbo: GlUtil.Fbo? = null

    private var cameraTexId = 0
    private var cameraSurfaceTexture: SurfaceTexture? = null
    private val cameraFrameAvailable = AtomicBoolean(false)
    private val cameraTexMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    private val fullQuadPos: FloatBuffer = GlUtil.createFloatBuffer(
        floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    )
    private val fullQuadTex: FloatBuffer = GlUtil.createFloatBuffer(
        floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    )
    private val pointPosBuffer: FloatBuffer = GlUtil.createFloatBuffer(FloatArray(42))
    private val linePosBuffer: FloatBuffer = GlUtil.createFloatBuffer(FloatArray(84))

    private val handConnections = intArrayOf(
        0, 1, 1, 2, 2, 3, 3, 4,         // Thumb
        0, 5, 5, 6, 6, 7, 7, 8,         // Index
        5, 9, 9, 10, 10, 11, 11, 12,    // Middle
        9, 13, 13, 14, 14, 15, 15, 16,  // Ring
        13, 17, 0, 17, 17, 18, 18, 19, 19, 20 // Pinky & palm
    )

    open fun onGlReady() {}

    abstract fun drawScene(view: FloatArray, proj: FloatArray)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.039f, 0.039f, 0.063f, 1f)

        oesProgram = GlUtil.createProgram(GlUtil.OES_VERTEX_SHADER, GlUtil.OES_FRAGMENT_SHADER)
        oes3dProgram = GlUtil.createProgram(GlUtil.OES_3D_VERTEX_SHADER, GlUtil.OES_FRAGMENT_SHADER)
        lit3dProgram = GlUtil.createProgram(GlUtil.LIT_3D_VERTEX_SHADER, GlUtil.LIT_3D_FRAGMENT_SHADER)
        distortionProgram = GlUtil.createProgram(
            GlUtil.DISTORTION_VERTEX_SHADER,
            GlUtil.DISTORTION_FRAGMENT_SHADER
        )
        pointProgram = GlUtil.createProgram(GlUtil.POINT_VERTEX_SHADER, GlUtil.POINT_FRAGMENT_SHADER)

        fbo = GlUtil.createFbo(FBO_WIDTH, FBO_HEIGHT)

        cameraTexId = GlUtil.createOesTexture()
        cameraSurfaceTexture = SurfaceTexture(cameraTexId).apply {
            setOnFrameAvailableListener { cameraFrameAvailable.set(true) }
        }
        cameraSurfaceTexture?.let(onCameraSurfaceReady)

        onGlReady()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        screenWidth = width.coerceAtLeast(1)
        screenHeight = height.coerceAtLeast(1)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (cameraFrameAvailable.compareAndSet(true, false)) {
            cameraSurfaceTexture?.let {
                it.updateTexImage()
                it.getTransformMatrix(cameraTexMatrix)
            }
        }

        headTracker.getViewMatrix(viewMatrix)
        lastViewMatrix = viewMatrix.copyOf()

        val currentFbo = fbo ?: return

        // 1. Render scene into FBO
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, currentFbo.fboId)
        GLES30.glViewport(0, 0, currentFbo.width, currentFbo.height)
        GLES30.glClearColor(0.039f, 0.039f, 0.063f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        if (showCamera) {
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            GLES30.glDisable(GLES30.GL_BLEND)
            drawCameraBackground()
        }

        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        drawScene(viewMatrix, projMatrix)

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        drawHandCursors()

        // 2. Output FBO to left & right eye with barrel distortion
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        val halfW = screenWidth / 2
        drawEye(0, 0, halfW, screenHeight, currentFbo.textureId, ipdOffset)
        drawEye(halfW, 0, screenWidth - halfW, screenHeight, currentFbo.textureId, -ipdOffset)
    }

    protected fun drawLitMesh(
        mesh: Mesh,
        model: FloatArray,
        view: FloatArray,
        proj: FloatArray,
        r: Float,
        g: Float,
        b: Float,
        a: Float = 1f
    ) {
        Matrix.multiplyMM(vpMatrix, 0, proj, 0, view, 0)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, model, 0)

        GLES30.glUseProgram(lit3dProgram)
        val uMVP = GLES30.glGetUniformLocation(lit3dProgram, "uMVP")
        val uModel = GLES30.glGetUniformLocation(lit3dProgram, "uModel")
        val uColor = GLES30.glGetUniformLocation(lit3dProgram, "uColor")

        GLES30.glUniformMatrix4fv(uMVP, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(uModel, 1, false, model, 0)
        GLES30.glUniform4f(uColor, r, g, b, a)
        mesh.draw(lit3dProgram)
    }

    private fun drawCameraBackground() {
        GLES30.glUseProgram(oesProgram)
        val uTexMatrix = GLES30.glGetUniformLocation(oesProgram, "uTexMatrix")
        val uAlpha = GLES30.glGetUniformLocation(oesProgram, "uAlpha")
        val sTexture = GLES30.glGetUniformLocation(oesProgram, "sTexture")

        GLES30.glUniformMatrix4fv(uTexMatrix, 1, false, cameraTexMatrix, 0)
        GLES30.glUniform1f(uAlpha, 1.0f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
        GLES30.glUniform1i(sTexture, 0)

        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, fullQuadPos)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, fullQuadTex)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
    }

    private fun drawHandCursors() {
        val hands = latestHands
        if (hands.isEmpty()) return

        GLES30.glUseProgram(pointProgram)
        val uPointSize = GLES30.glGetUniformLocation(pointProgram, "uPointSize")
        val uColor = GLES30.glGetUniformLocation(pointProgram, "uColor")
        GLES30.glEnableVertexAttribArray(0)

        for (h in hands) {
            val active = h.pinching || h.grabbing

            // 1. Draw hand skeleton bones (GL_LINES)
            if (h.landmarks.size >= 21) {
                linePosBuffer.position(0)
                for (idx in handConnections) {
                    val p = h.landmarks[idx]
                    linePosBuffer.put(p.first * 2f - 1f)
                    linePosBuffer.put(1f - p.second * 2f)
                }
                linePosBuffer.position(0)
                GLES30.glLineWidth(5f)
                if (active) {
                    GLES30.glUniform4f(uColor, 0.20f, 0.95f, 0.45f, 0.85f)
                } else {
                    GLES30.glUniform4f(uColor, 0.25f, 0.82f, 1.0f, 0.78f)
                }
                GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, linePosBuffer)
                GLES30.glDrawArrays(GLES30.GL_LINES, 0, handConnections.size)

                // 2. Draw 21 joint dots
                pointPosBuffer.position(0)
                for (p in h.landmarks) {
                    pointPosBuffer.put(p.first * 2f - 1f)
                    pointPosBuffer.put(1f - p.second * 2f)
                }
                pointPosBuffer.position(0)
                GLES30.glUniform1f(uPointSize, 12f)
                GLES30.glUniform4f(uColor, 0.92f, 0.96f, 1.0f, 0.85f)
                GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, pointPosBuffer)
                GLES30.glDrawArrays(GLES30.GL_POINTS, 0, 21)
            }

            // 3. Draw main index-finger cursor dot
            pointPosBuffer.position(0)
            pointPosBuffer.put(h.x * 2f - 1f)
            pointPosBuffer.put(1f - h.y * 2f)
            pointPosBuffer.position(0)

            GLES30.glUniform1f(uPointSize, if (active) 32f else 24f)
            if (active) {
                GLES30.glUniform4f(uColor, 0.15f, 0.95f, 0.35f, 0.98f)
            } else {
                GLES30.glUniform4f(uColor, 1.0f, 1.0f, 1.0f, 0.98f)
            }
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, pointPosBuffer)
            GLES30.glDrawArrays(GLES30.GL_POINTS, 0, 1)
        }
        GLES30.glDisableVertexAttribArray(0)
    }

    private fun drawEye(x: Int, y: Int, w: Int, h: Int, textureId: Int, eyeIpdOffset: Float) {
        GLES30.glViewport(x, y, w, h)
        GLES30.glUseProgram(distortionProgram)

        val uK1 = GLES30.glGetUniformLocation(distortionProgram, "uK1")
        val uK2 = GLES30.glGetUniformLocation(distortionProgram, "uK2")
        val uCenterOffset = GLES30.glGetUniformLocation(distortionProgram, "uCenterOffset")
        val sTexture = GLES30.glGetUniformLocation(distortionProgram, "sTexture")

        GLES30.glUniform1f(uK1, k1)
        GLES30.glUniform1f(uK2, k2)
        GLES30.glUniform2f(uCenterOffset, eyeIpdOffset, 0f)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
        GLES30.glUniform1i(sTexture, 0)

        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, fullQuadPos)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, fullQuadTex)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    open fun release() {
        cameraSurfaceTexture?.release()
        cameraSurfaceTexture = null
    }
}
