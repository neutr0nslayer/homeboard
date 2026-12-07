package com.homeboard.android.service

import com.homeboard.server.ServerConfig

data class ServerState(
    val isRunning: Boolean = false,
    val isTransitioning: Boolean = false,
    val host: String = ServerConfig.DEFAULT_HOST,
    val port: Int = ServerConfig.DEFAULT_PORT,
    val startedAtEpochMs: Long? = null,
    val lanUrls: List<String> = emptyList(),
    val lastError: String? = null,
)
