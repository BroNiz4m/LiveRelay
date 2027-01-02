package app.liverelay.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.liverelay.connector.SociabuzzFeed
import app.liverelay.connector.TikTokConnector
import app.liverelay.connector.WebSocketRelay
import app.liverelay.core.alerts.AlertKind
import app.liverelay.core.alerts.Pcm
import app.liverelay.core.alerts.SoundJob
import app.liverelay.core.app.Platform
import app.liverelay.core.model.Mode
import app.liverelay.core.monitor.LiveConnector
import app.liverelay.core.update.*
import app.liverelay.jdbc.JdbcStores
import app.liverelay.ui.Lens
import app.liverelay.ui.UiHost
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.sun.jna.*
import kotlinx.coroutines.*
import org.jetbrains.skia.Image
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.sound.sampled.*

class DesktopPlatform(override val dataDir: File, private val exit: () -> Unit) : Platform {
    override val name = "windows"
    override val deviceName: String = System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() } ?: "Windows PC"
    override val version: String = System.getProperty("liverelay.version") ?: "0.0.0"
    override val connector: (() -> String?) -> LiveConnector = { key -> TikTokConnector(apiKey = key) }
    override val relay = WebSocketRelay()
    override val donations = SociabuzzFeed()
    override val exchangeRates = app.liverelay.connector.FrankfurterRates()
    override val isHost = true
    override val updateUrl = System.getProperty("liverelay.updateUrl") ?: ""
    override val updateKey = System.getProperty("liverelay.updateKey") ?: ""
    override fun asset(m: Manifest) = m.desktop
    private val deviceId: String by lazy { File(dataDir, "device-id").let { f -> dataDir.mkdirs(); if (f.exists()) f.readText().trim() else UUID.randomUUID().toString().also { f.writeText(it) } } }
    override fun openStore(mode: Mode, fileName: String) = JdbcStores.open(File(dataDir, fileName), mode, deviceId, version)

    override suspend fun play(job: SoundJob) { if (job.sound.isNotEmpty()) sound(withContext(Dispatchers.IO) { AudioSystem.getAudioInputStream(File(job.sound.removePrefix("file:"))) }, job.volume) }

    /** Windows has to have the whole file before it can read it. */
    override suspend fun stream(url: String, volume: Int) { val f = File.createTempFile("liverelay-voice", "." + url.substringBefore('?').substringAfterLast('.', "mp3").filter(Char::isLetterOrDigit).take(4).ifEmpty { "mp3" })
        try { withContext(Dispatchers.IO) { fetch(url, f, 15L * 1024 * 1024) }; sound(AudioSystem.getAudioInputStream(decode(f).wav().inputStream()), volume) } finally { f.delete() } }
    private suspend fun fetch(url: String, to: File, most: Long) { require(url.startsWith("https://")) { "not a safe address" }; val c = java.net.URI(url).toURL().openConnection() as java.net.HttpURLConnection; c.connectTimeout = 8_000; c.readTimeout = 8_000
        try { check(c.responseCode == 200) { "the server answers ${c.responseCode}" }; c.inputStream.use { i -> to.outputStream().use { o -> val b = ByteArray(65_536); var all = 0L; while (true) { currentCoroutineContext().ensureActive(); val n = i.read(b); if (n < 0) break; all += n; check(all <= most) { "it is too long" }; o.write(b, 0, n) } } } } finally { c.disconnect() } }

    private suspend fun sound(input: AudioInputStream, volume: Int) = withContext(Dispatchers.IO) {
        input.use { i -> AudioSystem.getSourceDataLine(i.format).use { line ->
            line.open(i.format)
            if (volume < 100 && line.isControlSupported(FloatControl.Type.MASTER_GAIN)) (line.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl).let { it.value = (20 * kotlin.math.log10(volume.coerceAtLeast(1) / 100.0)).toFloat().coerceIn(it.minimum, it.maximum) }
            line.start(); val b = ByteArray(8192); while (true) { ensureActive(); val n = i.read(b); if (n < 0) break; line.write(b, 0, n) }; line.drain()
        } }
    }

    /** Java reads WAV itself; MP3, M4A, WMA and the sound of a video are turned into WAV by Windows. */
    override suspend fun decode(file: File): Pcm = withContext(Dispatchers.IO) {
        runCatching { readWav(file) }.getOrNull() ?: run {
            val dir = java.nio.file.Files.createTempDirectory("liverelay-sound").toFile()
            try {
                // Working copies with plain names: whatever the file is called, no part of it reaches the script.
                val src = File(dir, "in." + file.extension.filter { it.isLetterOrDigit() }.take(5).ifEmpty { "mp3" }); file.copyTo(src); val script = File(dir, "decode.ps1").apply { writeText(DECODE) }
                val p = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script.path, dir.path, src.name).redirectErrorStream(true).redirectOutput(File(dir, "log.txt")).start()
                try { runInterruptible { if (!p.waitFor(40, TimeUnit.SECONDS)) error("Windows took too long to read this file") } } finally { p.destroy() }
                val out = File(dir, "out.wav"); if (p.exitValue() != 0 || !out.exists() || out.length() < 100) error("Windows cannot read this file. Try an MP3 or WAV file.")
                readWav(out)
            } finally { dir.deleteRecursively() }
        }
    }
    private fun readWav(f: File): Pcm = AudioSystem.getAudioInputStream(f).use { i ->
        val from = i.format; val to = AudioFormat(from.sampleRate, 16, from.channels, true, false); val max = (SECONDS_READ * from.sampleRate).toInt() * to.frameSize
        val b = (if (from.matches(to)) i else AudioSystem.getAudioInputStream(to, i)).readNBytes(max); Pcm(ShortArray(b.size / 2) { ((b[2 * it].toInt() and 0xff) or (b[2 * it + 1].toInt() shl 8)).toShort() }, from.sampleRate.toInt(), from.channels) }
    override fun starterSounds(): Map<AlertKind, ByteArray> = AlertKind.entries.mapNotNull { k -> DesktopPlatform::class.java.getResourceAsStream("/sounds/${k.name.lowercase()}.wav")?.use { k to it.readBytes() } }.toMap()

    override fun announceVersion(m: Manifest, open: () -> Unit) = News.show("LiveRelay ${m.version} is available", "Click to see what is new and to install it.", open)
    override fun forgetVersion() = News.hide()

    /** A small script waits until this process has ended, runs the MSI and starts LiveRelay again. */
    override suspend fun install(file: File, m: Manifest): String? {
        val app = System.getProperty("jpackage.app-path") ?: return "This copy was not installed with the installer and cannot update itself."
        val script = File(dataDir, "updates/install.ps1")
        script.writeText("param(\$AppPid,\$Msi,\$App)\ntry { Wait-Process -Id \$AppPid -Timeout 60 -ErrorAction Stop } catch {}\nStart-Process msiexec.exe -ArgumentList '/i',('\"'+\$Msi+'\"'),'/passive','/norestart' -Wait\nStart-Process -FilePath \$App\n")
        return try {
            ProcessBuilder("powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-ExecutionPolicy", "Bypass", "-File", script.path, "${ProcessHandle.current().pid()}", file.path, app).start()
            exit(); null
        } catch (e: Exception) { "The installer could not be started: ${e.message}" }
    }

    private companion object {
        const val SECONDS_READ = 120
        val DECODE = """
            param(${'$'}Dir,${'$'}Name)
            ${'$'}ErrorActionPreference='Stop'; Add-Type -AssemblyName System.Runtime.WindowsRuntime
            ${'$'}tasks=[System.WindowsRuntimeSystemExtensions].GetMethods() | ? { ${'$'}_.Name -eq 'AsTask' -and ${'$'}_.GetParameters().Count -eq 1 }
            ${'$'}op=(${'$'}tasks | ? { ${'$'}_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]; ${'$'}act=(${'$'}tasks | ? { ${'$'}_.GetParameters()[0].ParameterType.Name -eq 'IAsyncActionWithProgress`1' })[0]
            function Get-Result(${'$'}x,${'$'}t){ ${'$'}k=${'$'}op.MakeGenericMethod(${'$'}t).Invoke(${'$'}null,@(${'$'}x)); if(-not ${'$'}k.Wait(15000)){ throw 'timeout' }; ${'$'}k.Result }
            [Windows.Storage.StorageFile,Windows.Storage,ContentType=WindowsRuntime]|Out-Null; [Windows.Storage.StorageFolder,Windows.Storage,ContentType=WindowsRuntime]|Out-Null; [Windows.Media.Transcoding.MediaTranscoder,Windows.Media,ContentType=WindowsRuntime]|Out-Null; [Windows.Media.MediaProperties.MediaEncodingProfile,Windows.Media,ContentType=WindowsRuntime]|Out-Null
            ${'$'}folder=Get-Result ([Windows.Storage.StorageFolder]::GetFolderFromPathAsync(${'$'}Dir)) ([Windows.Storage.StorageFolder])
            ${'$'}src=Get-Result ([Windows.Storage.StorageFile]::GetFileFromPathAsync((Join-Path ${'$'}Dir ${'$'}Name))) ([Windows.Storage.StorageFile])
            ${'$'}dst=Get-Result (${'$'}folder.CreateFileAsync('out.wav',[Windows.Storage.CreationCollisionOption]::ReplaceExisting)) ([Windows.Storage.StorageFile])
            ${'$'}profile=[Windows.Media.MediaProperties.MediaEncodingProfile]::CreateWav([Windows.Media.MediaProperties.AudioEncodingQuality]::High); ${'$'}t=New-Object Windows.Media.Transcoding.MediaTranscoder
            ${'$'}r=Get-Result (${'$'}t.PrepareFileTranscodeAsync(${'$'}src,${'$'}dst,${'$'}profile)) ([Windows.Media.Transcoding.PrepareTranscodeResult,Windows.Media,ContentType=WindowsRuntime])
            if(-not ${'$'}r.CanTranscode){ exit 2 }
            ${'$'}k=${'$'}act.MakeGenericMethod([double]).Invoke(${'$'}null,@(${'$'}r.TranscodeAsync())); if(-not ${'$'}k.Wait(30000)){ exit 3 }
        """.trimIndent()
    }
}

