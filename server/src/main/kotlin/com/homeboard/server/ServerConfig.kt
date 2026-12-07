package com.homeboard.server

data class ServerConfig(
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT,
    val appVersion: String = "0.1.0",
    val deviceName: String = "HomeBoard Host",
) {
    init {
        require(port in MIN_PORT..MAX_PORT) {
            "Port must be between $MIN_PORT and $MAX_PORT (got $port)"
        }
        require(host.isNotBlank()) { "Host must not be blank" }
    }

    companion object {
        const val DEFAULT_HOST = "0.0.0.0"
        const val DEFAULT_PORT = 8080
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
    }
}
