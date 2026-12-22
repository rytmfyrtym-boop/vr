package com.mrcardboard.core

import android.content.Context

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("mr_cardboard_prefs_v2", Context.MODE_PRIVATE)

    companion object {
        const val DEFAULT_K1 = 0.12f
        const val DEFAULT_K2 = 0.04f
        // S24 FE has a wide 6.7" screen (~77mm half-width); -0.16 shifts eyes inward to ~64mm IPD
        const val DEFAULT_IPD = -0.16f
        const val DEFAULT_SCREEN_WIDTH = 2.4f
    }

    var k1: Float
        get() = prefs.getFloat("k1", DEFAULT_K1)
        set(value) = prefs.edit().putFloat("k1", value).apply()

    var k2: Float
        get() = prefs.getFloat("k2", DEFAULT_K2)
        set(value) = prefs.edit().putFloat("k2", value).apply()

    var ipd: Float
        get() = prefs.getFloat("ipd", DEFAULT_IPD)
        set(value) = prefs.edit().putFloat("ipd", value).apply()

    var screenWidth: Float
        get() = prefs.getFloat("screen_width", DEFAULT_SCREEN_WIDTH)
        set(value) = prefs.edit().putFloat("screen_width", value).apply()

    fun resetLens() {
        k1 = DEFAULT_K1
        k2 = DEFAULT_K2
        ipd = DEFAULT_IPD
    }
}