class DesktopHost(private val window: () -> Frame?, private val dataDir: File) : UiHost {
    companion object { private val lenses = HashMap<String, Lens?>(); /** Why the graphics program was refused, for the tests. */ var problem: String? = null; private set }
    override val isPhone = false
    private suspend fun dialog(title: String, mode: Int, name: String? = null): File? = withContext(Dispatchers.Main) {
        val d = FileDialog(window(), title, mode); name?.let { d.file = it }; d.isVisible = true; if (d.file == null) null else File(d.directory, d.file)
    }
    override suspend fun openFile(title: String) = dialog(title, FileDialog.LOAD)?.let { f -> withContext(Dispatchers.IO) { require(f.length() <= 100L * 1024 * 1024) { "The file is too large" }; f.name to f.readBytes() } }
    override suspend fun saveFile(name: String, bytes: ByteArray) = dialog("Save", FileDialog.SAVE, name)?.let { f -> withContext(Dispatchers.IO) { f.writeBytes(bytes); f.path } }
    override suspend fun pickSound() = dialog("Choose a sound: MP3, WAV, M4A or a video", FileDialog.LOAD)?.let { it.name to it }
    override fun openLink(url: String) { if (url.startsWith("https://")) runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) } }
    override suspend fun pickPicture() = dialog("Choose a picture or a GIF", FileDialog.LOAD)?.let { it.name to it }
    @Composable override fun Moving(name: String, load: () -> ByteArray?, modifier: Modifier) = MovingImage(name, load, modifier)
    override val popups = DesktopPopups
    override suspend fun scanCode(): String? = null
    override fun copy(text: String) = Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    /** Where Windows has no graphics chip to draw with, the processor would have to work out every point of the glass. Then it is painted. */
    var painted by mutableStateOf(false)
    override fun lens(program: String): Lens? = if (painted) null else lenses.getOrPut(program) { runCatching { val e = RuntimeEffect.makeForShader(program); { v: FloatArray -> RuntimeShaderBuilder(e).let { b -> b.uniform("v", v); b.makeShader().also { b.close() } } } }.getOrElse { problem = it.message; null } }
    override fun decodeImage(bytes: ByteArray): ImageBitmap? = runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
    override fun qr(text: String) = qrMatrix(text)
}

