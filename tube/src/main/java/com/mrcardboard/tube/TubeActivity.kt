package com.mrcardboard.tube

import android.annotation.SuppressLint
import android.app.Presentation
import android.graphics.SurfaceTexture
import android.opengl.Matrix
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import com.mrcardboard.core.HandState
import com.mrcardboard.core.HeadTracker
import com.mrcardboard.core.Mesh
import com.mrcardboard.core.StereoRenderer
import com.mrcardboard.core.Vec3
import com.mrcardboard.core.VrActivity
import com.mrcardboard.core.VrPanel
import java.util.Locale

class TubeActivity : VrActivity() {

    companion object {
        private const val YOUTUBE_URL = "https://m.youtube.com"
    }

    private lateinit var panel: VrPanel
    private var webView: WebView? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var customViewContainer: FrameLayout? = null

    override fun createRenderer(
        headTracker: HeadTracker,
        onCameraSurfaceReady: (SurfaceTexture) -> Unit
    ): StereoRenderer {
        panel = VrPanel(
            context = this,
            pixelWidth = 1600,
            pixelHeight = 900,
            layoutResId = R.layout.tube_panel,
            onPresentationCreated = { pres -> setupPanelUi(pres) }
        ).apply {
            center = Vec3(0f, 0f, -2.0f)
            worldWidth = settings.screenWidth.coerceIn(1.6f, 4.0f)
        }

        return TubeRenderer(headTracker, onCameraSurfaceReady).apply {
            showCamera = false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupPanelUi(pres: Presentation) {
        val wv = pres.findViewById<WebView>(R.id.webView)
        val cvContainer = pres.findViewById<FrameLayout>(R.id.customViewContainer)
        val lensPanel = pres.findViewById<View>(R.id.lensPanel)

        val btnBack = pres.findViewById<Button>(R.id.btnBack)
        val btnHome = pres.findViewById<Button>(R.id.btnHome)
        val btnRecenter = pres.findViewById<Button>(R.id.btnRecenter)
        val btnSizeMinus = pres.findViewById<Button>(R.id.btnSizeMinus)
        val btnSizePlus = pres.findViewById<Button>(R.id.btnSizePlus)
        val btnBgToggle = pres.findViewById<Button>(R.id.btnBgToggle)
        val btnLens = pres.findViewById<Button>(R.id.btnLens)

        webView = wv
        customViewContainer = cvContainer

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString =
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        }

        wv.webViewClient = WebViewClient()
        wv.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                customView?.let { cvContainer.removeView(it) }
                customView = view
                customViewCallback = callback
                cvContainer.addView(view)
                cvContainer.visibility = View.VISIBLE
            }

            override fun onHideCustomView() {
                customView?.let { cvContainer.removeView(it) }
                customView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                cvContainer.visibility = View.GONE
            }
        }
        wv.loadUrl(YOUTUBE_URL)

        btnBack.setOnClickListener { onVrBack() }
        btnHome.setOnClickListener {
            hideCustomViewIfAny()
            wv.loadUrl(YOUTUBE_URL)
        }
        btnRecenter.setOnClickListener { headTracker.recenter() }

        btnSizeMinus.setOnClickListener {
            val next = (panel.worldWidth - 0.3f).coerceIn(1.6f, 4.0f)
            panel.worldWidth = next
            settings.screenWidth = next
        }
        btnSizePlus.setOnClickListener {
            val next = (panel.worldWidth + 0.3f).coerceIn(1.6f, 4.0f)
            panel.worldWidth = next
            settings.screenWidth = next
        }

        btnBgToggle.setOnClickListener {
            renderer.showCamera = !renderer.showCamera
            btnBgToggle.text = if (renderer.showCamera) "Камера" else "Кинозал"
        }

