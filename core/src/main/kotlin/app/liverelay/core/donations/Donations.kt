package app.liverelay.core.donations

import app.liverelay.core.model.LiveJson
import app.liverelay.core.recovery.Crypto
import app.liverelay.db.Donation
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.text.Normalizer

/**
 * The connection to the streamer's Sociabuzz. [url] is the relay on the streamer's own Cloudflare account. [key] is the
 * secret of these apps: with it donations can be read. Sociabuzz only gets [webhook], from which it cannot be found out.
 */
@Serializable data class DonationSetup(val url: String = "", val key: String = "",
    /** TikTok username of the person who gets the donations. They are counted for this person's LIVEs only. */
    val streamer: String = "") {
    val ready get() = url.isNotBlank() && key.length == 64
    val webhook: String get() = Donations.address(url, key)
}

/** Only what decides about the announcement. Its sound and whether it appears at all are an [app.liverelay.core.alerts.AlertRule]. */
@Serializable data class DonationLook(val minCents: Long = 0, val seconds: Int = 8, val message: Boolean = true, val hide: Boolean = true, val words: List<String> = emptyList(),
    val picture: DonationPicture = DonationPicture.AUTO,
    /** File of the streamer's own picture, used with [DonationPicture.OWN]. */
    val own: String = "",
    val color: DonationColor = DonationColor.YELLOW,
    /** How far down it stands on a phone held upright: 0 is the top, 1 the bottom. Sideways it is always at the top. */
    val place: Float = 0.3f,
    /** Voice messages are played after the opening sound. */
    val voice: Boolean = true)
@Serializable enum class DonationPicture(val label: String) { AUTO("Automatic"), BOY("Boy with a heart"), WORDS("Thank you"), OWN("Own picture"), NONE("No picture") }
@Serializable enum class DonationColor(val label: String, val rgb: Long) { YELLOW("Yellow", 0xFFFFE23D), BLUE("Light blue", 0xFF8FC4FF), WHITE("White", 0xFFFFFFFF) }

/** Something the supporter sent along: a voice message or a video. */
@Serializable data class DonationMedia(val kind: String, val url: String) {
    val isVideo get() = kind == VIDEO
    /** The number of a YouTube video, or null when it is something else. */
    val youTube: String? get() = YOUTUBE.find(url)?.groupValues?.get(1)
    /** Can be shown above the game. TikTok and Instagram only let their own pages play a video. */
    val embeds get() = isVideo && (youTube != null || FILE.containsMatchIn(url))
    val valid get() = (kind == VIDEO || kind == VOICE) && url.startsWith("https://") && url.length <= 1_000 && url.none { it.isWhitespace() || it in "\"'<>\\" }
    companion object {
        const val VIDEO = "video"; const val VOICE = "voice"
        private val YOUTUBE = Regex("""^https://(?:[\w-]+\.)*(?:youtube\.com/(?:watch\?(?:[^#]*&)?v=|shorts/|embed/|live/)|youtu\.be/)([\w-]{11})(?![\w-])""")
        private val FILE = Regex("""\.(?:mp4|webm|m4v|mov)(?:[?#]|$)""", RegexOption.IGNORE_CASE)
        fun encode(l: List<DonationMedia>) = if (l.isEmpty()) "" else LiveJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(serializer()), l)
        fun decode(s: String): List<DonationMedia> = if (s.isEmpty()) emptyList() else runCatching { LiveJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(serializer()), s) }.getOrDefault(emptyList()).filter { it.valid }.take(4)
    }
}
val Donation.sent: List<DonationMedia> get() = DonationMedia.decode(media)

/** The donation that is being announced on the screen of the LIVE. [video] plays in it. */
data class DonationCard(val id: String, val name: String, val amount: String, val message: String, val test: Boolean = false, val media: List<DonationMedia> = emptyList(), val video: DonationMedia? = null)

data class Donor(val name: String, val count: Int, val sums: List<Pair<String, Long>>, val total: MoneyTotal, val last: Long, val id: String)

/** What the page Sociabuzz shows. [live] belongs to the LIVE on screen, [outside] to no recorded LIVE of this streamer. Newest first. */
data class DonationPage(val sessionId: String? = null, val live: List<Donation> = emptyList(), val outside: List<Donation> = emptyList(), val top: List<Donor> = emptyList(), val topEver: List<Donor> = emptyList(), val loaded: Boolean = false,
    val book: DonationBook = DonationBook(), val history: List<Donation> = emptyList()) {
    private val real = live.filter { it.test == 0L }
    val count = real.size
    val total = book.total(real)
    val sums get() = total.breakdown
    val largest = real.filter { book.value(it) != null }.maxByOrNull { book.value(it)!! }
    fun linked(user: String) = history.filter { it.test == 0L && book.links[it.key] == user }
}

object Donations {
    const val RM = "MYR"
    private const val CODE = "LRSB1."

    fun newKey() = Crypto.random(32).joinToString("") { "%02x".format(it) }
    fun address(url: String, key: String) = url.trim().trimEnd('/') + "/v1/sociabuzz/" + MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Everything another app needs, to be pasted there. Whoever has it can read the donations. */
    fun code(s: DonationSetup) = CODE + Crypto.b64(LiveJson.encodeToString(DonationSetup.serializer(), s).toByteArray())
    fun fromCode(text: String): DonationSetup? = runCatching { LiveJson.decodeFromString(DonationSetup.serializer(), Crypto.unb64(text.trim().removePrefix(CODE)).toString(Charsets.UTF_8)) }.getOrNull()?.takeIf { text.trim().startsWith(CODE) && valid(it) }
    fun valid(s: DonationSetup) = s.url.startsWith("https://") && s.url.length < 300 && s.key.matches(Regex("[0-9a-f]{64}"))

