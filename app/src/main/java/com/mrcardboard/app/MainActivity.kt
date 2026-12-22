package com.mrcardboard.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : AppCompatActivity() {

    private lateinit var glSurfaceView: GLSurfaceView
    private lateinit var renderer: MrRenderer
    private lateinit var panelManager: PanelPresentationManager
    private lateinit var handTracker: HandTracker
    private lateinit var inputInjector: InputInjector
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
                "Нужен доступ к камере для режима совмещённой реальности",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableImmersiveMode()

        renderer = MrRenderer(
            onCameraSurfaceReady = { surfaceTexture ->
                pendingCameraSurface = surfaceTexture
                runOnUiThread { startCameraIfPermitted(surfaceTexture) }
            },
            onPanelSurfaceReady = { surfaceTexture ->
                panelManager.attachSurface(surfaceTexture)
            }
        )

        panelManager = PanelPresentationManager(this, renderer)

        inputInjector = InputInjector(
            panelWidth = MrRenderer.PANEL_WIDTH,
            panelHeight = MrRenderer.PANEL_HEIGHT,
            getPanelRect = { renderer.getPanelRectNormalized() },
            onCursorUpdated = { state -> renderer.cursorState = state },
            onMotionEvent = { event -> panelManager.dispatchTouch(event) }
        )

        handTracker = HandTracker(
            context = this,
            onResult = { result -> inputInjector.onHandResult(result) },
            onModelMissing = {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Модель hand_landmarker.task не найдена в assets — трекинг рук отключён",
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
                if (!panelManager.handleBack()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        if (!hasCameraPermission()) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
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
        if (hasFocus) {
            enableImmersiveMode()
        }
    }

    override fun onResume() {
        super.onResume()
        glSurfaceView.onResume()
    }

    override fun onPause() {
        glSurfaceView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        cameraController.shutdown()
        handTracker.close()
        panelManager.release()
        renderer.release()
        super.onDestroy()
    }
}
