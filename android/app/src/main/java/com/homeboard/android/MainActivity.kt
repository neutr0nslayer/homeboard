package com.homeboard.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.homeboard.android.service.HomeBoardServerService
import com.homeboard.android.service.ServerPreferences
import com.homeboard.android.service.ServerState
import com.homeboard.android.ui.QrCodeGenerator
import com.homeboard.android.ui.WallDashboardActivity
import com.homeboard.server.ServerConfig
import com.homeboard.server.data.BrowserDeviceRecord
import com.homeboard.server.service.GeneratedPairingCode
import com.homeboard.server.service.ServiceResult
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private lateinit var preferences: ServerPreferences
    private var pendingStartPort: Int? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ ->
        val port = pendingStartPort
        pendingStartPort = null
        if (port != null) {
            HomeBoardServerService.start(this, port)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferences = ServerPreferences(this)
        applyKeepScreenOn(preferences.getKeepScreenOn())

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF38BDF8),
                    background = Color(0xFF0F172A),
                    surface = Color(0xFF1E293B),
                ),
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    val state by HomeBoardServerService.state.collectAsState()
                    HomeBoardHostScreen(
                        state = state,
                        initialPort = preferences.getPort(),
                        initialKeepScreenOn = preferences.getKeepScreenOn(),
                        initialStartOnBoot = preferences.getStartOnBoot(),
                        onKeepScreenOnChanged = { enabled ->
                            preferences.setKeepScreenOn(enabled)
                            applyKeepScreenOn(enabled)
                        },
                        onStartOnBootChanged = { enabled ->
                            preferences.setStartOnBoot(enabled)
                        },
                        onStartServer = { port ->
                            preferences.setPort(port)
                            requestNotificationAndStart(port)
                        },
                        onStopServer = {
                            HomeBoardServerService.stop(this)
                        },
                        onOpenDashboard = {
                            startActivity(Intent(this, WallDashboardActivity::class.java))
                        },
                    )
                }
            }
        }
    }

    private fun applyKeepScreenOn(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun requestNotificationAndStart(port: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingStartPort = port
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        HomeBoardServerService.start(this, port)
    }
}

@Composable
private fun HomeBoardHostScreen(
    state: ServerState,
    initialPort: Int,
    initialKeepScreenOn: Boolean,
    initialStartOnBoot: Boolean,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onStartOnBootChanged: (Boolean) -> Unit,
    onStartServer: (Int) -> Unit,
    onStopServer: () -> Unit,
    onOpenDashboard: () -> Unit,
) {
    var portInput by remember { mutableStateOf(initialPort.toString()) }
    var portError by remember { mutableStateOf<String?>(null) }
    var uptimeSeconds by remember { mutableLongStateOf(0L) }
    var keepScreenOn by remember { mutableStateOf(initialKeepScreenOn) }
    var startOnBoot by remember { mutableStateOf(initialStartOnBoot) }

    LaunchedEffect(state.isRunning, state.startedAtEpochMs) {
        while (state.isRunning && state.startedAtEpochMs != null) {
            uptimeSeconds = ((System.currentTimeMillis() - state.startedAtEpochMs) / 1000L)
                .coerceAtLeast(0L)
            delay(1000L)
        }
        if (!state.isRunning) {
            uptimeSeconds = 0L
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "HomeBoard Host",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text(
                    text = "Self-hosted family calendar & dashboard server",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF94A3B8),
                )
            }
            StatusBadge(isRunning = state.isRunning, isTransitioning = state.isTransitioning)
        }

        // Server Controls Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "Embedded HTTP Server",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { value ->
                            portInput = value.filter { it.isDigit() }
                            portError = null
                        },
                        label = { Text("HTTP Port (1024–65535)") },
                        enabled = !state.isRunning && !state.isTransitioning,
                        singleLine = true,
                        isError = portError != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(220.dp),
                    )

                    Button(
                        onClick = {
                            if (state.isRunning) {
                                onStopServer()
                            } else {
                                val parsed = portInput.toIntOrNull()
                                if (parsed == null || parsed !in ServerConfig.MIN_PORT..ServerConfig.MAX_PORT) {
                                    portError = "Enter a port between ${ServerConfig.MIN_PORT} and ${ServerConfig.MAX_PORT}"
                                } else {
                                    portError = null
                                    onStartServer(parsed)
                                }
                            }
                        },
                        enabled = !state.isTransitioning,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isRunning) Color(0xFFEF4444) else Color(0xFF0284C7),
                        ),
                        modifier = Modifier.height(56.dp),
                    ) {
                        Text(
                            text = when {
                                state.isTransitioning -> "Working..."
                                state.isRunning -> "Stop Server"
                                else -> "Start Server"
                            },
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    if (state.isRunning) {
                        OutlinedButton(
                            onClick = onOpenDashboard,
                            modifier = Modifier.height(56.dp),
                        ) {
                            Text(
                                text = "Open Wall Dashboard",
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF38BDF8),
                            )
                        }
                    }
                }

                if (portError != null) {
                    Text(
                        text = portError!!,
                        color = Color(0xFFF87171),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (state.lastError != null) {
                    Text(
                        text = "Error: ${state.lastError}",
                        color = Color(0xFFF87171),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        // Network & Status Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Network & Status",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )

                Text(
                    text = "Bind address: ${state.host}:${state.port}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFFCBD5E1),
                )

                Text(
                    text = "Uptime: ${formatUptime(uptimeSeconds)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFCBD5E1),
                )

                if (state.isRunning) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "LAN URLs (open from another device on the same Wi-Fi):",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                    )
                    if (state.lanUrls.isEmpty()) {
                        Text(
                            text = "No LAN IPv4 address detected. Connect this device to Wi-Fi or Ethernet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFFBBF24),
                        )
                    } else {
                        state.lanUrls.forEach { url ->
                            Text(
                                text = "• $url  (health: $url/api/v1/health)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF38BDF8),
                            )
                        }
                    }
                } else {
                    Text(
                        text = "Server is stopped. Start the server to bind to the LAN.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF94A3B8),
                    )
                }
            }
        }

        // Pairing & Devices Card (when server is running)
        if (state.isRunning) {
            PairingAndDevicesCard(lanUrls = state.lanUrls)
        }

        // Host & Display Settings Card (Milestone 7)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Host & Wall Display Settings",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Keep Screen On",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                        )
                        Text(
                            text = "Prevent the display from sleeping while HomeBoard is open.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF94A3B8),
                        )
                    }
                    Switch(
                        checked = keepScreenOn,
                        onCheckedChange = { enabled ->
                            keepScreenOn = enabled
                            onKeepScreenOnChanged(enabled)
                        },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Start Server on Boot",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                        )
                        Text(
                            text = "Attempt to start the embedded server automatically after reboot. " +
                                "Some Android TV and OEM battery savers require disabling battery optimization for HomeBoard.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF94A3B8),
                        )
                    }
                    Switch(
                        checked = startOnBoot,
                        onCheckedChange = { enabled ->
                            startOnBoot = enabled
                            onStartOnBootChanged(enabled)
                        },
                    )
                }
            }
        }

        // Security Notice
        Text(
            text = "Security note: Plain HTTP is intended for a trusted local network (LAN) only. " +
                "For remote access, route through your own VPN or HTTPS reverse proxy.",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF94A3B8),
        )
    }
}

