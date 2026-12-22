package com.mrcardboard.hub

import android.app.Presentation
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.View
import android.widget.Button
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

class HubActivity : VrActivity() {

    private enum class HubMode { MENU, BALLS, BOW }

    @Volatile
    private var mode: HubMode = HubMode.MENU

    private lateinit var menuPanel: VrPanel
    private lateinit var hudPanel: VrPanel

    private var tvHudScore: TextView? = null
    private var tvHudTimer: TextView? = null

    private lateinit var ballsGame: BallsGame
    private lateinit var bowGame: BowGame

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

        menuPanel = VrPanel(
            context = this,
            pixelWidth = 1280,
            pixelHeight = 800,
            layoutResId = R.layout.hub_menu,
            onPresentationCreated = { pres -> setupMenuUi(pres) }
        ).apply {
            center = Vec3(0f, 0f, -1.8f)
            worldWidth = 1.9f
            visible = true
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

        pres.findViewById<Button>(R.id.btnBalls).setOnClickListener { enterMode(HubMode.BALLS) }
        pres.findViewById<Button>(R.id.btnBow).setOnClickListener { enterMode(HubMode.BOW) }
        pres.findViewById<Button>(R.id.btnRecenter).setOnClickListener { headTracker.recenter() }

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

    private fun setupHudUi(pres: Presentation) {
        tvHudScore = pres.findViewById(R.id.tvHudScore)
        tvHudTimer = pres.findViewById(R.id.tvHudTimer)

        pres.findViewById<Button>(R.id.btnHudMenu).setOnClickListener { enterMode(HubMode.MENU) }
        pres.findViewById<Button>(R.id.btnHudRestart).setOnClickListener {
            when (mode) {
                HubMode.BALLS -> ballsGame.reset()
                HubMode.BOW -> bowGame.reset()
                HubMode.MENU -> Unit
            }
        }
    }

    private fun enterMode(next: HubMode) {
        mode = next
        menuPanel.visible = (next == HubMode.MENU)
        hudPanel.visible = (next != HubMode.MENU)
        if (next == HubMode.BALLS) ballsGame.reset()
        if (next == HubMode.BOW) bowGame.reset()
    }

    private fun seekListener(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) onChange(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }

    override fun onHandsUpdated(hands: List<HandState>) {
        if (mode == HubMode.MENU) {
            menuPanel.handleHandInput(hands, renderer.lastViewMatrix, renderer.projMatrix)
        } else {
            hudPanel.handleHandInput(hands, renderer.lastViewMatrix, renderer.projMatrix)
        }
    }

    override fun onVrBack(): Boolean {
        if (mode != HubMode.MENU) {
            enterMode(HubMode.MENU)
            return true
        }
        return false
    }

    override fun onDestroy() {
        menuPanel.release()
        hudPanel.release()
        super.onDestroy()
    }

    private inner class HubRenderer(
        headTracker: HeadTracker,
        onCameraSurfaceReady: (SurfaceTexture) -> Unit
    ) : StereoRenderer(headTracker, onCameraSurfaceReady) {

        private var sphereMesh: Mesh? = null
        private var cubeMesh: Mesh? = null
        private var lastFrameMs = 0L

        override fun onGlReady() {
            menuPanel.initGl()
            hudPanel.initGl()
            sphereMesh = Mesh.createSphere()
            cubeMesh = Mesh.createCube()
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
            }
        }

        override fun release() {
            sphereMesh?.release()
            sphereMesh = null
            cubeMesh?.release()
            cubeMesh = null
            super.release()
        }
    }
}