        btnLens.setOnClickListener {
            lensPanel.visibility = if (lensPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        setupLensControls(pres)
    }

    private fun setupLensControls(pres: Presentation) {
        val tvK1 = pres.findViewById<TextView>(R.id.tvK1)
        val seekK1 = pres.findViewById<SeekBar>(R.id.seekK1)
        val tvK2 = pres.findViewById<TextView>(R.id.tvK2)
        val seekK2 = pres.findViewById<SeekBar>(R.id.seekK2)
        val tvIpd = pres.findViewById<TextView>(R.id.tvIpd)
        val seekIpd = pres.findViewById<SeekBar>(R.id.seekIpd)
        val btnReset = pres.findViewById<Button>(R.id.btnResetLens)

        fun sync() {
            seekK1.progress = ((settings.k1 / 0.60f) * 100f).toInt().coerceIn(0, 100)
            tvK1.text = String.format(Locale.US, "Дисторсия K1: %.2f", settings.k1)
            seekK2.progress = ((settings.k2 / 0.50f) * 100f).toInt().coerceIn(0, 100)
            tvK2.text = String.format(Locale.US, "Дисторсия K2: %.2f", settings.k2)
            seekIpd.progress = (((settings.ipd + 0.25f) / 0.50f) * 100f).toInt().coerceIn(0, 100)
            tvIpd.text = String.format(Locale.US, "Смещение IPD: %.2f", settings.ipd)
        }
        sync()

        seekK1.setOnSeekBarChangeListener(seekListener { p ->
            settings.k1 = (p / 100f) * 0.60f
            applyLensSettings()
            tvK1.text = String.format(Locale.US, "Дисторсия K1: %.2f", settings.k1)
        })
        seekK2.setOnSeekBarChangeListener(seekListener { p ->
            settings.k2 = (p / 100f) * 0.50f
            applyLensSettings()
            tvK2.text = String.format(Locale.US, "Дисторсия K2: %.2f", settings.k2)
        })
        seekIpd.setOnSeekBarChangeListener(seekListener { p ->
            settings.ipd = (p / 100f) * 0.50f - 0.25f
            applyLensSettings()
            tvIpd.text = String.format(Locale.US, "Смещение IPD: %.2f", settings.ipd)
        })
        btnReset.setOnClickListener {
            settings.resetLens()
            applyLensSettings()
            sync()
        }
    }

    private fun seekListener(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) onChange(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }

    private fun hideCustomViewIfAny(): Boolean {
        if (customView != null) {
            customView?.let { customViewContainer?.removeView(it) }
            customView = null
            customViewCallback?.onCustomViewHidden()
            customViewCallback = null
            customViewContainer?.visibility = View.GONE
            return true
        }
        return false
    }

    override fun onHandsUpdated(hands: List<HandState>) {
        panel.handleHandInput(hands, renderer.lastViewMatrix, renderer.projMatrix)
    }

    override fun onVrBack(): Boolean {
        if (hideCustomViewIfAny()) return true
        val wv = webView ?: return false
        if (wv.canGoBack()) {
            wv.goBack()
            return true
        }
        return false
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        webView?.destroy()
        webView = null
        panel.release()
        super.onDestroy()
    }

    private inner class TubeRenderer(
        headTracker: HeadTracker,
        onCameraSurfaceReady: (SurfaceTexture) -> Unit
    ) : StereoRenderer(headTracker, onCameraSurfaceReady) {

        private var floorMesh: Mesh? = null
        private val floorModel = FloatArray(16)

        override fun onGlReady() {
            panel.initGl()
            floorMesh = Mesh.createQuad()
        }

        override fun drawScene(view: FloatArray, proj: FloatArray) {
            if (!showCamera) {
                floorMesh?.let { mesh ->
                    Matrix.setIdentityM(floorModel, 0)
                    Matrix.translateM(floorModel, 0, 0f, -1.6f, -2.0f)
                    Matrix.rotateM(floorModel, 0, -90f, 1f, 0f, 0f)
                    Matrix.scaleM(floorModel, 0, 12f, 12f, 1f)
                    drawLitMesh(mesh, floorModel, view, proj, 0.08f, 0.09f, 0.13f, 1f)
                }
            }
            panel.draw(oes3dProgram, view, proj, 0.98f)
        }

        override fun release() {
            floorMesh?.release()
            floorMesh = null
            super.release()
        }
    }
}