@Composable
private fun StatusBadge(isRunning: Boolean, isTransitioning: Boolean) {
    val dotColor = when {
        isTransitioning -> Color(0xFFFBBF24)
        isRunning -> Color(0xFF22C55E)
        else -> Color(0xFF64748B)
    }
    val label = when {
        isTransitioning -> "Transitioning"
        isRunning -> "Running"
        else -> "Stopped"
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xFF0F172A))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
        )
    }
}

private fun formatUptime(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return "%02d:%02d:%02d".format(hours, minutes, secs)
}

@Composable
private fun PairingAndDevicesCard(lanUrls: List<String>) {
    var activeCode by remember { mutableStateOf<GeneratedPairingCode?>(null) }
    var remainingSeconds by remember { mutableLongStateOf(0L) }
    var pairingMessage by remember { mutableStateOf<String?>(null) }
    var devices by remember { mutableStateOf<List<BrowserDeviceRecord>>(emptyList()) }
    var initialized by remember { mutableStateOf(HomeBoardServerService.isInitialized()) }

    val primaryPairUrl = remember(lanUrls) {
        lanUrls.firstOrNull()?.let { "$it/pair" }
    }
    val qrBitmap = remember(primaryPairUrl) {
        primaryPairUrl?.let { QrCodeGenerator.generate(it, sizePx = 320) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            initialized = HomeBoardServerService.isInitialized()
            devices = HomeBoardServerService.listPairedDevices()
            val code = activeCode
            if (code != null) {
                val left = ((code.expiresAtEpochMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
                remainingSeconds = left
                if (left == 0L) {
                    activeCode = null
                }
            }
            delay(1000L)
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "Pairing & Connected Browsers",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )

            if (!initialized) {
                Text(
                    text = "First-run setup has not been completed yet. Open one of the LAN URLs above in a browser to create your Family and Owner account.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFFBBF24),
                )
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            when (val res = HomeBoardServerService.generatePairingCode()) {
                                is ServiceResult.Ok -> {
                                    activeCode = res.value
                                    remainingSeconds = res.value.expiresInSeconds
                                    pairingMessage = null
                                }
                                is ServiceResult.Error -> {
                                    pairingMessage = res.message
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                    ) {
                        Text("Generate 6-Digit Pairing Code")
                    }

                    OutlinedButton(
                        onClick = {
                            when (val res = HomeBoardServerService.revokeAllSessions()) {
                                is ServiceResult.Ok -> {
                                    devices = HomeBoardServerService.listPairedDevices()
                                    pairingMessage = "Revoked ${res.value} active session(s)."
                                }
                                is ServiceResult.Error -> {
                                    pairingMessage = res.message
                                }
                            }
                        },
                    ) {
                        Text("Revoke All Sessions", color = Color(0xFFF87171))
                    }
                }

                if (activeCode != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = activeCode!!.code,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF38BDF8),
                            )
                            Text(
                                text = "Single-use · Expires in ${remainingSeconds}s",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF94A3B8),
                            )
                            if (primaryPairUrl != null) {
                                Text(
                                    text = "Scan QR or visit: $primaryPairUrl",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFFCBD5E1),
                                )
                            }
                        }

                        if (qrBitmap != null) {
                            Image(
                                bitmap = qrBitmap,
                                contentDescription = "QR code for pairing URL",
                                modifier = Modifier
                                    .size(140.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White)
                                    .padding(6.dp),
                            )
                        }
                    }
                }

                if (pairingMessage != null) {
                    Text(
                        text = pairingMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF38BDF8),
                    )
                }

                Text(
                    text = "Paired Devices (${devices.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )

                if (devices.isEmpty()) {
                    Text(
                        text = "No active paired browser devices.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8),
                    )
                } else {
                    devices.forEach { device ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF0F172A))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    text = device.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White,
                                )
                                Text(
                                    text = "ID: ${device.id.take(8)}…",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFF94A3B8),
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    HomeBoardServerService.revokeDevice(device.id)
                                    devices = HomeBoardServerService.listPairedDevices()
                                },
                            ) {
                                Text("Revoke", color = Color(0xFFF87171))
                            }
                        }
                    }
                }
            }
        }
    }
}
