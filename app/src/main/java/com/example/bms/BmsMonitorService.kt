package com.example.bms

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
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
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class BmsMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var alerted = false

    companion object {
        const val ACTION_START = "com.example.bms.START"
        const val ACTION_STOP = "com.example.bms.STOP"
        const val ACTION_CHECK_NOW = "com.example.bms.CHECK_NOW"

        private const val CH_STATUS = "bms_status_channel"
        private const val CH_ALERT = "bms_alert_channel"
        private const val NOTIF_STATUS_ID = 1001
        private const val NOTIF_ALERT_ID = 1002
    }

    override fun onCreate() {
        super.onCreate()
        createChannels()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BmsMonitor::WakeLock")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopMonitoring()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CHECK_NOW -> {
                scope.launch { runSingleCheck() }
            }
            else -> {
                startMonitoring()
            }
        }
        return START_STICKY
    }

    private fun startMonitoring() {
        val cfg = BmsPrefs.load(this)
        startForeground(NOTIF_STATUS_ID, buildStatusNotification("Watching ${cfg.movieName} @ ${cfg.theatreKeywords}"))
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(10 * 60 * 60 * 1000L)
        }
        BmsMonitorState.setRunning(true)
        BmsMonitorState.addLog("Monitor started (${cfg.eventCode}, ${cfg.citySlug}/${cfg.regionCode})")
        alerted = false

        monitorJob?.cancel()
        monitorJob = scope.launch {
            while (isActive) {
                runSingleCheck()
                val intervalMs = BmsPrefs.load(this@BmsMonitorService).intervalSec * 1000L
                delay(intervalMs)
            }
        }
    }

    private fun stopMonitoring() {
        monitorJob?.cancel()
        BmsMonitorState.setRunning(false)
        BmsMonitorState.addLog("Monitor stopped")
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
    }

    private fun runSingleCheck() {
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

            if (code !in 200..299) {
                BmsMonitorState.recordCheck(false, "HTTP $code")
                updateStatusNotification("Last check: HTTP $code (${BmsMonitorState.nowIst()})")
                return
            }

            val lower = body.lowercase()
            val keywords = cfg.keywordsList()
            val matched = keywords.isNotEmpty() && keywords.all { lower.contains(it) }

            if (matched) {
                BmsMonitorState.recordCheck(true, "TICKETS OPEN at ${cfg.theatreKeywords}!")
                updateStatusNotification("TICKETS OPEN! Tap to book.")
                if (!alerted) {
                    alerted = true
                    sendAlertNotification(cfg)
                    sendTelegram(cfg)
                    sendNtfy(cfg)
                }
            } else {
                BmsMonitorState.recordCheck(false, "Not open yet")
                updateStatusNotification("Not open yet • ${BmsMonitorState.nowIst()}")
            }
        } catch (e: Exception) {
            BmsMonitorState.recordCheck(false, "Error: ${e.message ?: "Network error"}")
        }
    }

    private fun sendTelegram(cfg: BmsConfig) {
        if (cfg.botToken.isBlank() || cfg.chatId.isBlank()) return
        try {
            val text =
                "🎬 TICKETS OPEN!\n" +
                    "Movie: ${cfg.movieName}\n" +
                    "Theatre: ${cfg.theatreKeywords}\n" +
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
            BmsMonitorState.addLog("Telegram alert sent!")
        } catch (e: Exception) {
            BmsMonitorState.addLog("Telegram error: ${e.message}")
        }
    }

    private fun sendNtfy(cfg: BmsConfig) {
        if (cfg.ntfyTopic.isBlank()) return
        try {
            val url = "https://ntfy.sh/${cfg.ntfyTopic}"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Title", "TICKETS OPEN: ${cfg.movieName}")
                setRequestProperty("Priority", "urgent")
                setRequestProperty("Click", cfg.bookingUrl())
            }
            OutputStreamWriter(conn.outputStream).use {
                it.write("${cfg.theatreKeywords} opened at ${BmsMonitorState.nowIst()}")
            }
            conn.responseCode
            conn.disconnect()
            BmsMonitorState.addLog("ntfy alert sent!")
        } catch (e: Exception) {
            BmsMonitorState.addLog("ntfy error: ${e.message}")
        }
    }

    private fun sendAlertNotification(cfg: BmsConfig) {
        val bookIntent = Intent(Intent.ACTION_VIEW, Uri.parse(cfg.bookingUrl())).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val pi = PendingIntent.getActivity(
            this, 0, bookIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CH_ALERT)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("🎬 TICKETS OPEN: ${cfg.movieName}")
            .setContentText("${cfg.theatreKeywords} • Tap to book now!")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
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
