package com.mrcardboard.hub

import android.annotation.SuppressLint
import android.app.Presentation
import android.graphics.SurfaceTexture
import android.opengl.Matrix
import android.os.SystemClock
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
import com.mrcardboard.core.SoundFx
import com.mrcardboard.core.StereoRenderer
import com.mrcardboard.core.Vec3
import com.mrcardboard.core.VrActivity
import com.mrcardboard.core.VrPanel
import java.util.Locale

class HubActivity : VrActivity() {

    companion object {
        private const val YOUTUBE_URL = "https://m.youtube.com"
    }

    private enum class HubMode { MENU, YOUTUBE, BALLS, BOW, POP }

    @Volatile
    private var mode: HubMode = HubMode.MENU

    private lateinit var menuPanel: VrPanel
    private lateinit var youtubePanel: VrPanel
    private lateinit var hudPanel: VrPanel

    private var tvHudScore: TextView? = null
    private var tvHudTimer: TextView? = null

    private var ytWebView: WebView? = null
    private var ytCustomView: View? = null
    private var ytCustomViewCallback: WebChromeClient.CustomViewCallback? = null
    private var ytCustomViewContainer: FrameLayout? = null
    private var ytLoaded = false
    private var ytShowCamera = false

    private lateinit var ballsGame: BallsGame
    private lateinit var bowGame: BowGame
    private lateinit var popGame: PopGame

    override fun createRenderer(
        headTracker: HeadTracker,
        onCameraSurfaceReady: (SurfaceTexture) -> Unit
    ): StereoRenderer {
        ballsGame = BallsGame { score, sec ->
            runOnUiThread {
                tvHudScore?.text = "Очки: $score"
                tvHudTimer?.text = "Время: $sec"
            }
        }

        bowGame = BowGame { score ->
            runOnUiThread {
                tvHudScore?.text = "Очки: $score"
                tvHudTimer?.text = "Лук (∞)"
            }
        }

        popGame = PopGame { score, sec ->
            runOnUiThread {
                tvHudScore?.text = "Очки: $score"
                tvHudTimer?.text = "Время: $sec"
            }
        }

        menuPanel = VrPanel(
            context = this,
            pixelWidth = 1280,
            pixelHeight = 800,
            layoutResId = R.layout.hub_menu,
            onPresentationCreated = { pres -> setupMenuUi(pres) }
        ).apply {
            center = Vec3(0f, 0f, -1.8f)
            worldWidth = 1.65f
            visible = true
        }

        youtubePanel = VrPanel(
            context = this,
            pixelWidth = 1600,
            pixelHeight = 900,
            layoutResId = R.layout.hub_youtube,
            onPresentationCreated = { pres -> setupYouTubeUi(pres) }
        ).apply {
            center = Vec3(0f, 0f, -2.0f)
            worldWidth = settings.screenWidth.coerceIn(1.6f, 4.0f)
            visible = false
        }

        hudPanel = VrPanel(
            context = this,
            pixelWidth = 640,
            pixelHeight = 360,
            layoutResId = R.layout.hub_hud,
            onPresentationCreated = { pres -> setupHudUi(pres) }
        ).apply {
            center = Vec3(-0.75f, -0.45f, -1.5f)
            worldWidth = 0.72f
            visible = false
        }

        return HubRenderer(headTracker, onCameraSurfaceReady).apply {
            showCamera = true
        }
    }

