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
    val movieSlug: String = "avengers-doomsday",
    val citySlug: String = "palakkad",
    val regionCode: String = "PLKD",
    val theatreKeywords: String = "dreamvue, kadambazhipuram",
    val intervalSec: Int = 90,
    val botToken: String = "",
    val chatId: String = "",
    val ntfyTopic: String = "",
) {
    fun bookingUrl(): String =
        "https://in.bookmyshow.com/movies/$citySlug/$movieSlug/$eventCode"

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
            movieSlug = p.getString("movieSlug", "avengers-doomsday") ?: "avengers-doomsday",
            citySlug = p.getString("citySlug", "palakkad") ?: "palakkad",
            regionCode = p.getString("regionCode", "PLKD") ?: "PLKD",
            theatreKeywords = p.getString("theatreKeywords", "dreamvue, kadambazhipuram") ?: "dreamvue, kadambazhipuram",
            intervalSec = p.getInt("intervalSec", 90).coerceIn(30, 1800),
            botToken = p.getString("botToken", "") ?: "",
            chatId = p.getString("chatId", "") ?: "",
            ntfyTopic = p.getString("ntfyTopic", "") ?: "",
        )
    }

    fun save(context: Context, cfg: BmsConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("eventCode", cfg.eventCode.trim())
            .putString("movieName", cfg.movieName.trim())
            .putString("movieSlug", cfg.movieSlug.trim().lowercase())
            .putString("citySlug", cfg.citySlug.trim().lowercase())
            .putString("regionCode", cfg.regionCode.trim().uppercase())
            .putString("theatreKeywords", cfg.theatreKeywords.trim())
            .putInt("intervalSec", cfg.intervalSec.coerceIn(30, 1800))
            .putString("botToken", cfg.botToken.trim())
            .putString("chatId", cfg.chatId.trim())
            .putString("ntfyTopic", cfg.ntfyTopic.trim())
            .apply()
    }
}

enum class MonitorHealth { STOPPED, WATCHING, FOUND, FAILING }

data class MonitorUiState(
    val health: MonitorHealth = MonitorHealth.STOPPED,
    val lastCheckedIst: String = "Never",
    val lastStatus: String = "Not watching",
    val checkCount: Int = 0,
    val consecutiveFailures: Int = 0,
    val foundShows: List<String> = emptyList(),
    val logs: List<String> = emptyList(),
)

object BmsMonitorState {
    private val istZone = ZoneId.of("Asia/Kolkata")
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'IST'")

    private val _state = MutableStateFlow(MonitorUiState())
    val state: StateFlow<MonitorUiState> = _state.asStateFlow()

    fun nowIst(): String = ZonedDateTime.now(istZone).format(fmt)

    fun setStopped() {
        _state.value = _state.value.copy(
            health = MonitorHealth.STOPPED,
            lastStatus = "Not watching",
        )
    }

    fun setWatching() {
        _state.value = _state.value.copy(
            health = MonitorHealth.WATCHING,
            lastStatus = "No shows yet",
        )
    }

    fun recordSuccess(shows: List<String>) {
        val ts = nowIst()
        val isOpen = shows.isNotEmpty()
        val status = if (isOpen) "Shows are open (${shows.size})" else "No shows yet"
        val updatedLogs = (listOf("[$ts] $status") + _state.value.logs).take(60)
        _state.value = _state.value.copy(
            health = if (isOpen) MonitorHealth.FOUND else MonitorHealth.WATCHING,
            lastCheckedIst = ts,
            lastStatus = status,
            checkCount = _state.value.checkCount + 1,
            consecutiveFailures = 0,
            foundShows = shows,
            logs = updatedLogs,
        )
    }

    fun recordFailure(reason: String) {
        val ts = nowIst()
        val fails = _state.value.consecutiveFailures + 1
        val health = if (fails >= 3) MonitorHealth.FAILING else _state.value.health
        val status = if (fails >= 3) "Cannot reach BookMyShow ($reason)" else reason
        val updatedLogs = (listOf("[$ts] ERROR: $reason") + _state.value.logs).take(60)
        _state.value = _state.value.copy(
            health = health,
            lastCheckedIst = ts,
            lastStatus = status,
            checkCount = _state.value.checkCount + 1,
            consecutiveFailures = fails,
            logs = updatedLogs,
        )
    }

    fun addLog(msg: String) {
        val ts = nowIst()
        val updatedLogs = (listOf("[$ts] $msg") + _state.value.logs).take(60)
        _state.value = _state.value.copy(logs = updatedLogs)
    }
}
