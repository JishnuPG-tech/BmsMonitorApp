package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.bms.BmsConfig
import com.example.bms.BmsMonitorService
import com.example.bms.BmsMonitorState
import com.example.bms.BmsPrefs
import com.example.core.ui.components.TsCard
import com.example.core.ui.components.TsPrimaryButton
import com.example.core.ui.components.TsSecondaryButton
import com.example.core.ui.components.TsStatusPill
import com.example.core.ui.theme.TsSemanticColors
import com.example.core.ui.theme.TurboSendTheme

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
            TurboSendTheme {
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
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Text("🎬") },
                    label = { Text("Monitor") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Text("⚙️") },
                    label = { Text("Config") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Text("📜") },
                    label = { Text("Logs") },
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = "BMS Ticket Monitor",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "${config.movieName} • ${config.theatreKeywords}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))

            when (selectedTab) {
                0 -> MonitorTab(
                    config = config,
                    isRunning = uiState.isRunning,
                    isOpen = uiState.isOpen,
                    lastCheckedIst = uiState.lastCheckedIst,
                    lastStatus = uiState.lastStatus,
                    checkCount = uiState.checkCount,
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
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(config.bookingUrl()))
                        )
                    },
                )
                1 -> ConfigTab(
                    config = config,
                    onSave = { updated ->
                        config = updated
                        BmsPrefs.save(context, updated)
                        BmsMonitorState.addLog("Saved config: ${updated.eventCode} @ ${updated.theatreKeywords}")
                    },
                )
                2 -> LogsTab(logs = uiState.logs)
            }
        }
    }
}

@Composable
private fun MonitorTab(
    config: BmsConfig,
    isRunning: Boolean,
    isOpen: Boolean,
    lastCheckedIst: String,
    lastStatus: String,
    checkCount: Int,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCheckNow: () -> Unit,
    onOpenBms: () -> Unit,
) {
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TsCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Live Status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TsStatusPill(
                    text = if (isOpen) "OPEN" else if (isRunning) "ACTIVE" else "STOPPED",
                    color = if (isOpen) TsSemanticColors.Success else if (isRunning) TsSemanticColors.Info else TsSemanticColors.Warning,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text("Status: $lastStatus", style = MaterialTheme.typography.bodyMedium)
            Text("Last checked: $lastCheckedIst", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TsCard(modifier = Modifier.weight(1f)) {
                    Text("Checks", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(checkCount.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                TsCard(modifier = Modifier.weight(1f)) {
                    Text("Interval", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${config.intervalSec}s", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (isRunning) {
            TsSecondaryButton(
                text = "Stop Monitor",
                onClick = onStop,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            TsPrimaryButton(
                text = "Start Background Monitor",
                onClick = onStart,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        TsSecondaryButton(
            text = "Check Now",
            onClick = onCheckNow,
            modifier = Modifier.fillMaxWidth(),
        )

        TsPrimaryButton(
            text = "Open BookMyShow (Manual Checkout)",
            onClick = onOpenBms,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ConfigTab(
    config: BmsConfig,
    onSave: (BmsConfig) -> Unit,
) {
    var eventCode by remember { mutableStateOf(config.eventCode) }
    var movieName by remember { mutableStateOf(config.movieName) }
    var citySlug by remember { mutableStateOf(config.citySlug) }
    var regionCode by remember { mutableStateOf(config.regionCode) }
    var theatreKeywords by remember { mutableStateOf(config.theatreKeywords) }
    var intervalSec by remember { mutableStateOf(config.intervalSec.toString()) }
    var botToken by remember { mutableStateOf(config.botToken) }
    var chatId by remember { mutableStateOf(config.chatId) }
    var ntfyTopic by remember { mutableStateOf(config.ntfyTopic) }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(value = eventCode, onValueChange = { eventCode = it }, label = { Text("Event Code (e.g. ET00439706)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = movieName, onValueChange = { movieName = it }, label = { Text("Movie Name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = citySlug, onValueChange = { citySlug = it }, label = { Text("City Slug (e.g. palakkad)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = regionCode, onValueChange = { regionCode = it }, label = { Text("Region Code (e.g. PLKD)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = theatreKeywords, onValueChange = { theatreKeywords = it }, label = { Text("Theatre Keywords (comma-separated)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = intervalSec, onValueChange = { intervalSec = it }, label = { Text("Check Interval (seconds, min 30)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = botToken, onValueChange = { botToken = it }, label = { Text("Telegram Bot Token") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = chatId, onValueChange = { chatId = it }, label = { Text("Telegram Chat ID") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = ntfyTopic, onValueChange = { ntfyTopic = it }, label = { Text("ntfy Topic (optional)") }, modifier = Modifier.fillMaxWidth())

        TsPrimaryButton(
            text = "Save Configuration",
            onClick = {
                onSave(
                    BmsConfig(
                        eventCode = eventCode,
                        movieName = movieName,
                        citySlug = citySlug,
                        regionCode = regionCode,
                        theatreKeywords = theatreKeywords,
                        intervalSec = intervalSec.toIntOrNull() ?: 120,
                        botToken = botToken,
                        chatId = chatId,
                        ntfyTopic = ntfyTopic,
                    )
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LogsTab(logs: List<String>) {
    if (logs.isEmpty()) {
        TsCard {
            Text("No checks yet. Tap Start Background Monitor or Check Now.", style = MaterialTheme.typography.bodyMedium)
        }
    } else {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(logs) { line ->
                TsCard {
                    Text(line, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
