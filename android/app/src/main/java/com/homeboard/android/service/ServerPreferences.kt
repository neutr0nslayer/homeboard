package com.homeboard.android.service

import android.content.Context
import com.homeboard.server.ServerConfig

class ServerPreferences(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getPort(): Int {
        val saved = prefs.getInt(KEY_PORT, ServerConfig.DEFAULT_PORT)
        return if (saved in ServerConfig.MIN_PORT..ServerConfig.MAX_PORT) {
            saved
        } else {
            ServerConfig.DEFAULT_PORT
        }
    }

    fun setPort(port: Int) {
        require(port in ServerConfig.MIN_PORT..ServerConfig.MAX_PORT) {
            "Port must be between ${ServerConfig.MIN_PORT} and ${ServerConfig.MAX_PORT}"
        }
        prefs.edit().putInt(KEY_PORT, port).apply()
    }

    fun getKeepScreenOn(): Boolean = prefs.getBoolean(KEY_KEEP_SCREEN_ON, false)

    fun setKeepScreenOn(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON, enabled).apply()
    }

    fun getStartOnBoot(): Boolean = prefs.getBoolean(KEY_START_ON_BOOT, false)

    fun setStartOnBoot(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_START_ON_BOOT, enabled).apply()
    }

    companion object {
        private const val PREFS_NAME = "homeboard_server_prefs"
        private const val KEY_PORT = "server_port"
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        private const val KEY_START_ON_BOOT = "start_on_boot"
    }
}
