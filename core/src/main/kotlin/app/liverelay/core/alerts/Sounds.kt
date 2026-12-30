package app.liverelay.core.alerts

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tanh

/** Decoded sound: 16-bit samples, channels interleaved. */
class Pcm(val samples: ShortArray, val rate: Int, val channels: Int) {
    val frames get() = samples.size / channels
    val seconds get() = frames.toDouble() / rate

    fun wav(): ByteArray {
        val data = samples.size * 2; val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
        b.put("data".toByteArray()).putInt(data); samples.forEach { b.putShort(it) }; return b.array()
    }

    companion object {
        /** Reads a WAV file with 16-bit samples. */
        fun fromWav(bytes: ByteArray): Pcm {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN); fun tag(p: Int) = String(bytes, p, 4, Charsets.ISO_8859_1)
            require(bytes.size > 44 && tag(0) == "RIFF" && tag(8) == "WAVE") { "This is not a WAV file" }
            var p = 12; var rate = 0; var ch = 0; var bits = 0
            while (p + 8 <= bytes.size) { val n = b.getInt(p + 4)
                when (tag(p)) {
                    "fmt " -> { ch = b.getShort(p + 10).toInt(); rate = b.getInt(p + 12); bits = b.getShort(p + 22).toInt() }
                    "data" -> { require(bits == 16 && ch in 1..8 && rate > 0) { "This kind of WAV file is not supported" }
                        val len = (if (n < 0) bytes.size - p - 8 else min(n, bytes.size - p - 8)) / (2 * ch) * ch; return Pcm(ShortArray(len) { b.getShort(p + 8 + it * 2) }, rate, ch) }
                }
                if (n < 0) break; p += 8 + n + (n and 1) }
            error("The WAV file holds no sound")
        }
    }
}

/**
 * Makes a sound someone found on the internet usable as an alert: no silence before it, so that it comes together with
 * the pop-up, the same loudness as the others, and a soft end.
 */
object SoundPrep {
    const val MAX_SECONDS = 10
    private const val LOUD = 0.22

    fun prepare(p: Pcm): Pcm {
        val ch = p.channels; val x = FloatArray(p.samples.size) { p.samples[it] / 32768f }; val peak = x.maxOfOrNull { abs(it) } ?: 0f
        require(peak > 0.002f) { "The file holds no sound" }
        fun level(i: Int): Float { var m = 0f; for (c in 0 until ch) m = max(m, abs(x[i * ch + c])); return m }
        // Relative to its own loudest moment: a faint hiss before the sound counts as silence too.
        val begin = (0 until p.frames).first { level(it) > peak * 0.03f }; val end = (p.frames - 1 downTo 0).first { level(it) > peak * 0.01f }
        val from = max(0, begin - p.rate / 100); val n = min(end + 1 - from, MAX_SECONDS * p.rate); val cut = from + n < end
        // The loudest tenth of a second decides, so that short clicks do not make the rest quiet.
        val w = max(1, min(p.rate / 10, n)); var loud = 0.0; var i = from
        while (i + w <= from + n) { var sum = 0.0; for (k in i * ch until (i + w) * ch) sum += x[k].toDouble() * x[k]; loud = max(loud, sqrt(sum / (w * ch))); i += w }
        val gain = min(LOUD / max(loud, 1e-4), 30.0); val fadeIn = min(p.rate / 200, n / 4); val fadeOut = min(if (cut) p.rate else p.rate * 3 / 20, n / 3)
        val out = ShortArray(n * ch) { k -> val f = k / ch; val v = x[from * ch + k] * gain; val a = abs(v)
            val soft = if (a < 0.7) v else sign(v) * (0.7 + 0.25 * tanh((a - 0.7) / 0.25))
            val edge = min(1.0, min((f + 1.0) / max(1, fadeIn), (n - f).toDouble() / max(1, fadeOut))); (soft * edge * 32767).toInt().toShort() }
        return Pcm(out, p.rate, ch)
    }
}

/** The streamer's own sounds, one WAV file each. */
class SoundLibrary(private val dir: File) {
    fun list(): List<String> = dir.listFiles { f -> f.isFile && f.length() > 44 && !f.name.startsWith(".") }.orEmpty().sortedBy { it.nameWithoutExtension.lowercase() }.map { "file:${it.path}" }
    fun exists(sound: String) = File(sound.removePrefix("file:")).isFile
    fun add(name: String, p: Pcm): String {
        dir.mkdirs(); val base = name.substringBeforeLast('.').filter { it.isLetterOrDigit() || it in " _-" }.trim().take(40).ifBlank { "sound" }
        // Never replaces another sound that an alert may be using.
        val f = generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$base.wav" else "$base $it.wav") }.first { !it.exists() }
        val tmp = File(dir, ".${f.name}.tmp"); tmp.writeBytes(SoundPrep.prepare(p).wav()); if (!tmp.renameTo(f)) { tmp.delete(); error("The sound could not be saved") }
        return "file:${f.path}"
    }
    fun delete(sound: String) { val f = File(sound.removePrefix("file:")); if (f.parentFile?.canonicalFile == dir.canonicalFile) f.delete() }
    companion object { fun name(sound: String) = if (sound.isEmpty()) "No sound" else sound.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.') }
}
