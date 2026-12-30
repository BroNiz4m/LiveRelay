package app.liverelay.android

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.liverelay.core.app.AppCore
import app.liverelay.core.monitor.MonitorState
import app.liverelay.core.monitor.Phase
import app.liverelay.ui.Fmt
import kotlinx.coroutines.*

/**
 * Holds the process alive while a LIVE is monitored and the TikTok app is in front. The recording itself belongs to
 * AppCore; this service only tells Android that the user wants it, keeps the CPU and Wi-Fi awake, and shows it.
 */
class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        val core = app.core
        ServiceCompat.startForeground(this, 1, notification(null, core?.production?.monitor?.state?.value ?: MonitorState()), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        if (core == null) { stopSelf(); return }
        app.begin()
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LiveRelay:record").apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION") val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createWifiLock(mode, "LiveRelay:record").apply { setReferenceCounted(false) }
        scope.launch { watch(core) }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == STOP) app.core?.let { c -> app.scope.launch { c.production.monitor.stop() } }
        return START_STICKY
    }

    private suspend fun watch(core: AppCore) {
        val nm = getSystemService(NotificationManager::class.java); var idle = 0; var shown = ""
        while (true) {
            val s = core.production.monitor.state.value
            if (s.phase.active) {
                idle = 0
                // Renewed every few seconds and limited, so a bug can never drain the battery for hours.
                wake?.acquire(10 * 60_000L); if (wifi?.isHeld == false) wifi?.acquire()
                val n = notification(core, s); val text = "${n.extras.getCharSequence(Notification.EXTRA_TITLE)}${n.extras.getCharSequence(Notification.EXTRA_TEXT)}"
                if (text != shown) { nm.notify(1, n); shown = text }
            } else if (++idle >= 3 && !app.wanted()) { withContext(Dispatchers.Main) { ServiceCompat.stopForeground(this@MonitorService, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf() }; return }
            delay(if (s.phase.active) 5_000 else 1_000)
        }
    }

    private fun notification(core: AppCore?, s: MonitorState): Notification {
        val stats = if (core != null && s.sessionId != null) core.production.store.stats(s.sessionId!!) else null
        return NotificationCompat.Builder(this, App.RECORDING).setSmallIcon(R.drawable.ic_stat).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setCategory(Notification.CATEGORY_SERVICE)
            .setContentTitle(when (s.phase) { Phase.CONNECTED -> "Recording @${s.username}"; Phase.WAITING -> "Waiting for @${s.username} to go live"; Phase.IDLE -> "LiveRelay"; else -> "${s.phase.label} · @${s.username ?: ""}" })
            .setContentText(if (stats != null) "${Fmt.n(stats.giftCount)} gifts · ${Fmt.n(stats.uniqueGifters)} gifters" else s.detail ?: "")
            .setContentIntent(App.open(this)).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop", PendingIntent.getService(this, 1, Intent(this, MonitorService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build()
    }

    override fun onDestroy() { scope.cancel(); runCatching { if (wake?.isHeld == true) wake?.release() }; runCatching { if (wifi?.isHeld == true) wifi?.release() }; super.onDestroy() }
    companion object { const val STOP = "app.liverelay.STOP" }
}

/** After an update or a reboot: continue recording if it was running. Both are moments when Android allows it. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (i.action != Intent.ACTION_MY_PACKAGE_REPLACED && i.action != Intent.ACTION_BOOT_COMPLETED) return; if (c.app.wanted()) { c.app.startService(); c.app.begin() } }
}
