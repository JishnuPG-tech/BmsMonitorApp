package com.example.bms

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.random.Random

class BmsMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    companion object {
        const val ACTION_START = "com.example.bms.START"
        const val ACTION_STOP = "com.example.bms.STOP"
        const val ACTION_CHECK_NOW = "com.example.bms.CHECK_NOW"
        const val ACTION_TEST_ALERT = "com.example.bms.TEST_ALERT"

        private const val CH_STATUS = "bms_status_channel"
        private const val CH_ALERT = "bms_alert_channel"
        private const val NOTIF_STATUS_ID = 1001
        private const val NOTIF_ALERT_ID = 1002
        private const val SEEN_PREFS = "bms_seen_shows"
    }

    override fun onCreate() {
        super.onCreate()
        createChannels()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BmsMonitor::WakeLock")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val cfg = BmsPrefs.load(this)
        startForeground(NOTIF_STATUS_ID, buildStatusNotification("Watching ${cfg.movieName}"))

        when (intent?.action) {
            ACTION_STOP -> {
                stopMonitoring()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CHECK_NOW -> {
                scope.launch {
                    runSingleCheck()
                    if (monitorJob?.isActive != true) {
                        stopSelf()
                    }
                }
            }
            ACTION_TEST_ALERT -> {
                scope.launch {
                    sendAlertNotification(cfg, listOf("Test Show 07:30 PM"))
                    sendTelegram(cfg, listOf("Test Show 07:30 PM"), isTest = true)
                    sendNtfy(cfg, listOf("Test Show 07:30 PM"), isTest = true)
                    if (monitorJob?.isActive != true) {
                        stopSelf()
                    }
                }
            }
            else -> {
                startMonitoring()
            }
        }
        return START_STICKY
    }

    private fun startMonitoring() {
        val cfg = BmsPrefs.load(this)
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(12 * 60 * 60 * 1000L)
        }
        BmsMonitorState.setWatching()
        BmsMonitorState.addLog("Monitor started (${cfg.eventCode}, ${cfg.citySlug}/${cfg.regionCode})")

        monitorJob?.cancel()
        monitorJob = scope.launch {
            while (isActive) {
                val backoffMs = runSingleCheck()
                val baseMs = BmsPrefs.load(this@BmsMonitorService).intervalSec * 1000L
                val jitter = Random.nextLong(-5000L, 10000L)
                delay((baseMs + jitter + backoffMs).coerceAtLeast(30000L))
            }
        }
    }

    private fun stopMonitoring() {
        monitorJob?.cancel()
        BmsMonitorState.setStopped()
        BmsMonitorState.addLog("Monitor stopped")
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
    }

    private suspend fun runSingleCheck(): Long {
        val cfg = BmsPrefs.load(this)
        try {
            val apiUrl =
                "https://in.bookmyshow.com/api/movies-data/v4/showtimes-by-event/primary-dynamic" +
                    "?eventCode=${cfg.eventCode}&dateCode=&isDesktop=true&regionCode=${cfg.regionCode}"
            val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 20000
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                )
                setRequestProperty("Accept", "application/json, text/plain, */*")
                setRequestProperty("x-app-code", "WEB")
                setRequestProperty("x-region-code", cfg.regionCode)
                setRequestProperty("x-region-slug", cfg.citySlug)
                setRequestProperty("Referer", "https://in.bookmyshow.com/")
            }

            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            conn.disconnect()

            var finalBody = body
            if (code == 403) {
                BmsMonitorState.addLog("HTTP 403, trying WebView fallback...")
                val wv = WebViewFetcher.fetch(this, cfg)
                if (wv != null && !wv.startsWith("HTTP_") && !wv.startsWith("ERR_")) {
                    finalBody = wv
                } else {
                    BmsMonitorState.recordFailure("HTTP 403 (WebView: ${wv ?: "timeout"})")
                    updateStatusNotification("Blocked (HTTP 403) • backing off")
                    return 120_000L
                }
            } else if (code == 429) {
                BmsMonitorState.recordFailure("HTTP 429 (rate-limited)")
                updateStatusNotification("Rate-limited • backing off")
                return 120_000L
            }
            if (code !in 200..299) {
                BmsMonitorState.recordFailure("HTTP $code")
                updateStatusNotification("Error HTTP $code • ${BmsMonitorState.nowIst()}")
                return 0L
            }

            val matchedShows = parseMatchingShows(finalBody, cfg.keywordsList())
            BmsMonitorState.recordSuccess(matchedShows)

            if (matchedShows.isNotEmpty()) {
                updateStatusNotification("Shows OPEN (${matchedShows.size})! Tap to book.")
                val newShows = filterUnseenShows(matchedShows)
                if (newShows.isNotEmpty()) {
                    markShowsSeen(newShows)
                    sendAlertNotification(cfg, newShows)
                    sendTelegram(cfg, newShows, isTest = false)
                    sendNtfy(cfg, newShows, isTest = false)
                }
            } else {
                updateStatusNotification("No shows yet • ${BmsMonitorState.nowIst()}")
            }
            return 0L
        } catch (e: Exception) {
            BmsMonitorState.recordFailure(e.message ?: "Network error")
            return 0L
        }
    }

    private fun parseMatchingShows(jsonText: String, keywords: List<String>): List<String> {
        if (keywords.isEmpty()) return emptyList()
        val results = mutableListOf<String>()
        try {
            val root = JSONObject(jsonText)
            val showDetails = root.optJSONArray("ShowDetails") ?: return emptyList()
            for (i in 0 until showDetails.length()) {
                val detail = showDetails.optJSONObject(i) ?: continue
                val venues = detail.optJSONArray("Venues") ?: continue
                for (j in 0 until venues.length()) {
                    val venue = venues.optJSONObject(j) ?: continue
                    val venueName = venue.optString("VenueName", "")
                    val lowerVenue = venueName.lowercase()
                    if (keywords.all { lowerVenue.contains(it) }) {
                        val showTimes = venue.optJSONArray("ShowTimes")
                        if (showTimes != null && showTimes.length() > 0) {
                            for (k in 0 until showTimes.length()) {
                                val st = showTimes.optJSONObject(k) ?: continue
                                val time = st.optString("ShowTime", st.optString("DispShowTime", "Show"))
                                val date = st.optString("ShowDateCode", "")
                                results.add("$venueName • $date $time".trim())
                            }
                        } else {
                            results.add(venueName)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            val lower = jsonText.lowercase()
            if (keywords.all { lower.contains(it) }) {
                results.add("Venue matched (check BookMyShow)")
            }
        }
        return results.distinct()
    }

    private fun filterUnseenShows(shows: List<String>): List<String> {
        val seen = getSharedPreferences(SEEN_PREFS, Context.MODE_PRIVATE)
            .getStringSet("seen", emptySet()) ?: emptySet()
        return shows.filter { it !in seen }
    }

    private fun markShowsSeen(shows: List<String>) {
        val prefs = getSharedPreferences(SEEN_PREFS, Context.MODE_PRIVATE)
        val current = (prefs.getStringSet("seen", emptySet()) ?: emptySet()).toMutableSet()
        current.addAll(shows)
        prefs.edit().putStringSet("seen", current).apply()
    }

    private fun sendTelegram(cfg: BmsConfig, shows: List<String>, isTest: Boolean) {
        if (cfg.botToken.isBlank() || cfg.chatId.isBlank()) return
        try {
            val header = if (isTest) "🔔 TEST ALERT" else "🎬 TICKETS OPEN!"
            val text =
                "$header\n" +
                    "Movie: ${cfg.movieName}\n" +
                    "Theatre: ${cfg.theatreKeywords}\n" +
                    "Shows: ${shows.take(5).joinToString(", ")}\n" +
                    "Detected: ${BmsMonitorState.nowIst()}\n" +
                    "Book now: ${cfg.bookingUrl()}"
            val url = "https://api.telegram.org/bot${cfg.botToken}/sendMessage"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            val payload = "chat_id=${URLEncoder.encode(cfg.chatId, "UTF-8")}&text=${URLEncoder.encode(text, "UTF-8")}"
            OutputStreamWriter(conn.outputStream).use { it.write(payload) }
            conn.responseCode
            conn.disconnect()
            BmsMonitorState.addLog("Telegram alert sent")
        } catch (e: Exception) {
            BmsMonitorState.addLog("Telegram error: ${e.message}")
        }
    }

    private fun sendNtfy(cfg: BmsConfig, shows: List<String>, isTest: Boolean) {
        if (cfg.ntfyTopic.isBlank()) return
        try {
            val url = "https://ntfy.sh/${cfg.ntfyTopic}"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Title", if (isTest) "TEST: ${cfg.movieName}" else "TICKETS OPEN: ${cfg.movieName}")
                setRequestProperty("Priority", "urgent")
                setRequestProperty("Click", cfg.bookingUrl())
            }
            OutputStreamWriter(conn.outputStream).use {
                it.write("${shows.take(3).joinToString(", ")} (${BmsMonitorState.nowIst()})")
            }
            conn.responseCode
            conn.disconnect()
            BmsMonitorState.addLog("ntfy alert sent")
        } catch (e: Exception) {
            BmsMonitorState.addLog("ntfy error: ${e.message}")
        }
    }

    private fun sendAlertNotification(cfg: BmsConfig, shows: List<String>) {
        val bookIntent = Intent(Intent.ACTION_VIEW, Uri.parse(cfg.bookingUrl())).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val pi = PendingIntent.getActivity(
            this, 0, bookIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val notif = NotificationCompat.Builder(this, CH_ALERT)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("TICKETS OPEN: ${cfg.movieName}")
            .setContentText(shows.firstOrNull() ?: cfg.theatreKeywords)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setSound(alarmSound)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .addAction(android.R.drawable.ic_menu_view, "Book Now", pi)
            .build()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ALERT_ID, notif)
    }

    private fun buildStatusNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CH_STATUS)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("BMS Monitor Active")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp)
            .build()
    }

    private fun updateStatusNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_STATUS_ID, buildStatusNotification(text))
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CH_STATUS, "Monitor Status", NotificationManager.IMPORTANCE_LOW)
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_ALERT, "Ticket Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    enableVibration(true)
                }
            )
        }
    }

    override fun onDestroy() {
        stopMonitoring()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
