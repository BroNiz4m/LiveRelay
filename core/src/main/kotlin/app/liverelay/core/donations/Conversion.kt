package app.liverelay.core.donations

import app.liverelay.core.store.LiveStore
import app.liverelay.core.team.TeamBook
import app.liverelay.db.Donation
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Rates are per original currency unit, never net proceeds after platform fees. */
@Serializable data class RinggitRate(val currency: String, val day: String, val price: String,
    val quoted: String, val fetched: Long, val source: String = "Frankfurter") {
    val id get() = "$currency:$day"
    fun valid() = runCatching {
        currency.matches(Regex("[A-Z]{3}")) && currency != Donations.RM && source == "Frankfurter" &&
            fetched > 0 && price.length <= 32 && price.matches(Regex("[0-9]+([.][0-9]+)?")) &&
            BigDecimal(price) in BigDecimal("0.000000001")..BigDecimal("10000") &&
            LocalDate.parse(day).toEpochDay() - LocalDate.parse(quoted).toEpochDay() in 0L..7L
    }.getOrDefault(false)
    fun convert(cents: Long): Long? = runCatching {
        price.toBigDecimal().multiply(cents.toBigDecimal()).setScale(0, RoundingMode.HALF_UP).longValueExact()
    }.getOrNull()
}

fun Donation.dayUtc(): String = Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC).toLocalDate().toString()

data class DonationBook(val rates: Map<String, RinggitRate> = emptyMap(), val links: Map<String, String> = emptyMap()) {
    fun rate(d: Donation) = rates["${d.currency}:${d.dayUtc()}"]
    fun value(d: Donation): Long? = if (d.currency == Donations.RM) d.cents else rate(d)?.convert(d.cents)
    fun cached(currency: String, day: String): RinggitRate? = rates.values.asSequence()
        .filter { it.currency == currency && it.day <= day }.maxByOrNull { it.quoted }
        ?.copy(day = day)?.takeIf { it.valid() }
}

data class MoneyTotal(val myr: Long?, val foreign: Boolean, val pending: Boolean,
                      val breakdown: List<Pair<String, Long>>, val converted: Map<String, Long?>) {
    val label get() = if (myr == null) "Pending" else
        (if (foreign) "≈ " else "") + Donations.money(myr, Donations.RM)
}

fun DonationBook.total(rows: List<Donation>): MoneyTotal {
    val real = rows.filter { it.test == 0L }
    val sums = Donations.sums(real)
    val converted = real.groupBy { it.currency }.mapValues { (_, list) ->
        var sum = 0L
        for (d in list) {
            val n = value(d) ?: return@mapValues null
            if (n < 0 || n > Long.MAX_VALUE - sum) return@mapValues null
            sum += n
        }
        sum
    }
    val total = converted.values.fold(0L as Long?) { a, b ->
        if (a == null || b == null || Long.MAX_VALUE - a < b) null else a + b
    }
    return MoneyTotal(total, sums.any { it.first != Donations.RM }, total == null, sums, converted)
}

fun interface RateSource { suspend fun fetch(currency: String, day: String): RinggitRate? }

/** Only currency codes and UTC dates leave the device. A single lookup covers the whole day.
 * Wait for the original insert to commit, never replay a donation to resolve its amount. */
internal class RateWorker(private val store: LiveStore, private val team: TeamBook, private val source: RateSource) {
    private val next = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var backlog = false
    suspend fun resolve(currency: String, day: String) {
        val id = "$currency:$day"
        if (id in team.donationBook.value.rates || currency == Donations.RM || !currency.matches(Regex("[A-Z]{3}"))) return
        val rate = try { source.fetch(currency, day) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        val result = rate?.takeIf { it.id == id && it.valid() } ?: team.donationBook.value.cached(currency, day)
        if (result != null) team.saveRate(result)
        else next[id] = store.clock() + 300_000
    }

    suspend fun run() {
        val retry = flow {
            while (true) {
                delay(30_000)
                if (backlog || next.values.any { it <= store.clock() }) emit(Unit)
            }
        }
        merge(store.donationsRevision.map { Unit }, retry).conflate().collect {
            val now = store.clock()
            next.entries.removeIf { it.value <= now }
            val needed = store.donations().asSequence().filter { it.test == 0L && it.currency != Donations.RM }
                .map { it.currency to it.dayUtc() }.distinct()
                .filter { (c, day) -> "$c:$day" !in team.donationBook.value.rates && !next.containsKey("$c:$day") }
                .take(13).toList()
            backlog = needed.size > 12
            for ((c, day) in needed.take(12)) {
                currentCoroutineContext().ensureActive()
                resolve(c, day)
                delay(500)
            }
        }
    }
}