    private fun setupMenuUi(pres: Presentation) {
        val tilesContainer = pres.findViewById<View>(R.id.tilesContainer)
        val lensContainer = pres.findViewById<View>(R.id.lensContainer)

        pres.findViewById<Button>(R.id.btnYouTube).setOnClickListener { SoundFx.playClick(); enterMode(HubMode.YOUTUBE) }
        pres.findViewById<Button>(R.id.btnBalls).setOnClickListener { SoundFx.playClick(); enterMode(HubMode.BALLS) }
        pres.findViewById<Button>(R.id.btnBow).setOnClickListener { SoundFx.playClick(); enterMode(HubMode.BOW) }
        pres.findViewById<Button>(R.id.btnPop).setOnClickListener { SoundFx.playClick(); enterMode(HubMode.POP) }
        pres.findViewById<Button>(R.id.btnRecenter).setOnClickListener { SoundFx.playClick(); headTracker.recenter() }

        pres.findViewById<Button>(R.id.btnLens).setOnClickListener {
            tilesContainer.visibility = View.GONE
            lensContainer.visibility = View.VISIBLE
        }
        pres.findViewById<Button>(R.id.btnCloseLens).setOnClickListener {
            lensContainer.visibility = View.GONE
            tilesContainer.visibility = View.VISIBLE
        }

        val tvK1 = pres.findViewById<TextView>(R.id.tvK1)
        val seekK1 = pres.findViewById<SeekBar>(R.id.seekK1)
        val tvK2 = pres.findViewById<TextView>(R.id.tvK2)
        val seekK2 = pres.findViewById<SeekBar>(R.id.seekK2)
        val tvIpd = pres.findViewById<TextView>(R.id.tvIpd)
        val seekIpd = pres.findViewById<SeekBar>(R.id.seekIpd)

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
        pres.findViewById<Button>(R.id.btnResetLens).setOnClickListener {
            settings.resetLens()
            applyLensSettings()
            sync()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupYouTubeUi(pres: Presentation) {
        val wv = pres.findViewById<WebView>(R.id.ytWebView)
        val cvContainer = pres.findViewById<FrameLayout>(R.id.ytCustomViewContainer)
        ytWebView = wv
        ytCustomViewContainer = cvContainer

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
                ytCustomView?.let { cvContainer.removeView(it) }
                ytCustomView = view
                ytCustomViewCallback = callback
                cvContainer.addView(view)
                cvContainer.visibility = View.VISIBLE
            }

            override fun onHideCustomView() {
                ytCustomView?.let { cvContainer.removeView(it) }
                ytCustomView = null
                ytCustomViewCallback?.onCustomViewHidden()
                ytCustomViewCallback = null
                cvContainer.visibility = View.GONE
            }
        }

        pres.findViewById<Button>(R.id.btnYtMenu).setOnClickListener { enterMode(HubMode.MENU) }
        pres.findViewById<Button>(R.id.btnYtBack).setOnClickListener {
            if (!hideYtCustomViewIfAny()) {
                if (wv.canGoBack()) wv.goBack() else enterMode(HubMode.MENU)
            }
        }
        pres.findViewById<Button>(R.id.btnYtHome).setOnClickListener {
            hideYtCustomViewIfAny()
            wv.loadUrl(YOUTUBE_URL)
        }
        pres.findViewById<Button>(R.id.btnYtRecenter).setOnClickListener { headTracker.recenter() }
        pres.findViewById<Button>(R.id.btnYtSizeMinus).setOnClickListener {
            val next = (youtubePanel.worldWidth - 0.3f).coerceIn(1.6f, 4.0f)
            youtubePanel.worldWidth = next
            settings.screenWidth = next
        }
        pres.findViewById<Button>(R.id.btnYtSizePlus).setOnClickListener {
            val next = (youtubePanel.worldWidth + 0.3f).coerceIn(1.6f, 4.0f)
            youtubePanel.worldWidth = next
            settings.screenWidth = next
        }

        val btnBg = pres.findViewById<Button>(R.id.btnYtBgToggle)
        btnBg.setOnClickListener {
            ytShowCamera = !ytShowCamera
            renderer.showCamera = ytShowCamera
            btnBg.text = if (ytShowCamera) "Камера" else "Кинозал"
        }
    }

    private fun hideYtCustomViewIfAny(): Boolean {
        if (ytCustomView != null) {
            ytCustomView?.let { ytCustomViewContainer?.removeView(it) }
            ytCustomView = null
            ytCustomViewCallback?.onCustomViewHidden()
            ytCustomViewCallback = null
            ytCustomViewContainer?.visibility = View.GONE
            return true
        }
        return false
    }

    private fun setupHudUi(pres: Presentation) {
        tvHudScore = pres.findViewById(R.id.tvHudScore)
        tvHudTimer = pres.findViewById(R.id.tvHudTimer)

        pres.findViewById<Button>(R.id.btnHudMenu).setOnClickListener { SoundFx.playClick(); enterMode(HubMode.MENU) }
        pres.findViewById<Button>(R.id.btnHudRestart).setOnClickListener {
            SoundFx.playClick()
            when (mode) {
                HubMode.BALLS -> ballsGame.reset()
                HubMode.BOW -> bowGame.reset()
                HubMode.POP -> popGame.reset()
                else -> Unit
            }
        }
    }

    private fun enterMode(next: HubMode) {
        mode = next
        menuPanel.visible = (next == HubMode.MENU)
        youtubePanel.visible = (next == HubMode.YOUTUBE)
        hudPanel.visible = (next == HubMode.BALLS || next == HubMode.BOW || next == HubMode.POP)

        renderer.showCamera = when (next) {
            HubMode.YOUTUBE -> ytShowCamera
            else -> true
        }

        if (next == HubMode.YOUTUBE && !ytLoaded) {
            ytLoaded = true
            runOnUiThread { ytWebView?.loadUrl(YOUTUBE_URL) }
        }
        if (next == HubMode.BALLS) ballsGame.reset()
        if (next == HubMode.BOW) bowGame.reset()
        if (next == HubMode.POP) popGame.reset()
    }

