package app.liverelay.android

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.database.sqlite.SQLiteDatabase
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.liverelay.connector.SociabuzzFeed
import app.liverelay.connector.TikTokConnector
import app.liverelay.connector.WebSocketRelay
import app.liverelay.core.alerts.AlertKind
import app.liverelay.core.alerts.Pcm
import app.liverelay.core.alerts.SoundJob
import app.liverelay.core.app.Platform
import app.liverelay.core.model.Mode
import app.liverelay.core.monitor.LiveConnector
import app.liverelay.core.store.LiveStore
import app.liverelay.core.update.Manifest
import app.liverelay.db.LiveDb
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID

class AndroidPlatform(private val context: Context) : Platform {
    override val name = "android"
    override val deviceName: String = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
    override val version: String = BuildConfig.VERSION_NAME
    override val dataDir: File = context.getDatabasePath("x").parentFile!!.apply { mkdirs() }
    override val connector: (() -> String?) -> LiveConnector = { key -> TikTokConnector(endpoints(context), key) }
    override val relay = WebSocketRelay()
    override val donations = SociabuzzFeed()
    override val exchangeRates = app.liverelay.connector.FrankfurterRates()
    override val isHost = false
    override val updateUrl = BuildConfig.UPDATE_URL
    override val updateKey = BuildConfig.UPDATE_KEY
    override val installerAsksFirst = true
    override val plainHttpUpdates = BuildConfig.DEBUG
    override fun asset(m: Manifest) = m.android
    private val deviceId: String by lazy { File(dataDir, "device-id").let { f -> if (f.exists()) f.readText().trim() else UUID.randomUUID().toString().also { f.writeText(it) } } }

