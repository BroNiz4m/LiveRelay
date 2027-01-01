package app.liverelay.core.app

import app.liverelay.core.alerts.*
import app.liverelay.core.recovery.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.*
import java.io.File
import java.util.UUID

/** Decode with the sending device's existing importer. The phone only accepts bounded
 * PCM blocks, never a path or URL. Commit the setting only after checking the entire file. */
internal class RemoteSounds(
    private val platform: Platform, private val library: SoundLibrary,
    private val save: ((AlertConfig) -> AlertConfig) -> Unit,
    private val config: () -> AlertConfig, private val mute: MutableStateFlow<Boolean>,
    private val speaker: Mutex, private val changed: () -> Unit
) {
    private val kinds = listOf(AlertKind.GIFT, AlertKind.FOLLOW, AlertKind.SUBSCRIBE, AlertKind.GUEST)
    private val lock = Mutex()
    private var incoming: Pending? = null
    private class Pending(val id: String, val kind: AlertKind, val data: ByteArray, var offset: Int = 0)

    suspend fun send(id: String, k: AlertKind, name: String, file: File, request: suspend (Control) -> Control): Control = withContext(Dispatchers.IO) {
        require(file.length() in 1..20L * 1024 * 1024) { "Select a sound up to 20 MB" }
        val p = platform.decode(file)
        require(p.rate in 8000..96000 && p.channels in 1..2 && p.frames > 0) { "Choose mono or stereo audio" }
        val data = Pcm(p.samples.copyOf(minOf(p.samples.size, p.rate * p.channels * SoundPrep.MAX_SECONDS)), p.rate, p.channels).wav()
        val key = UUID.randomUUID().toString()
        val start = Control(id, "begin", kind = k, value = data.size, upload = key)
        request(start)
        for (offset in data.indices step 196608) {
            val bytes = data.copyOfRange(offset, minOf(offset + 196608, data.size))
            request(start.copy(action = "part", value = offset, text = Crypto.b64(bytes)))
        }
        request(start.copy(action = "install", text = name.take(80)))
    }

    suspend fun apply(c: Control, selected: () -> Boolean): Control = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!selected()) throw PeerError("Phone changed")
            val k = c.kind ?: AlertKind.GIFT
            require(k in kinds)
            val r = config().rule(k)
            when (c.action) {
                "sounds" -> Unit
                "mute" -> mute.value = c.value == 1
                "volume" -> {
                    require(c.value in 0..100)
                    save { it.with(k, it.rule(k).copy(volume = c.value)) }
                }
                "test" -> {
                    if (mute.value || !library.exists(r.sound) || r.sound.isEmpty()) throw PeerError("Unmute and choose a sound first")
                    if (!speaker.tryLock()) throw PeerError("Audio busy. Try again shortly")
                    try { withTimeout(11000) { platform.play(SoundJob(k, r.sound, r.volume, false, null)) } }
                    finally { speaker.unlock() }
                }
                "begin" -> {
                    require(c.value in 46..3840044 && c.upload.length == 36)
                    incoming = Pending(c.upload, k, ByteArray(c.value))
                }
                "part", "install" -> {
                    val p = incoming?.takeIf { it.id == c.upload && it.kind == k } ?: throw PeerError("Upload interrupted")
                    if (c.action == "part") {
                        val bytes = Crypto.unb64(c.text)
                        require(c.value == p.offset && bytes.size in 1..196608 && p.offset + bytes.size <= p.data.size)
                        bytes.copyInto(p.data, p.offset)
                        p.offset += bytes.size
                    } else {
                        incoming = null
                        require(p.offset == p.data.size && c.text.length <= 80)
                        val header = java.nio.ByteBuffer.wrap(p.data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        require(header.getInt(16) == 16 && header.getInt(40) == p.data.size - 44)
                        val pcm = Pcm.fromWav(p.data)
                        require(pcm.rate in 8000..96000 && pcm.channels in 1..2 && pcm.frames in 1..pcm.rate * 10)
                        val path = library.add(c.text, pcm)
                        try {
                            val checked = Pcm.fromWav(File(path.removePrefix("file:")).readBytes())
                            require(checked.frames > 0 && selected())
                            save { it.withSound(k, path) }
                        } catch (e: Exception) { library.delete(path); throw e }
                        changed()
                    }
                }
                else -> throw PeerError("Unknown sound action")
            }
            val current = config()
            Control(c.target, "ok", muted = mute.value, sounds = kinds.associateWith {
                val rule = current.rule(it)
                RemoteSound(SoundLibrary.name(rule.sound), rule.volume, rule.enabled)
            })
        }
    }
}