    fun currency(raw: String, instead: String = ""): String = when (val c = raw.trim().uppercase().ifEmpty { instead.trim().uppercase() }) { "RM", "" -> RM; "RP" -> "IDR"; else -> c.take(5) }

    /**
     * "10", "10.50", "1,250.00", "RM 5" and, for rupiah, "25.000", as hundredths. Null when there is no amount above zero.
     * Sociabuzz does not say how it writes amounts, so every usual way is understood.
     */
    fun cents(raw: String, currency: String): Long? {
        var s = raw.filter { it.isDigit() || it == '.' || it == ',' || it == '-' }.trim('.', ','); if (s.isEmpty() || '-' in s) return null
        val dot = s.lastIndexOf('.'); val comma = s.lastIndexOf(','); val last = maxOf(dot, comma)
        val decimals = when { last < 0 -> false
            // Both signs: the later one starts the decimals. The same sign twice only groups thousands.
            dot >= 0 && comma >= 0 -> true; s.count { it == s[last] } > 1 -> false
            else -> s.length - last - 1 != 3 || s[last] == '.' && currency != "IDR" }
        s = if (decimals) s.take(last).filter(Char::isDigit) + "." + s.drop(last + 1) else s.filter(Char::isDigit)
        return s.toBigDecimalOrNull()?.movePointRight(2)?.setScale(0, RoundingMode.HALF_UP)?.takeIf { it > BigDecimal.ZERO && it < BigDecimal("1000000000000") }?.toLong()
    }

    /** "RM 10.00", "Rp 25,000", "USD 12.00". */
    fun money(cents: Long, currency: String): String { val whole = "%,d".format(java.util.Locale.ROOT, cents / 100); val rest = cents % 100
        return when (currency) { RM -> "RM $whole.${"%02d".format(rest)}"; "IDR" -> "Rp $whole" + if (rest == 0L) "" else ".${"%02d".format(rest)}"; else -> "$currency $whole.${"%02d".format(rest)}" } }

    /** For the screen of the LIVE, where every letter counts: RM600, RM12.50. */
    fun short(cents: Long, currency: String) = money(cents, currency).removeSuffix(".00").let { if (currency == RM || currency == "IDR") it.replaceFirst(" ", "") else it }

    fun sums(l: List<Donation>): List<Pair<String, Long>> = l.groupBy { it.currency }.map { (c, d) -> c to d.sumOf { it.cents } }.sortedWith(compareBy<Pair<String, Long>> { it.first != RM }.thenByDescending { it.second })

    fun donorId(d: Donation, book: DonationBook) =
        book.links[d.key]?.let { "viewer:$it" } ?: "name:" + d.name.trim().lowercase()

    /** Explicit links override the historical display-name grouping. Never infer a TikTok ID from a donor name. */
    fun top(l: List<Donation>, book: DonationBook = DonationBook()): List<Donor> =
        l.filter { it.test == 0L }.groupBy { donorId(it, book) }.map { (id, rows) ->
            val total = book.total(rows)
            Donor(rows.first().name, rows.size, total.breakdown, total, rows.maxOf { it.at }, id)
        }.sortedWith(compareByDescending<Donor> { it.total.myr }.thenByDescending { it.count }
            .thenBy { it.last }.thenBy { it.id })

    // ------------------------------------------------------------------ what viewers may see

    private val LINK = Regex("""(?i)\b(?:https?://|www\.)\S+|\b[\w-]+(?:\.[\w-]+)*\.(?:com|net|org|my|co|me|gg|tv|io|xyz|link|shop|site|online|app|info|id|sg|ly|cc|bet|vip|club|top)\b(?:/\S*)?""")
    private val PHONE = Regex("""(?<!\d)(?:\+?6?0)[- ]?1\d[- ]?\d{3,4}[- ]?\d{4}(?!\d)""")
    /** A beginning; the streamer adds more on the page. */
    private val WORDS = listOf("babi", "sial", "sialan", "bodoh", "bangang", "anjing", "celaka", "haramjadah", "puki", "pukimak", "kimak", "pepek", "butoh", "pantat", "lancau", "jubo", "jubur", "sundal", "kontol", "memek", "ngentot", "bangsat", "keling", "cibai", "fuck", "fucker", "fucking", "motherfucker", "shit", "bitch", "cunt", "dick", "pussy", "nigger", "nigga", "faggot", "whore", "slut")

    /** The word as it is meant: "B4b1!!", "baaabi" and fancy letters are all "babi". */
    private fun plain(w: String): String { val s = Normalizer.normalize(w, Normalizer.Form.NFKC).lowercase().map { when (it) { '0' -> 'o'; '1', '!' -> 'i'; '3' -> 'e'; '4', '@' -> 'a'; '5', '$' -> 's'; else -> it } }.filter { it.isLetter() }; return s.filterIndexed { i, c -> i == 0 || s[i - 1] != c }.joinToString("") }
    private val PLAIN = WORDS.mapTo(HashSet(), ::plain)

    /** The text for the screen of the LIVE. A bad word is replaced, the rest stays readable. */
    fun clean(text: String, look: DonationLook): String { val t = text.replace(Regex("""\s+"""), " ").trim(); if (!look.hide) return t
        val own = look.words.mapNotNullTo(HashSet()) { w -> plain(w).ifEmpty { null } }
        return t.replace(LINK, "•••").replace(PHONE, "•••").split(' ').joinToString(" ") { w -> val p = plain(w); if (p.isNotEmpty() && (p in PLAIN || p in own || own.any { it.length >= 5 && it in p } || PLAIN.any { it.length >= 6 && it in p })) "•••" else w } }
}
