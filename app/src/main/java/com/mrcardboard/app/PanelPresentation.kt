package com.mrcardboard.app

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale

class PanelPresentationManager(
    private val context: Context,
    private val renderer: MrRenderer
) {
    companion object {
        private const val PREFS_NAME = "mr_cardboard_prefs"
        private const val KEY_K1 = "k1"
        private const val KEY_K2 = "k2"
        private const val KEY_IPD = "ipd"
        private const val KEY_PANEL_SCALE = "panel_scale"
        private const val YOUTUBE_URL = "https://m.youtube.com"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private var virtualSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: MrPanelPresentation? = null

    init {
        loadSettings()
    }

    private fun loadSettings() {
        renderer.k1 = prefs.getFloat(KEY_K1, 0.22f)
        renderer.k2 = prefs.getFloat(KEY_K2, 0.10f)
        renderer.ipdOffset = prefs.getFloat(KEY_IPD, 0.0f)
        renderer.panelScale = prefs.getFloat(KEY_PANEL_SCALE, 0.78f)
    }

    private fun saveSettings() {
        prefs.edit()
            .putFloat(KEY_K1, renderer.k1)
            .putFloat(KEY_K2, renderer.k2)
            .putFloat(KEY_IPD, renderer.ipdOffset)
            .putFloat(KEY_PANEL_SCALE, renderer.panelScale)
            .apply()
    }

    fun attachSurface(surfaceTexture: SurfaceTexture) {
        mainHandler.post {
            releaseInternal()
            val surface = Surface(surfaceTexture)
            virtualSurface = surface

            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val vd = dm.createVirtualDisplay(
                "mr-panel",
                MrRenderer.PANEL_WIDTH,
                MrRenderer.PANEL_HEIGHT,
                240,
                surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            )
            virtualDisplay = vd

            val pres = MrPanelPresentation(context, vd.display)
            presentation = pres
            pres.show()
        }
    }

    fun dispatchTouch(event: MotionEvent) {
        mainHandler.post {
            presentation?.window?.decorView?.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    fun handleBack(): Boolean {
        return presentation?.handleBack() ?: false
    }

    fun release() {
        mainHandler.post { releaseInternal() }
    }

    private fun releaseInternal() {
        presentation?.dismiss()
        presentation = null
        virtualDisplay?.release()
        virtualDisplay = null
        virtualSurface?.release()
        virtualSurface = null
    }

    private inner class MrPanelPresentation(
        outerContext: Context,
        display: Display
    ) : Presentation(outerContext, display) {

        private lateinit var homeContainer: View
        private lateinit var settingsContainer: View
        private lateinit var webView: WebView
        private lateinit var tvTitle: TextView
        private var youtubeLoaded = false

        @SuppressLint("SetJavaScriptEnabled")
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            setContentView(R.layout.panel_layout)

            homeContainer = findViewById(R.id.homeContainer)
            settingsContainer = findViewById(R.id.settingsContainer)
            webView = findViewById(R.id.webView)
            tvTitle = findViewById(R.id.tvTitle)

            val btnBack = findViewById<Button>(R.id.btnBack)
            val btnHome = findViewById<Button>(R.id.btnHome)
            val btnYouTube = findViewById<Button>(R.id.btnYouTube)
            val btnSettings = findViewById<Button>(R.id.btnSettings)

            webView.settings.apply {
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
            webView.webViewClient = WebViewClient()
            webView.webChromeClient = WebChromeClient()

            btnBack.setOnClickListener { handleBack() }
            btnHome.setOnClickListener { showHome() }
            btnYouTube.setOnClickListener { showYouTube() }
            btnSettings.setOnClickListener { showSettings() }

            setupSettingsControls()
            showHome()
        }

        private fun setupSettingsControls() {
            val tvK1 = findViewById<TextView>(R.id.tvK1)
            val seekK1 = findViewById<SeekBar>(R.id.seekK1)
            val tvK2 = findViewById<TextView>(R.id.tvK2)
            val seekK2 = findViewById<SeekBar>(R.id.seekK2)
            val tvIpd = findViewById<TextView>(R.id.tvIpd)
            val seekIpd = findViewById<SeekBar>(R.id.seekIpd)
            val tvPanelScale = findViewById<TextView>(R.id.tvPanelScale)
            val seekPanelScale = findViewById<SeekBar>(R.id.seekPanelScale)
            val btnReset = findViewById<Button>(R.id.btnResetSettings)

            fun syncUi() {
                seekK1.progress = ((renderer.k1 / 0.60f) * 100f).toInt().coerceIn(0, 100)
                tvK1.text = String.format(Locale.US, "Дисторсия K1: %.2f", renderer.k1)

                seekK2.progress = ((renderer.k2 / 0.50f) * 100f).toInt().coerceIn(0, 100)
                tvK2.text = String.format(Locale.US, "Дисторсия K2: %.2f", renderer.k2)

                seekIpd.progress = (((renderer.ipdOffset + 0.25f) / 0.50f) * 100f).toInt().coerceIn(0, 100)
                tvIpd.text = String.format(Locale.US, "Смещение IPD: %.2f", renderer.ipdOffset)

                seekPanelScale.progress = (((renderer.panelScale - 0.45f) / 0.50f) * 100f).toInt().coerceIn(0, 100)
                tvPanelScale.text = String.format(Locale.US, "Размер панели: %.2f", renderer.panelScale)
            }

            syncUi()

            seekK1.setOnSeekBarChangeListener(simpleSeekListener { p ->
                renderer.k1 = (p / 100f) * 0.60f
                tvK1.text = String.format(Locale.US, "Дисторсия K1: %.2f", renderer.k1)
                saveSettings()
            })

            seekK2.setOnSeekBarChangeListener(simpleSeekListener { p ->
                renderer.k2 = (p / 100f) * 0.50f
                tvK2.text = String.format(Locale.US, "Дисторсия K2: %.2f", renderer.k2)
                saveSettings()
            })

            seekIpd.setOnSeekBarChangeListener(simpleSeekListener { p ->
                renderer.ipdOffset = (p / 100f) * 0.50f - 0.25f
                tvIpd.text = String.format(Locale.US, "Смещение IPD: %.2f", renderer.ipdOffset)
                saveSettings()
            })

            seekPanelScale.setOnSeekBarChangeListener(simpleSeekListener { p ->
                renderer.panelScale = 0.45f + (p / 100f) * 0.50f
                tvPanelScale.text = String.format(Locale.US, "Размер панели: %.2f", renderer.panelScale)
                saveSettings()
            })

            btnReset.setOnClickListener {
                renderer.k1 = 0.22f
                renderer.k2 = 0.10f
                renderer.ipdOffset = 0.0f
                renderer.panelScale = 0.78f
                saveSettings()
                syncUi()
            }
        }

        private fun simpleSeekListener(onChange: (Int) -> Unit): SeekBar.OnSeekBarChangeListener {
            return object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) onChange(progress)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            }
        }

        fun showHome() {
            homeContainer.visibility = View.VISIBLE
            webView.visibility = View.GONE
            settingsContainer.visibility = View.GONE
            tvTitle.text = "MR Cardboard"
        }

        fun showYouTube() {
            homeContainer.visibility = View.GONE
            settingsContainer.visibility = View.GONE
            webView.visibility = View.VISIBLE
            tvTitle.text = "YouTube"
            if (!youtubeLoaded) {
                youtubeLoaded = true
                webView.loadUrl(YOUTUBE_URL)
            }
        }

        fun showSettings() {
            homeContainer.visibility = View.GONE
            webView.visibility = View.GONE
            settingsContainer.visibility = View.VISIBLE
            tvTitle.text = "Настройки линз и панели"
        }

        fun handleBack(): Boolean {
            if (webView.visibility == View.VISIBLE) {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    showHome()
                }
                return true
            }
            if (settingsContainer.visibility == View.VISIBLE) {
                showHome()
                return true
            }
            return false
        }

        override fun dismiss() {
            webView.destroy()
            super.dismiss()
        }
    }
}