fun qrMatrix(text: String): Array<BooleanArray> = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 1)).let { m -> Array(m.height) { y -> BooleanArray(m.width) { x -> m[x, y] } } }

/** A Windows notification. Windows ties it to an icon beside the clock, which goes as soon as the page Updates was open. */
object News {
    private var icon: java.awt.TrayIcon? = null
    fun show(title: String, text: String, open: () -> Unit) = later { if (!java.awt.SystemTray.isSupported()) return@later; remove()
        val picture = News::class.java.getResourceAsStream("/icon.png")!!.use { javax.imageio.ImageIO.read(it) }; val i = java.awt.TrayIcon(picture, title).apply { isImageAutoSize = true; addActionListener { open() } }
        i.addMouseListener(object : java.awt.event.MouseAdapter() { override fun mouseClicked(e: java.awt.event.MouseEvent) = open() })
        java.awt.SystemTray.getSystemTray().add(i); icon = i; i.displayMessage(title, text, java.awt.TrayIcon.MessageType.NONE) }
    fun hide() = later { remove() }
    private fun remove() { icon?.let { java.awt.SystemTray.getSystemTray().remove(it) }; icon = null }
    private fun later(f: () -> Unit) = java.awt.EventQueue.invokeLater { runCatching(f) }
}

/** Keeps Windows from going to sleep while a LIVE is recorded. The screen may still turn off. */
object Awake {
    private interface Kernel32 : Library { fun SetThreadExecutionState(flags: Int): Int }
    private val k by lazy { runCatching { Native.load("kernel32", Kernel32::class.java) }.getOrNull() }
    private val thread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "awake").apply { isDaemon = true } }
    fun set(on: Boolean) { thread.execute { k?.SetThreadExecutionState(if (on) 0x80000000.toInt() or 1 else 0x80000000.toInt()) } }
}

/** Makes the title bar belong to the page: Windows 10 20H1 and later; ignored elsewhere. */
object TitleBar {
    private interface Dwm : Library { fun DwmSetWindowAttribute(hwnd: Pointer, attr: Int, value: IntArray, size: Int): Int }
    /** Dark or light buttons, and on Windows 11 also the colours of the page. Colours are 0xRRGGBB here and 0xBBGGRR there. */
    fun apply(w: java.awt.Window, dark: Boolean, back: Int, text: Int) { runCatching { val d = Native.load("dwmapi", Dwm::class.java); val h = Native.getWindowPointer(w); fun turned(c: Int) = (c and 0xFF shl 16) or (c and 0xFF00) or (c shr 16 and 0xFF)
        d.DwmSetWindowAttribute(h, 20, intArrayOf(if (dark) 1 else 0), 4); d.DwmSetWindowAttribute(h, 35, intArrayOf(turned(back)), 4); d.DwmSetWindowAttribute(h, 36, intArrayOf(turned(text)), 4) } }
}
