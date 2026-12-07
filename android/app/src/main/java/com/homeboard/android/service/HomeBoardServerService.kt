package com.homeboard.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.homeboard.android.BuildConfig
import com.homeboard.android.MainActivity
import com.homeboard.android.data.AndroidSqliteHomeBoardRepository
import com.homeboard.android.network.NetworkAddressResolver
import com.homeboard.android.security.AndroidKeystoreSecretEncryptor
import com.homeboard.android.web.AndroidWebAssetProvider
import com.homeboard.server.HomeBoardServer
import com.homeboard.server.ServerConfig
import com.homeboard.server.data.BrowserDeviceRecord
import com.homeboard.server.service.GeneratedPairingCode
import com.homeboard.server.service.ServiceResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class HomeBoardServerService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: HomeBoardServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val port = intent.getIntExtra(EXTRA_PORT, ServerPreferences(this).getPort())
                startServerInternal(port)
            }
            ACTION_STOP -> {
                stopServerInternal()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startServerInternal(port: Int) {
        if (server?.isRunning == true) return

        _state.value = _state.value.copy(
            isTransitioning = true,
            port = port,
            lastError = null,
        )

        val lanUrls = NetworkAddressResolver.getLanUrls(port)
        val notification = buildNotification(port = port, lanUrls = lanUrls)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        serviceScope.launch {
            try {
                val config = ServerConfig(
                    host = ServerConfig.DEFAULT_HOST,
                    port = port,
                    appVersion = BuildConfig.VERSION_NAME,
                    deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                )
                val repository = AndroidSqliteHomeBoardRepository(applicationContext)
                val webAssets = AndroidWebAssetProvider(assets)
                val newServer = HomeBoardServer(
                    config = config,
                    repository = repository,
                    webAssetProvider = webAssets,
                    secretEncryptor = AndroidKeystoreSecretEncryptor(),
                )
                newServer.start()
                server = newServer
                activeServer = newServer

                val refreshedUrls = NetworkAddressResolver.getLanUrls(port)
                _state.value = ServerState(
                    isRunning = true,
                    isTransitioning = false,
                    host = config.host,
                    port = config.port,
                    startedAtEpochMs = newServer.startedAtEpochMs,
                    lanUrls = refreshedUrls,
                    lastError = null,
                )

                val manager = getSystemService(NotificationManager::class.java)
                manager.notify(NOTIFICATION_ID, buildNotification(port, refreshedUrls))
            } catch (e: Exception) {
                server = null
                _state.value = ServerState(
                    isRunning = false,
                    isTransitioning = false,
                    port = port,
                    lastError = e.message ?: "Failed to start server on port $port",
                )
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun stopServerInternal() {
        val current = server
        server = null
        activeServer = null
        val port = _state.value.port
        _state.value = _state.value.copy(isTransitioning = true)

        serviceScope.launch {
            runCatching { current?.stop() }
            _state.value = ServerState(
                isRunning = false,
                isTransitioning = false,
                port = port,
                lanUrls = emptyList(),
                lastError = null,
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        runCatching { server?.stop() }
        server = null
        activeServer = null
        _state.value = _state.value.copy(
            isRunning = false,
            isTransitioning = false,
            startedAtEpochMs = null,
        )
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "HomeBoard Server",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Persistent notification while the embedded HomeBoard server is running."
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(port: Int, lanUrls: List<String>): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, HomeBoardServerService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val contentText = if (lanUrls.isNotEmpty()) {
            "Listening on ${lanUrls.first()}"
        } else {
            "Listening on 0.0.0.0:$port"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("HomeBoard Server Running")
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openPendingIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                "Stop Server",
                stopPendingIntent,
            )
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "homeboard_server_channel"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_START = "com.homeboard.android.action.START_SERVER"
        private const val ACTION_STOP = "com.homeboard.android.action.STOP_SERVER"
        private const val EXTRA_PORT = "extra_port"

        private val _state = MutableStateFlow(ServerState())
        val state: StateFlow<ServerState> = _state.asStateFlow()

        @Volatile
        private var activeServer: HomeBoardServer? = null

        fun isInitialized(): Boolean = activeServer?.authService?.isInitialized() == true

        fun generatePairingCode(): ServiceResult<GeneratedPairingCode> {
            val srv = activeServer
                ?: return ServiceResult.Error(503, "SERVER_STOPPED", "Start the server first.")
            return srv.authService.generatePairingCode(createdByMemberId = null)
        }

        fun listPairedDevices(): List<BrowserDeviceRecord> {
            return activeServer?.authService?.listDevices().orEmpty()
        }

        fun revokeDevice(deviceId: String): ServiceResult<Unit> {
            val srv = activeServer
                ?: return ServiceResult.Error(503, "SERVER_STOPPED", "Start the server first.")
            return srv.authService.revokeDevice(context = null, deviceId = deviceId)
        }

        fun revokeAllSessions(): ServiceResult<Int> {
            val srv = activeServer
                ?: return ServiceResult.Error(503, "SERVER_STOPPED", "Start the server first.")
            return srv.authService.revokeAllSessions(context = null)
        }

        fun start(context: Context, port: Int) {
            val intent = Intent(context, HomeBoardServerService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PORT, port)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, HomeBoardServerService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
