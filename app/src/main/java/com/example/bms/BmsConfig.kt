package com.example.bms

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class BmsConfig(
    val eventCode: String = "ET00439706",
    val movieName: String = "Avengers: Doomsday",
    val citySlug: String = "palakkad",
    val regionCode: String = "PLKD",
    val theatreKeywords: String = "dreamvue, kadambazhipuram",
    val intervalSec: Int = 120,
    val botToken: String = "8813790386:AAGeDVV6TIjvUkV-lY7luPxkgMR8STzurH4",
    val chatId: String = "1769298522",
    val ntfyTopic: String = "",
) {
    fun bookingUrl(): String =
        "https://in.bookmyshow.com/movies/$citySlug/avengers-doomsday/$eventCode"

    fun keywordsList(): List<String> =
        theatreKeywords.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
}

object BmsPrefs {
    private const val PREFS = "bms_monitor_prefs"

    fun load(context: Context): BmsConfig {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return BmsConfig(
            eventCode = p.getString("eventCode", "ET00439706") ?: "ET00439706",
            movieName = p.getString("movieName", "Avengers: Doomsday") ?: "Avengers: Doomsday",
            citySlug = p.getString("citySlug", "palakkad") ?: "palakkad",
            regionCode = p.getString("regionCode", "PLKD") ?: "PLKD",
            theatreKeywords = p.getString("theatreKeywords", "dreamvue, kadambazhipuram") ?: "dreamvue, kadambazhipuram",
            intervalSec = p.getInt("intervalSec", 120).coerceAtLeast(30),
            botToken = p.getString("botToken", "8813790386:AAGeDVV6TIjvUkV-lY7luPxkgMR8STzurH4") ?: "",
            chatId = p.getString("chatId", "1769298522") ?: "",
            ntfyTopic = p.getString("ntfyTopic", "") ?: "",
        )
    }

    fun save(context: Context, cfg: BmsConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("eventCode", cfg.eventCode.trim())
            .putString("movieName", cfg.movieName.trim())
            .putString("citySlug", cfg.citySlug.trim().lowercase())
            .putString("regionCode", cfg.regionCode.trim().uppercase())
            .putString("theatreKeywords", cfg.theatreKeywords.trim())
            .putInt("intervalSec", cfg.intervalSec.coerceAtLeast(30))
            .putString("botToken", cfg.botToken.trim())
            .putString("chatId", cfg.chatId.trim())
            .putString("ntfyTopic", cfg.ntfyTopic.trim())
            .apply()
    }
}

data class MonitorUiState(
    val isRunning: Boolean = false,
    val isOpen: Boolean = false,
    val lastCheckedIst: String = "Never",
    val lastStatus: String = "Idle",
    val checkCount: Int = 0,
    val logs: List<String> = emptyList(),
)

object BmsMonitorState {
    private val istZone = ZoneId.of("Asia/Kolkata")
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss IST")

    private val _state = MutableStateFlow(MonitorUiState())
    val state: StateFlow<MonitorUiState> = _state.asStateFlow()

    fun nowIst(): String = ZonedDateTime.now(istZone).format(fmt)

    fun setRunning(running: Boolean) {
        _state.value = _state.value.copy(isRunning = running)
    }

    fun recordCheck(open: Boolean, status: String) {
        val ts = nowIst()
        val entry = "[$ts] $status"
        val updatedLogs = (listOf(entry) + _state.value.logs).take(60)
        _state.value = _state.value.copy(
            isOpen = open,
            lastCheckedIst = ts,
            lastStatus = status,
            checkCount = _state.value.checkCount + 1,
            logs = updatedLogs,
        )
    }

    fun addLog(msg: String) {
        val ts = nowIst()
        val updatedLogs = (listOf("[$ts] $msg") + _state.value.logs).take(60)
        _state.value = _state.value.copy(logs = updatedLogs)
    }
}