    private fun seekListener(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) onChange(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }

    override fun onHandsUpdated(hands: List<HandState>) {
        when (mode) {
            HubMode.MENU -> menuPanel.handleHandInput(hands, renderer.lastViewMatrix, renderer.projMatrix)
            HubMode.YOUTUBE -> youtubePanel.handleHandInput(hands, renderer.lastViewMatrix, renderer.projMatrix)
            HubMode.BALLS, HubMode.BOW, HubMode.POP -> hudPanel.handleHandInput(hands, renderer.lastViewMatrix, renderer.projMatrix)
        }
    }

    override fun onVrBack(): Boolean {
        return when (mode) {
            HubMode.YOUTUBE -> {
                if (hideYtCustomViewIfAny()) return true
                val wv = ytWebView
                if (wv != null && wv.canGoBack()) {
                    wv.goBack()
                    true
                } else {
                    enterMode(HubMode.MENU)
                    true
                }
            }
            HubMode.BALLS, HubMode.BOW, HubMode.POP -> {
                enterMode(HubMode.MENU)
                true
            }
            HubMode.MENU -> false
        }
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        ytWebView?.destroy()
        ytWebView = null
        menuPanel.release()
        youtubePanel.release()
        hudPanel.release()
        super.onDestroy()
    }

    private inner class HubRenderer(
        headTracker: HeadTracker,
        onCameraSurfaceReady: (SurfaceTexture) -> Unit
    ) : StereoRenderer(headTracker, onCameraSurfaceReady) {

        private var sphereMesh: Mesh? = null
        private var cubeMesh: Mesh? = null
        private var floorMesh: Mesh? = null
        private val floorModel = FloatArray(16)
        private var lastFrameMs = 0L

        override fun onGlReady() {
            menuPanel.initGl()
            youtubePanel.initGl()
            hudPanel.initGl()
            sphereMesh = Mesh.createSphere()
            cubeMesh = Mesh.createCube()
            floorMesh = Mesh.createQuad()
            lastFrameMs = SystemClock.uptimeMillis()
        }

        override fun drawScene(view: FloatArray, proj: FloatArray) {
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastFrameMs) / 1000f).coerceIn(0.001f, 0.05f)
            lastFrameMs = now

            val sm = sphereMesh
            val cm = cubeMesh
            val drawFn: (Mesh, FloatArray, Float, Float, Float) -> Unit = { mesh, model, r, g, b ->
                drawLitMesh(mesh, model, view, proj, r, g, b, 1f)
            }

            when (mode) {
                HubMode.MENU -> menuPanel.draw(oes3dProgram, view, proj, 0.96f)
                HubMode.YOUTUBE -> {
                    if (!showCamera) {
                        floorMesh?.let { mesh ->
                            Matrix.setIdentityM(floorModel, 0)
                            Matrix.translateM(floorModel, 0, 0f, -1.6f, -2.0f)
                            Matrix.rotateM(floorModel, 0, -90f, 1f, 0f, 0f)
                            Matrix.scaleM(floorModel, 0, 12f, 12f, 1f)
                            drawLitMesh(mesh, floorModel, view, proj, 0.08f, 0.09f, 0.13f, 1f)
                        }
                    }
                    youtubePanel.draw(oes3dProgram, view, proj, 0.98f)
                }
                HubMode.BALLS -> {
                    ballsGame.update(dt, latestHands, view, proj)
                    if (sm != null && cm != null) {
                        ballsGame.draw(sm, cm, view, proj, drawFn)
                    }
                    hudPanel.draw(oes3dProgram, view, proj, 0.92f)
                }
                HubMode.BOW -> {
                    bowGame.update(dt, latestHands, view, proj)
                    if (sm != null && cm != null) {
                        bowGame.draw(sm, cm, view, proj, drawFn)
                    }
                    hudPanel.draw(oes3dProgram, view, proj, 0.92f)
                }
                HubMode.POP -> {
                    popGame.update(dt, latestHands, view, proj)
                    if (sm != null) {
                        popGame.draw(sm, drawFn)
                    }
                    hudPanel.draw(oes3dProgram, view, proj, 0.92f)
                }
            }
        }

        override fun release() {
            sphereMesh?.release()
            sphereMesh = null
            cubeMesh?.release()
            cubeMesh = null
            floorMesh?.release()
            floorMesh = null
            super.release()
        }
    }
}