    override fun openStore(mode: Mode, fileName: String): LiveStore {
        val file = File(dataDir, fileName); val target = LiveDb.Schema.version
        if (file.exists()) {
            val v = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db -> db.version.also { if (it in 1 until target.toInt()) db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { c -> c.moveToFirst() } } }
            if (v > target) error("Your data was saved by a newer version of LiveRelay. Install the newest version to open it.")
            if (v in 1 until target) file.copyTo(File(file.path + ".v$v.bak"), true)
        }
        val driver = AndroidSqliteDriver(LiveDb.Schema, context, file.path, cacheSize = STATEMENTS, callback = object : AndroidSqliteDriver.Callback(LiveDb.Schema) {
            // The default caches hold fewer statements than one merge uses, so Android compiled every one again and again.
            override fun onConfigure(db: SupportSQLiteDatabase) { db.enableWriteAheadLogging(); db.setMaxSqlCacheSize(STATEMENTS) }
        })
        return LiveStore(driver, mode, deviceId, version)
    }

    // ------------------------------------------------------------------ alerts

    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    override val soundsDir = File(context.filesDir, "sounds")
    override fun starterSounds(): Map<AlertKind, ByteArray> = AlertKind.entries.mapNotNull { k -> runCatching { context.assets.open("sounds/${k.name.lowercase()}.wav").use { k to it.readBytes() } }.getOrNull() }.toMap()

    /** Audio focus is deliberately not requested: taking it could mute or pause the TikTok app during the LIVE. */
    override suspend fun play(job: SoundJob) {
        if (job.vibrate) @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE))
        if (job.sound.isNotEmpty() && job.volume > 0) file(job.sound.removePrefix("file:"), job.volume / 100f)
    }
    private suspend fun file(path: String, volume: Float) = coroutineScope {
        val done = CompletableDeferred<Unit>(); val p = MediaPlayer()
        try { withContext(Dispatchers.IO) { p.setAudioAttributes(attributes); p.setDataSource(path); p.setVolume(volume, volume); p.setOnCompletionListener { done.complete(Unit) }; p.setOnErrorListener { _, w, e -> done.completeExceptionally(IllegalStateException("sound error $w/$e")); true }; p.prepare(); p.start() }; done.await() } finally { p.release() }
    }

    /** A voice message is heard while it is still being fetched. */
    override val showsVideo = true
    override suspend fun stream(url: String, volume: Int) = coroutineScope { require(url.startsWith("https://")) { "not a safe address" }
        val done = CompletableDeferred<Unit>(); val v = volume.coerceIn(0, 100) / 100f; val p = MediaPlayer()
        try { p.setAudioAttributes(attributes); p.setVolume(v, v); p.setOnPreparedListener { it.start() }; p.setOnCompletionListener { done.complete(Unit) }; p.setOnErrorListener { _, w, e -> done.completeExceptionally(IllegalStateException("sound error $w/$e")); true }
            withContext(Dispatchers.IO) { p.setDataSource(url) }; p.prepareAsync(); done.await() } finally { withContext(NonCancellable + Dispatchers.IO) { p.release() } } }

    /** Android decodes whatever it can play: MP3, M4A, OGG, WAV, and the sound of a video. */
    override suspend fun decode(file: File): Pcm = withContext(Dispatchers.IO) {
        val x = MediaExtractor(); var codec: MediaCodec? = null
        try {
            x.setDataSource(file.path); val track = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: error("there is no sound in it")
            x.selectTrack(track); val format = x.getTrackFormat(track); val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!); codec = c; c.configure(format, null, null, 0); c.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE); var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var float = false; var fed = false; val info = MediaCodec.BufferInfo(); val out = java.io.ByteArrayOutputStream(); val until = System.nanoTime() + 30_000_000_000
            while (true) {
                ensureActive(); check(System.nanoTime() < until) { "it took too long" }
                if (!fed) c.dequeueInputBuffer(10_000).let { i -> if (i >= 0) { val n = x.readSampleData(c.getInputBuffer(i)!!, 0); if (n < 0 || x.sampleTime > 120_000_000) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { c.queueInputBuffer(i, 0, n, x.sampleTime, 0); x.advance() } } }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { val f = c.outputFormat; rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT }
                else if (o >= 0) { val b = ByteArray(info.size); c.getOutputBuffer(o)!!.apply { position(info.offset); get(b) }; out.write(b); c.releaseOutputBuffer(o, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break }
            }
            val b = java.nio.ByteBuffer.wrap(out.toByteArray()).order(java.nio.ByteOrder.nativeOrder())
            Pcm(if (float) b.asFloatBuffer().let { f -> ShortArray(f.remaining()) { (f.get(it) * 32767).toInt().coerceIn(-32768, 32767).toShort() } } else b.asShortBuffer().let { s -> ShortArray(s.remaining()).also { a -> s.get(a) } }, rate, channels)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error("This phone cannot read that file: ${e.message}") } finally { runCatching { codec?.release() }; x.release() }
    }

    override val popupsSeen get() = Settings.canDrawOverlays(context) || context.app.onScreen

    // ------------------------------------------------------------------ updates

    /** Nothing may open by itself above TikTok when a LIVE has just ended. Unless LiveRelay is on screen, a notification asks. */
    override fun announceUpdate(m: Manifest): Boolean = !context.app.onScreen.also { if (!it) context.app.updateReady(m.version) }

    override fun announceVersion(m: Manifest, open: () -> Unit) = context.app.newVersion(m.version)
    override fun forgetVersion() = context.app.versionSeen()

    /** Android itself refuses an update that is not signed with the same key as this installation. */
    override suspend fun install(file: File, m: Manifest): String? = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        if (!pm.canRequestPackageInstalls()) { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return@withContext "Allow LiveRelay to install updates in the settings that just opened, then try again." }
        val info = pm.getPackageArchiveInfo(file.path, 0) ?: return@withContext "The downloaded file is not a valid app."
        if (info.packageName != context.packageName || PackageInfoCompat.getLongVersionCode(info) <= BuildConfig.VERSION_CODE) return@withContext "The downloaded file is not a newer LiveRelay."
        try {
            val installer = pm.packageInstaller; val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(context.packageName); setSize(file.length()); if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) }
            val id = installer.createSession(params)
            installer.openSession(id).use { s -> s.openWrite("app", 0, file.length()).use { o -> file.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                s.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender) }
            null
        } catch (e: Exception) { "The update could not be installed: ${e.message}" }
    }
}

private const val STATEMENTS = 80

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> { @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return; c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> c.app.core?.let { core -> c.app.scope.launch { core.installAborted(if (status == PackageInstaller.STATUS_FAILURE_ABORTED) "You cancelled the installation." else i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android refused the update.") } }
        }
    }
}
