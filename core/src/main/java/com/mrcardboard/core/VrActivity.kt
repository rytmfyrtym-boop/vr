package com.mrcardboard.core

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

abstract class VrActivity : AppCompatActivity() {

    protected lateinit var settings: Settings
        private set
    protected lateinit var headTracker: HeadTracker
        private set
    protected lateinit var renderer: StereoRenderer
        private set
    protected lateinit var glSurfaceView: GLSurfaceView
        private set

    private lateinit var handTracker: HandTracker
    private lateinit var handInputProcessor: HandInputProcessor
    private lateinit var cameraController: CameraController

    @Volatile
    private var pendingCameraSurface: SurfaceTexture? = null

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            pendingCameraSurface?.let { cameraController.start(it) }
        } else {
            Toast.makeText(
                this,
                "Нужен доступ к камере для трекинга рук и MR-режима",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    abstract fun createRenderer(
        headTracker: HeadTracker,
        onCameraSurfaceReady: (SurfaceTexture) -> Unit
    ): StereoRenderer

    abstract fun onHandsUpdated(hands: List<HandState>)

    abstract fun onVrBack(): Boolean

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableImmersiveMode()

        settings = Settings(this)
        headTracker = HeadTracker(this)

        renderer = createRenderer(headTracker) { surfaceTexture ->
            pendingCameraSurface = surfaceTexture
            runOnUiThread { startCameraIfPermitted(surfaceTexture) }
        }
        applyLensSettings()

        handInputProcessor = HandInputProcessor { hands ->
            renderer.latestHands = hands
            onHandsUpdated(hands)
        }

        handTracker = HandTracker(
            context = this,
            onResult = { result -> handInputProcessor.onHandResult(result) },
            onModelMissing = {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Модель hand_landmarker.task не найдена — трекинг рук отключён",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
        handTracker.init()

        cameraController = CameraController(
            context = this,
            lifecycleOwner = this,
            onAnalysisFrame = { imageProxy -> handTracker.processImageProxy(imageProxy) }
        )

        glSurfaceView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        setContentView(glSurfaceView)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!onVrBack()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        if (!hasCameraPermission()) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    protected fun applyLensSettings() {
        renderer.k1 = settings.k1
        renderer.k2 = settings.k2
        renderer.ipdOffset = settings.ipd
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun startCameraIfPermitted(surfaceTexture: SurfaceTexture) {
        if (hasCameraPermission()) {
            cameraController.start(surfaceTexture)
        }
    }

    private fun enableImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    override fun onResume() {
        super.onResume()
        headTracker.start()
        glSurfaceView.onResume()
    }

    override fun onPause() {
        headTracker.stop()
        glSurfaceView.onPause()
        super.onPause()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                settings.ipd = (settings.ipd + 0.02f).coerceIn(-0.35f, 0.25f)
                applyLensSettings()
                SoundFx.playClick()
                Toast.makeText(this, String.format("IPD: %.2f", settings.ipd), Toast.LENGTH_SHORT).show()
                return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                settings.ipd = (settings.ipd - 0.02f).coerceIn(-0.35f, 0.25f)
                applyLensSettings()
                SoundFx.playClick()
                Toast.makeText(this, String.format("IPD: %.2f", settings.ipd), Toast.LENGTH_SHORT).show()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        cameraController.shutdown()
        handTracker.close()
        renderer.release()
        super.onDestroy()
    }
}
