package com.mrcardboard.app

import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

data class CursorState(
    val visible: Boolean = false,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val pinching: Boolean = false,
    val thumbX: Float = 0.5f,
    val thumbY: Float = 0.5f,
    val indexX: Float = 0.5f,
    val indexY: Float = 0.5f
)

class MrRenderer(
    private val onCameraSurfaceReady: (SurfaceTexture) -> Unit,
    private val onPanelSurfaceReady: (SurfaceTexture) -> Unit
) : GLSurfaceView.Renderer {

    companion object {
        const val FBO_WIDTH = 1280
        const val FBO_HEIGHT = 1440
        const val PANEL_WIDTH = 1280
        const val PANEL_HEIGHT = 800
    }

    @Volatile var k1: Float = 0.22f
    @Volatile var k2: Float = 0.10f
    @Volatile var ipdOffset: Float = 0.0f
    @Volatile var panelScale: Float = 0.78f
    @Volatile var cursorState: CursorState = CursorState()

    private var screenWidth = 1920
    private var screenHeight = 1080

    private var oesProgram = 0
    private var distortionProgram = 0
    private var pointProgram = 0

    private var fbo: GlUtil.Fbo? = null

    private var cameraTexId = 0
    private var panelTexId = 0
    private var cameraSurfaceTexture: SurfaceTexture? = null
    private var panelSurfaceTexture: SurfaceTexture? = null

    private val cameraFrameAvailable = AtomicBoolean(false)
    private val panelFrameAvailable = AtomicBoolean(false)

    private val cameraTexMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val panelTexMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

    private val fullQuadPos: FloatBuffer = GlUtil.createFloatBuffer(
        floatArrayOf(
            -1f, -1f,
             1f, -1f,
            -1f,  1f,
             1f,  1f
        )
    )

    private val fullQuadTex: FloatBuffer = GlUtil.createFloatBuffer(
        floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )
    )

    private val panelQuadPos: FloatBuffer = GlUtil.createFloatBuffer(FloatArray(8))
    private val pointPosBuffer: FloatBuffer = GlUtil.createFloatBuffer(FloatArray(6))

    fun getPanelRectNormalized(): RectF {
        val w = panelScale.coerceIn(0.35f, 0.96f)
        val fboAspect = FBO_WIDTH.toFloat() / FBO_HEIGHT.toFloat()
        val panelAspect = PANEL_WIDTH.toFloat() / PANEL_HEIGHT.toFloat()
        val h = (w * fboAspect / panelAspect).coerceIn(0.2f, 0.92f)
        val left = (1f - w) * 0.5f
        val top = (1f - h) * 0.5f
        return RectF(left, top, left + w, top + h)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)

        oesProgram = GlUtil.createProgram(GlUtil.OES_VERTEX_SHADER, GlUtil.OES_FRAGMENT_SHADER)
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

        panelTexId = GlUtil.createOesTexture()
        panelSurfaceTexture = SurfaceTexture(panelTexId).apply {
            setDefaultBufferSize(PANEL_WIDTH, PANEL_HEIGHT)
            setOnFrameAvailableListener { panelFrameAvailable.set(true) }
        }

        cameraSurfaceTexture?.let(onCameraSurfaceReady)
        panelSurfaceTexture?.let(onPanelSurfaceReady)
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
        if (panelFrameAvailable.compareAndSet(true, false)) {
            panelSurfaceTexture?.let {
                it.updateTexImage()
                it.getTransformMatrix(panelTexMatrix)
            }
        }

        val currentFbo = fbo ?: return

        // 1. Render scene into FBO
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, currentFbo.fboId)
        GLES30.glViewport(0, 0, currentFbo.width, currentFbo.height)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        // (a) Camera passthrough background
        GLES30.glDisable(GLES30.GL_BLEND)
        drawOesQuad(cameraTexId, fullQuadPos, cameraTexMatrix, 1.0f)

        // (b) VirtualDisplay UI panel quad
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        updatePanelQuadBuffer()
        drawOesQuad(panelTexId, panelQuadPos, panelTexMatrix, 0.96f)

        // (c) Hand cursor & landmark dots
        drawCursor()

        // 2. Render FBO to left and right eye halves with barrel distortion
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        val halfW = screenWidth / 2
        drawEye(0, 0, halfW, screenHeight, currentFbo.textureId, ipdOffset)
        drawEye(halfW, 0, screenWidth - halfW, screenHeight, currentFbo.textureId, -ipdOffset)
    }

    private fun updatePanelQuadBuffer() {
        val r = getPanelRectNormalized()
        val leftNdc = r.left * 2f - 1f
        val rightNdc = r.right * 2f - 1f
        val topNdc = 1f - r.top * 2f
        val bottomNdc = 1f - r.bottom * 2f

        panelQuadPos.position(0)
        panelQuadPos.put(leftNdc); panelQuadPos.put(bottomNdc)
        panelQuadPos.put(rightNdc); panelQuadPos.put(bottomNdc)
        panelQuadPos.put(leftNdc); panelQuadPos.put(topNdc)
        panelQuadPos.put(rightNdc); panelQuadPos.put(topNdc)
        panelQuadPos.position(0)
    }

    private fun drawOesQuad(
        texId: Int,
        posBuffer: FloatBuffer,
        texMatrix: FloatArray,
        alpha: Float
    ) {
        GLES30.glUseProgram(oesProgram)

        val uTexMatrix = GLES30.glGetUniformLocation(oesProgram, "uTexMatrix")
        val uAlpha = GLES30.glGetUniformLocation(oesProgram, "uAlpha")
        val sTexture = GLES30.glGetUniformLocation(oesProgram, "sTexture")

        GLES30.glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)
        GLES30.glUniform1f(uAlpha, alpha)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES30.glUniform1i(sTexture, 0)

        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, posBuffer)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, fullQuadTex)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
    }

    private fun drawCursor() {
        val c = cursorState
        if (!c.visible) return

        GLES30.glUseProgram(pointProgram)
        val uPointSize = GLES30.glGetUniformLocation(pointProgram, "uPointSize")
        val uColor = GLES30.glGetUniformLocation(pointProgram, "uColor")

        // Subtle dots for thumb and index tips
        pointPosBuffer.position(0)
        pointPosBuffer.put(c.thumbX * 2f - 1f); pointPosBuffer.put(1f - c.thumbY * 2f)
        pointPosBuffer.put(c.indexX * 2f - 1f); pointPosBuffer.put(1f - c.indexY * 2f)
        pointPosBuffer.position(0)

        GLES30.glUniform1f(uPointSize, 18f)
        GLES30.glUniform4f(uColor, 0.7f, 0.85f, 1.0f, 0.65f)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, pointPosBuffer)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, 2)

        // Main cursor dot (white idle, green when pinching)
        pointPosBuffer.position(0)
        pointPosBuffer.put(c.x * 2f - 1f); pointPosBuffer.put(1f - c.y * 2f)
        pointPosBuffer.position(0)

        GLES30.glUniform1f(uPointSize, if (c.pinching) 34f else 28f)
        if (c.pinching) {
            GLES30.glUniform4f(uColor, 0.15f, 0.95f, 0.35f, 0.95f)
        } else {
            GLES30.glUniform4f(uColor, 1.0f, 1.0f, 1.0f, 0.95f)
        }
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, 1)
        GLES30.glDisableVertexAttribArray(0)
    }

    private fun drawEye(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        textureId: Int,
        eyeIpdOffset: Float
    ) {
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

    fun release() {
        cameraSurfaceTexture?.release()
        cameraSurfaceTexture = null
        panelSurfaceTexture?.release()
        panelSurfaceTexture = null
    }
}
