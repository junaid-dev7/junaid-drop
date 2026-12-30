package org.openawdl.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.provider.MediaStore
import java.io.File

/** Shared state so UI can show link/log while service owns the server. */
object WifiRuntime {
    @Volatile var server: WifiTransferServer? = null
    val log = mutableListOf<String>()
    @Volatile var listener: (() -> Unit)? = null
    @Volatile var status: String = "Ready"

    fun addLog(msg: String) {
        synchronized(log) {
            if (msg.startsWith("Receiving") && log.lastOrNull()?.startsWith("Receiving") == true) {
                log[log.lastIndex] = msg
            } else log.add(msg)
            while (log.size > 60) log.removeAt(0)
        }
        status = msg
        listener?.invoke()
    }
}

/**
 * Foreground service owning the Wi-Fi HTTP server (v0.5).
 * Previously the server lived in MainActivity and onStop() killed it, so
 * switching apps stopped transfer. Now it survives backgrounding until the
 * user taps Stop (in app or notification).
 */
class TransferService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastNotify = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Wi-Fi Transfer", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Shows while Junaid Drop transfer is running" }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTransfer()
            return START_NOT_STICKY
        }
        startForegroundWithNotification()
        acquireLocks()
        if (WifiRuntime.server?.running != true) {
            val sharedDir = File(cacheDir, "wifi-shared").apply { mkdirs() }
            val server = WifiTransferServer(
                tempDir = File(cacheDir, "wifi-uploads"),
                sharedFiles = { sharedDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: emptyList() },
                onUploaded = { temp, name -> saveToDownloads(temp, name) },
                onEvent = { msg ->
                    WifiRuntime.addLog(msg)
                    updateNotification()
                },
            )
            WifiRuntime.server = server
            if (!server.start()) {
                stopTransfer()
                return START_NOT_STICKY
            }
        }
        updateNotification(force = true)
        WifiRuntime.listener?.invoke()
        return START_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }

    private fun stopTransfer() {
        WifiRuntime.server?.stop()
        WifiRuntime.server = null
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        WifiRuntime.listener?.invoke()
    }

    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JunaidDrop:transfer")
                .apply { setReferenceCounted(false); acquire() }
        }
        if (wifiLock?.isHeld != true) {
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= 29)
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL
                wifiLock = wm.createWifiLock(mode, "JunaidDrop:transfer")
                    .apply { setReferenceCounted(false); acquire() }
            } catch (_: Exception) { /* Wi-Fi lock is best-effort */ }
        }
    }

    private fun releaseLocks() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Exception) {}
        wakeLock = null; wifiLock = null
    }

    private fun startForegroundWithNotification() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotify < 1000) return
        lastNotify = now
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
        } catch (_: Exception) {}
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, TransferService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val link = WifiRuntime.server?.urls()?.firstOrNull()
        val text = when {
            WifiRuntime.status.startsWith("Receiving") || WifiRuntime.status.startsWith("Sending") ->
                WifiRuntime.status
            link != null -> "Open in iPhone browser: $link"
            else -> "Wi-Fi transfer is running"
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Junaid Drop — Transfer ON")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
            .build()
    }

    private fun saveToDownloads(temp: File, name: String): String {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, WifiTransferServer.mimeOf(name))
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/JunaidDrop")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not save to Downloads")
        contentResolver.openOutputStream(uri)?.use { out ->
            temp.inputStream().buffered(256 * 1024).use { it.copyTo(out, 256 * 1024) }
        } ?: throw IllegalStateException("Downloads stream failed")
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        contentResolver.update(uri, values, null, null)
        temp.delete()
        return "Downloads/JunaidDrop/$name"
    }

    companion object {
        const val ACTION_START = "org.openawdl.app.START_TRANSFER"
        const val ACTION_STOP = "org.openawdl.app.STOP_TRANSFER"
        private const val CHANNEL = "wifi_transfer"
        private const val NOTIF_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, TransferService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, TransferService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
