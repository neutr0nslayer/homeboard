package com.homeboard.server

import com.homeboard.server.data.HomeBoardRepository
import com.homeboard.server.data.InMemoryHomeBoardRepository
import com.homeboard.server.realtime.RealtimeHub
import com.homeboard.server.security.AesGcmSecretEncryptor
import com.homeboard.server.security.SecretEncryptor
import com.homeboard.server.service.AuthService
import com.homeboard.server.service.EventService
import com.homeboard.server.service.ExternalCalendarService
import com.homeboard.server.service.FamilyCalendarService
import com.homeboard.server.web.EmptyWebAssetProvider
import com.homeboard.server.web.WebAssetProvider
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class HomeBoardServer(
    val config: ServerConfig,
    val repository: HomeBoardRepository = InMemoryHomeBoardRepository(),
    val webAssetProvider: WebAssetProvider = EmptyWebAssetProvider,
    secretEncryptor: SecretEncryptor = AesGcmSecretEncryptor(),
) {
    val authService: AuthService = AuthService(repository)
    val familyCalendarService: FamilyCalendarService = FamilyCalendarService(repository, authService)
    val eventService: EventService = EventService(repository, familyCalendarService)
    val externalCalendarService: ExternalCalendarService = ExternalCalendarService(repository, secretEncryptor)
    val realtimeHub: RealtimeHub = RealtimeHub()

    @Volatile
    private var engine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    @Volatile
    private var syncScheduler: ScheduledExecutorService? = null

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
                    familyCalendarService = familyCalendarService,
                    eventService = eventService,
                    externalCalendarService = externalCalendarService,
                    realtimeHub = realtimeHub,
                    webAssetProvider = webAssetProvider,
                )
            }
            server.start(wait = false)
            startedAtEpochMs = startTime
            engine = server
            startSyncScheduler()
        }
    }

    private fun startSyncScheduler() {
        val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "homeboard-ical-sync").apply { isDaemon = true }
        }
        scheduler.scheduleWithFixedDelay(
            {
                runCatching {
                    val family = repository.getFamily() ?: return@runCatching
                    val now = System.currentTimeMillis()
                    for (feed in repository.listExternalCalendars(family.id)) {
                        val intervalMs = feed.syncIntervalMinutes * 60_000L
                        val last = feed.lastSyncAtEpochMs ?: 0L
                        if (now - last >= intervalMs) {
                            externalCalendarService.syncFeed(context = null, feedId = feed.id)
                        }
                    }
                }
            },
            1L,
            5L,
            TimeUnit.MINUTES,
        )
        syncScheduler = scheduler
    }

    fun stop(gracePeriodMillis: Long = 500L, timeoutMillis: Long = 2000L) {
        synchronized(this) {
            syncScheduler?.shutdownNow()
            syncScheduler = null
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
