package com.example

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.bms.BmsConfig
import com.example.bms.BmsMonitorService
import com.example.bms.BmsMonitorState
import com.example.bms.BmsPrefs
import com.example.bms.MonitorHealth

private val BgColor = Color(0xFF0E1013)
private val SurfaceColor = Color(0xFF181B20)
private val PrimaryRed = Color(0xFFE5484D)
private val FoundGreen = Color(0xFF30A46C)
private val WatchingAmber = Color(0xFFF5A524)
private val TextPrimary = Color(0xFFF2F3F5)
private val TextMuted = Color(0xFF9BA1A9)

private val BmsDarkColors = darkColorScheme(
    primary = PrimaryRed,
    background = BgColor,
    surface = SurfaceColor,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    onSurfaceVariant = TextMuted,
)

class MainActivity : ComponentActivity() {
    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        setContent {
            MaterialTheme(colorScheme = BmsDarkColors) {
                BmsMonitorAppScreen()
            }
        }
    }
}

@Composable
fun BmsMonitorAppScreen() {
    val context = LocalContext.current
    val uiState by BmsMonitorState.state.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }
    var config by remember { mutableStateOf(BmsPrefs.load(context)) }

    Scaffold(
        containerColor = BgColor,
        bottomBar = {
            NavigationBar(containerColor = SurfaceColor) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                    label = { Text("Home") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                    label = { Text("Settings") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.List, contentDescription = "Activity") },
                    label = { Text("Activity") },
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 16.dp)
        ) {
            when (selectedTab) {
                0 -> HomeTab(
                    config = config,
                    health = uiState.health,
                    lastStatus = uiState.lastStatus,
                    lastCheckedIst = uiState.lastCheckedIst,
                    checkCount = uiState.checkCount,
                    foundShows = uiState.foundShows,
                    onStart = {
                        val i = Intent(context, BmsMonitorService::class.java).apply {
                            action = BmsMonitorService.ACTION_START
                        }
                        ContextCompat.startForegroundService(context, i)
                    },
                    onStop = {
                        val i = Intent(context, BmsMonitorService::class.java).apply {
                            action = BmsMonitorService.ACTION_STOP
                        }
                        context.startService(i)
                    },
                    onCheckNow = {
                        val i = Intent(context, BmsMonitorService::class.java).apply {
                            action = BmsMonitorService.ACTION_CHECK_NOW
                        }
                        ContextCompat.startForegroundService(context, i)
                    },
                    onOpenBms = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(config.bookingUrl())))
                    },
                )
                1 -> SettingsTab(
                    config = config,
                    onSave = { updated ->
                        config = updated
                        BmsPrefs.save(context, updated)
                        BmsMonitorState.addLog("Saved settings: ${updated.eventCode} @ ${updated.theatreKeywords}")
                    },
                    onTestAlert = {
                        val i = Intent(context, BmsMonitorService::class.java).apply {
                            action = BmsMonitorService.ACTION_TEST_ALERT
                        }
                        ContextCompat.startForegroundService(context, i)
                    },
                )
                2 -> ActivityTab(
                    logs = uiState.logs,
                    onCopy = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("BMS Logs", uiState.logs.joinToString("\n")))
                    },
                )
            }
        }
    }
}

@Composable
private fun HomeTab(
    config: BmsConfig,
    health: MonitorHealth,
    lastStatus: String,
    lastCheckedIst: String,
    checkCount: Int,
    foundShows: List<String>,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCheckNow: () -> Unit,
    onOpenBms: () -> Unit,
) {
    val stateColor = when (health) {
        MonitorHealth.FOUND -> FoundGreen
        MonitorHealth.WATCHING -> WatchingAmber
        MonitorHealth.FAILING -> PrimaryRed
        MonitorHealth.STOPPED -> TextMuted
    }
    val stateLabel = when (health) {
        MonitorHealth.FOUND -> "FOUND"
        MonitorHealth.WATCHING -> "WATCHING"
        MonitorHealth.FAILING -> "FAILING"
        MonitorHealth.STOPPED -> "STOPPED"
    }
    val isRunning = health == MonitorHealth.WATCHING || health == MonitorHealth.FOUND || health == MonitorHealth.FAILING

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column {
            Text(config.movieName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = TextPrimary)
            Text(config.theatreKeywords, style = MaterialTheme.typography.bodyMedium, color = TextMuted)
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceColor),
            border = BorderStroke(1.dp, stateColor.copy(alpha = 0.5f)),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stateLabel, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = stateColor)
                Text(lastStatus, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Text("Last checked: $lastCheckedIst", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                Text("Checks: $checkCount • Interval: ${config.intervalSec}s", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
        }

        if (foundShows.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = FoundGreen.copy(alpha = 0.15f)),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Available Shows", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = FoundGreen)
                    foundShows.forEach { show ->
                        Text("• $show", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    }
                }
            }
        }

        Button(
            onClick = if (isRunning) onStop else onStart,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = if (isRunning) SurfaceColor else PrimaryRed),
        ) {
            Icon(if (isRunning) Icons.Default.Close else Icons.Default.PlayArrow, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text(if (isRunning) "Stop watching" else "Start watching", fontWeight = FontWeight.Bold)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = onCheckNow,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("Check now")
            }
            OutlinedButton(
                onClick = onOpenBms,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text("Open BMS")
            }
        }
    }
}

