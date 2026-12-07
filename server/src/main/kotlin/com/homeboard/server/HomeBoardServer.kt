package com.homeboard.server

import com.homeboard.server.data.HomeBoardRepository
import com.homeboard.server.data.InMemoryHomeBoardRepository
import com.homeboard.server.service.AuthService
import com.homeboard.server.web.EmptyWebAssetProvider
import com.homeboard.server.web.WebAssetProvider
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer

class HomeBoardServer(
    val config: ServerConfig,
    val repository: HomeBoardRepository = InMemoryHomeBoardRepository(),
    val webAssetProvider: WebAssetProvider = EmptyWebAssetProvider,
) {
    val authService: AuthService = AuthService(repository)

    @Volatile
    private var engine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    @Volatile
    var startedAtEpochMs: Long? = null
        private set

    val isRunning: Boolean
        get() = engine != null

    fun start() {
        synchronized(this) {
            if (engine != null) return
            val startTime = System.currentTimeMillis()
            val server = embeddedServer(
                factory = CIO,
                port = config.port,
                host = config.host,
            ) {
                homeBoardModule(
                    config = config,
                    startedAtEpochMs = startTime,
                    repository = repository,
                    authService = authService,
                    webAssetProvider = webAssetProvider,
                )
            }
            server.start(wait = false)
            startedAtEpochMs = startTime
            engine = server
        }
    }

    fun stop(gracePeriodMillis: Long = 500L, timeoutMillis: Long = 2000L) {
        synchronized(this) {
            val current = engine ?: return
            engine = null
            startedAtEpochMs = null
            current.stop(gracePeriodMillis, timeoutMillis)
        }
    }

    fun uptimeSeconds(): Long {
        val started = startedAtEpochMs ?: return 0L
        return ((System.currentTimeMillis() - started) / 1000L).coerceAtLeast(0L)
    }
}
