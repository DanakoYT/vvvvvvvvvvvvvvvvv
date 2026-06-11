package com.example

import android.content.Context
import android.content.SharedPreferences

class PrefsManager(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("gaming_fps_prefs", Context.MODE_PRIVATE)

    companion object {
        const val KEY_SHOW_FPS = "key_show_fps"
        const val KEY_SHOW_RAM = "key_show_ram"
        const val KEY_SHOW_TEMP = "key_show_temp"
        const val KEY_OVERLAY_COLOR = "key_overlay_color" // "VIOLET", "CYAN", "GREEN", "RED", "ORANGE"
        const val KEY_OVERLAY_SIZE = "key_overlay_size"   // "SMALL", "MEDIUM", "LARGE"
        const val KEY_UPDATE_RATE = "key_update_rate"     // "FAST", "MEDIUM", "SLOW"
        const val KEY_TRANSPARENCY = "key_transparency"   // float 0.1 to 1.0
        const val KEY_IS_RUNNING = "key_is_running"
    }

    var showFps: Boolean
        get() = prefs.getBoolean(KEY_SHOW_FPS, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_FPS, value).apply()

    var showRam: Boolean
        get() = prefs.getBoolean(KEY_SHOW_RAM, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_RAM, value).apply()

    var showTemp: Boolean
        get() = prefs.getBoolean(KEY_SHOW_TEMP, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_TEMP, value).apply()

    var overlayColor: String
        get() = prefs.getString(KEY_OVERLAY_COLOR, "CYAN") ?: "CYAN"
        set(value) = prefs.edit().putString(KEY_OVERLAY_COLOR, value).apply()

    var overlaySize: String
        get() = prefs.getString(KEY_OVERLAY_SIZE, "MEDIUM") ?: "MEDIUM"
        set(value) = prefs.edit().putString(KEY_OVERLAY_SIZE, value).apply()

    var updateRate: String
        get() = prefs.getString(KEY_UPDATE_RATE, "MEDIUM") ?: "MEDIUM"
        set(value) = prefs.edit().putString(KEY_UPDATE_RATE, value).apply()

    var transparency: Float
        get() = prefs.getFloat(KEY_TRANSPARENCY, 0.9f)
        set(value) = prefs.edit().putFloat(KEY_TRANSPARENCY, value).apply()

    var isRunning: Boolean
        get() = prefs.getBoolean(KEY_IS_RUNNING, false)
        set(value) = prefs.edit().putBoolean(KEY_IS_RUNNING, value).apply()
}
