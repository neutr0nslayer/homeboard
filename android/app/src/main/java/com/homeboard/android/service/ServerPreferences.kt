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

    companion object {
        private const val PREFS_NAME = "homeboard_server_prefs"
        private const val KEY_PORT = "server_port"
    }
}