@Composable
private fun SettingsTab(
    config: BmsConfig,
    onSave: (BmsConfig) -> Unit,
    onTestAlert: () -> Unit,
) {
    var eventCode by remember { mutableStateOf(config.eventCode) }
    var movieName by remember { mutableStateOf(config.movieName) }
    var movieSlug by remember { mutableStateOf(config.movieSlug) }
    var citySlug by remember { mutableStateOf(config.citySlug) }
    var regionCode by remember { mutableStateOf(config.regionCode) }
    var theatreKeywords by remember { mutableStateOf(config.theatreKeywords) }
    var intervalSec by remember { mutableStateOf(config.intervalSec.toString()) }
    var botToken by remember { mutableStateOf(config.botToken) }
    var chatId by remember { mutableStateOf(config.chatId) }
    var ntfyTopic by remember { mutableStateOf(config.ntfyTopic) }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = TextPrimary)

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = SurfaceColor)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Movie & Theatre", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = TextPrimary)
                OutlinedTextField(value = eventCode, onValueChange = { eventCode = it }, label = { Text("Event Code") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = movieName, onValueChange = { movieName = it }, label = { Text("Movie Name") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = movieSlug, onValueChange = { movieSlug = it }, label = { Text("Movie URL Slug") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = citySlug, onValueChange = { citySlug = it }, label = { Text("City Slug") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = regionCode, onValueChange = { regionCode = it }, label = { Text("Region Code") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = theatreKeywords, onValueChange = { theatreKeywords = it }, label = { Text("Theatre Keywords") }, modifier = Modifier.fillMaxWidth())
            }
        }

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = SurfaceColor)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Check Frequency & Alerts", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = TextPrimary)
                OutlinedTextField(value = intervalSec, onValueChange = { intervalSec = it }, label = { Text("Interval (seconds, min 30)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = botToken,
                    onValueChange = { botToken = it },
                    label = { Text("Telegram Bot Token") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(value = chatId, onValueChange = { chatId = it }, label = { Text("Telegram Chat ID") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = ntfyTopic, onValueChange = { ntfyTopic = it }, label = { Text("ntfy Topic (optional)") }, modifier = Modifier.fillMaxWidth())
            }
        }

        Button(
            onClick = {
                onSave(
                    BmsConfig(
                        eventCode = eventCode,
                        movieName = movieName,
                        movieSlug = movieSlug,
                        citySlug = citySlug,
                        regionCode = regionCode,
                        theatreKeywords = theatreKeywords,
                        intervalSec = intervalSec.toIntOrNull() ?: 90,
                        botToken = botToken,
                        chatId = chatId,
                        ntfyTopic = ntfyTopic,
                    )
                )
            },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Text("Save Settings", fontWeight = FontWeight.Bold)
        }

        OutlinedButton(
            onClick = onTestAlert,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text("Send Test Alert")
        }
    }
}

@Composable
private fun ActivityTab(logs: List<String>, onCopy: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Activity", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = TextPrimary)
            OutlinedButton(onClick = onCopy, shape = RoundedCornerShape(12.dp)) {
                Text("Copy logs")
            }
        }

        if (logs.isEmpty()) {
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = SurfaceColor), modifier = Modifier.fillMaxWidth()) {
                Text("No checks yet.", modifier = Modifier.padding(16.dp), color = TextMuted)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(logs) { line ->
                    val isErr = line.contains("ERROR") || line.contains("error")
                    val isFound = line.contains("Shows are open")
                    Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = SurfaceColor), modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                imageVector = if (isErr) Icons.Default.Warning else Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = if (isErr) PrimaryRed else if (isFound) FoundGreen else TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(line, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                        }
                    }
                }
            }
        }
    }
}
