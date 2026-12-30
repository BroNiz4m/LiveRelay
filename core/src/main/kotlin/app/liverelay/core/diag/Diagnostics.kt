package app.liverelay.core.diag

import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Level { INFO, WARN, ERROR }
data class LogLine(val at: Long, val level: Level, val tag: String, val message: String) {
    override fun toString() = "${Instant.ofEpochMilli(at)} ${level.name.padEnd(5)} [$tag] $message"
}

/** Real counters only: every number shown in Diagnostics comes from here or from the database. */
class Diagnostics(private val dir: File?, private val clock: () -> Long = System::currentTimeMillis) {
    val received = AtomicLong(); val stored = AtomicLong(); val duplicates = AtomicLong(); val decodeErrors = AtomicLong()
    val collisions = AtomicLong(); val connects = AtomicLong(); val reconnects = AtomicLong(); val signRequests = AtomicLong()
    val ignoredTypes = ConcurrentHashMap<String, Long>()
    /** Receive time minus TikTok's timestamp for the last event. Includes any clock difference. */
    @Volatile var lastDelayMs: Long? = null
    @Volatile var lastEventAt: Long? = null

    private val seconds = LongArray(300); private val stamps = LongArray(300)
    @Synchronized fun countReceived(n: Int) {
        received.addAndGet(n.toLong())
        val s = clock() / 1000; val i = (s % 300).toInt()
        if (stamps[i] != s) { stamps[i] = s; seconds[i] = 0 }
        seconds[i] += n.toLong()
    }
    /** Average events per second over the last [window] seconds. */
    @Synchronized fun rate(window: Int): Double {
        val now = clock() / 1000
        return (0 until 300).sumOf { if (stamps[it] > now - window && stamps[it] <= now) seconds[it] else 0L }.toDouble() / window
    }

    private val lines = ArrayDeque<LogLine>()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision

    fun info(tag: String, m: String) = log(Level.INFO, tag, m)
    fun warn(tag: String, m: String) = log(Level.WARN, tag, m)
    fun error(tag: String, m: String) = log(Level.ERROR, tag, m)

    @Synchronized private fun log(level: Level, tag: String, message: String) {
        val line = LogLine(clock(), level, tag, redact(message))
        lines.addLast(line); while (lines.size > 2000) lines.removeFirst()
        dir?.let { d ->
            try {
                d.mkdirs()
                val f = File(d, "liverelay.log")
                if (f.length() > MAX_FILE) {
                    File(d, "liverelay.9.log").delete()
                    for (i in 8 downTo 1) File(d, "liverelay.$i.log").renameTo(File(d, "liverelay.${i + 1}.log"))
                    f.renameTo(File(d, "liverelay.1.log"))
                }
                f.appendText("$line\n")
            } catch (_: Exception) { /* logging must never stop monitoring */ }
        }
        _revision.value++
    }
    @Synchronized fun recent(limit: Int = 500): List<LogLine> = lines.takeLast(limit)

    /** Text report for support. Everything passes through [redact] again, including the header. */
    fun export(header: Map<String, String>): String = buildString {
        appendLine("LiveRelay diagnostics ${Instant.ofEpochMilli(clock())}")
        header.forEach { (k, v) -> appendLine(redact("$k: $v")) }
        appendLine("received=$received stored=$stored duplicates=$duplicates decodeErrors=$decodeErrors collisions=$collisions")
        appendLine("connects=$connects reconnects=$reconnects signRequests=$signRequests")
        appendLine("ignored message types: ${ignoredTypes.entries.sortedByDescending { it.value }.joinToString { "${it.key}=${it.value}" }}")
        appendLine("---")
        val files = dir?.listFiles { f -> f.name.endsWith(".log") }?.sortedByDescending { it.name.removePrefix("liverelay.").removeSuffix(".log").toIntOrNull() ?: 0 }
        if (files.isNullOrEmpty()) recent(2000).forEach { appendLine(it) } else files.forEach { append(redact(it.readText())) }
    }

    companion object {
        const val MAX_FILE = 5L * 1024 * 1024
        private val SECRETS = listOf(
            Regex("""(?i)(api[_-]?key|x-api-key|secret|token|authorization|cookie|sessionid|ttwid|mstoken|signature|x-bogus|x-gnarly)(["']?\s*[=:]\s*["']?)[^\s"'&,;]+"""),
        )
        private val IP = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
        private val HOME = Regex("""(?i)([a-z]:[\\/]Users[\\/]|/home/|/Users/)[^\\/\s]+""")
        fun redact(s: String): String {
            var r = s
            for (p in SECRETS) r = p.replace(r) { it.groupValues[1] + it.groupValues[2] + "[redacted]" }
            return HOME.replace(IP.replace(r, "[ip]")) { it.groupValues[1] + "[user]" }
        }
    }
}
