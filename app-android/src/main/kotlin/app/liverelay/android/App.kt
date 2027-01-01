package app.liverelay.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.liverelay.core.app.AppCore
import app.liverelay.core.monitor.Monitor
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Null when the stored data cannot be opened; [openProblem] then says why. Nothing is deleted. */
    val core: AppCore? by lazy { try { AppCore(AndroidPlatform(this), scope) } catch (e: Exception) { openProblem = e.message ?: e.javaClass.simpleName; null } }
    var openProblem: String? = null; private set
    private val startedAt = System.currentTimeMillis()
    private var begun = false

    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> runCatching { core?.diag?.error("app", "Crash: ${e.stackTraceToString().take(2000)}") }; previous?.uncaughtException(t, e) }
        getSystemService(NotificationManager::class.java).apply {
            createNotificationChannel(NotificationChannel(RECORDING, "Recording", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            createNotificationChannel(NotificationChannel(ATTENTION, "Recording was interrupted", NotificationManager.IMPORTANCE_HIGH))
            createNotificationChannel(NotificationChannel(UPDATES, "Updates", NotificationManager.IMPORTANCE_DEFAULT))
        }
        lookNowAndThen()
    }

    /** Called by whatever brought the process to life: the screen, the service, or a restart after an update. */
    @Synchronized fun begin() {
        val c = core ?: return
        if (begun) return
        begun = true
        scope.launch { c.production.monitor.state.map { it.phase.active }.distinctUntilChanged().collect { if (it) startService() } }
        runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() { override fun onAvailable(network: Network) = c.networkBack() }) }
        scope.launch(Dispatchers.Main) { try { PopupOverlay(this@App, c).start(scope) } catch (e: Exception) { c.diag.warn("popup", "Pop-ups are not available: ${e.message}") } }
        scope.launch(Dispatchers.IO) {
            if (android.os.Build.VERSION.SDK_INT >= 30) runCatching {
                val exit = getSystemService(android.app.ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(null, 0, 12)
                    .firstOrNull { it.processName == packageName && it.timestamp <= startedAt } ?: return@runCatching
                val reason = when (exit.reason) {
                    android.app.ApplicationExitInfo.REASON_CRASH -> "Crash"
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
                    android.app.ApplicationExitInfo.REASON_ANR -> "Not responding"
                    android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "Low memory"
                    android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "User request"
                    android.app.ApplicationExitInfo.REASON_SIGNALED -> "Signal ${exit.status}"
                    android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Resource usage"
                    android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "Self exit"
                    else -> "Android reason ${exit.reason}"
                }
                c.reportProcessExit(reason, exit.timestamp, startedAt)
            }.onFailure { c.diag.warn("app", "Exit history unavailable: ${it.javaClass.simpleName}") }
        }
        scope.launch(Dispatchers.IO) { c.start() }
        scope.launch { c.peers.waiting.map { it != null }.distinctUntilChanged().collect(::meetNowAndThen) }
    }
    fun wanted() = core?.production?.store?.setting(Monitor.INTENT) != null

    /** Android may refuse to start the service from the background; then the user has to tap. */
    fun startService() {
        try { ContextCompat.startForegroundService(this, Intent(this, MonitorService::class.java)) } catch (e: Exception) {
            core?.diag?.warn("service", "Android refused the background service: ${e.javaClass.simpleName}")
            attention("Recording needs you", "Tap to continue recording.")
        }
    }
    /** True while the main screen is visible. */
    @Volatile var onScreen = false
    fun updateReady(version: String) { runCatching { getSystemService(NotificationManager::class.java).notify(3, NotificationCompat.Builder(this, UPDATES).setSmallIcon(R.drawable.ic_stat).setContentTitle("The LIVE has ended").setContentText("Tap to install LiveRelay $version.").setContentIntent(open(this)).setAutoCancel(true).build()) } }
    /** The channel makes no sound of its own beyond what the phone does for any message; a LIVE is never being recorded at this moment. */
    fun newVersion(version: String) { runCatching { getSystemService(NotificationManager::class.java).notify(NEW, NotificationCompat.Builder(this, UPDATES).setSmallIcon(R.drawable.ic_stat).setContentTitle("LiveRelay $version is available").setContentText("Tap to see what is new and to install it.").setContentIntent(open(this, AppCore.UPDATES)).setAutoCancel(true).setOnlyAlertOnce(true).build()) } }
    fun versionSeen() { runCatching { getSystemService(NotificationManager::class.java).cancel(NEW) } }
    /** Twice a day, whether or not the app is open. Android chooses the moment, and there has to be a connection. */
    private fun lookNowAndThen() { runCatching { val j = getSystemService(JobScheduler::class.java); if (j.getPendingJob(NEW) == null) j.schedule(JobInfo.Builder(NEW, ComponentName(this, UpdateJob::class.java)).setPeriodic(12 * 3_600_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()) } }
    /** While an invitation waits for a computer that is switched off: looks every quarter of an hour, also with LiveRelay closed. */
    private fun meetNowAndThen(on: Boolean) { runCatching { val j = getSystemService(JobScheduler::class.java); if (!on) j.cancel(MEET) else if (j.getPendingJob(MEET) == null) j.schedule(JobInfo.Builder(MEET, ComponentName(this, InviteJob::class.java)).setPeriodic(15 * 60_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()) } }
    fun attention(title: String, text: String) { runCatching { getSystemService(NotificationManager::class.java).notify(2, NotificationCompat.Builder(this, ATTENTION).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text).setContentIntent(open(this)).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).build()) } }

    companion object {
        const val RECORDING = "recording"; const val ATTENTION = "attention"; const val UPDATES = "updates"; const val PAGE = "page"; private const val NEW = 4; const val MEET = 5
        fun open(c: Context, page: String? = null): PendingIntent = PendingIntent.getActivity(c, if (page == null) 0 else 1, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(PAGE, page), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
val Context.app get() = applicationContext as App

/** Keeps an invitation alive while LiveRelay is closed: a minute at the relay, where the computer waits if it is there. */
class InviteJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(p: JobParameters): Boolean { val c = app.core ?: return false
        work = app.scope.launch { try { withContext(Dispatchers.IO) { c.peers.start() }; withTimeoutOrNull(60_000) { c.peers.waiting.first { it == null }; delay(5_000) /* the lists come along */ }; if (c.peers.waiting.value == null) app.getSystemService(JobScheduler::class.java).cancel(App.MEET) } finally { jobFinished(p, false) } }; return true }
    override fun onStopJob(p: JobParameters): Boolean { work?.cancel(); return true }
}

/** Looks for a new version while LiveRelay is closed. Nothing is downloaded or installed. */
class UpdateJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(p: JobParameters): Boolean { val c = app.core ?: return false; work = app.scope.launch { try { c.lookForUpdate() } finally { jobFinished(p, false) } }; return true }
    override fun onStopJob(p: JobParameters): Boolean { work?.cancel(); return true }
}
