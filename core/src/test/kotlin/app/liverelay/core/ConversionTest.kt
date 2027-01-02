package app.liverelay.core

import app.liverelay.core.donations.*
import app.liverelay.core.team.TeamBook
import app.liverelay.db.Donation
import kotlinx.coroutines.*
import kotlin.test.*

class ConversionTest {
    private fun gift(key: String, name: String, cents: Long, currency: String = "MYR") =
        Donation(key, T0, name, "", cents, currency, 0, "")
    private val rm = gift("a", "Siti", 5000)
    private val day = rm.dayUtc()
    private val usd = gift("b", "Siti", 2000, "USD")
    private val idr = gift("c", "Budi", 10000000, "IDR")
    private val quote = RinggitRate("USD", day, "4.30", day, T0)
    private val rp = quote.copy(currency = "IDR", price = "0.00027")
    private val rates = DonationBook(listOf(quote, rp).associateBy { it.id })

    @Test fun sameSenderDifferentCurrencies() {
        val rows = listOf(rm, usd, idr, rm.copy(key = "d", test = 1), gift("e", "Ali", 10000))
        val page = DonationPage(live = rows, book = rates)
        assertEquals(4, page.count)
        assertEquals(26300L, page.total.myr)
        assertEquals("Ali", page.largest?.name)
        assertEquals(usd, DonationPage(live = rows.take(3), book = rates).largest)
        val top = Donations.top(rows, rates)
        assertEquals(listOf("Siti", "Ali", "Budi"), top.map { it.name })
        assertEquals(13600L, top.first().total.myr)
        assertEquals(2, top.first().count)
        assertEquals(2700L, top.last().total.myr)
        assertEquals("RM 50.00", rates.total(listOf(rm)).label)
        assertEquals("Pending", DonationBook().total(listOf(rm, usd)).label)
        assertEquals(1L, quote.copy(price = "0.5").convert(1))
        assertFalse(quote.copy(price = "-1").valid())
        assertNull(rates.cached("USD", "2020-01-01"))
    }

    @Test fun retryCacheSyncIgnoresLegacyLinks() = runBlocking {
        val db = memoryStore()
        val other = memoryStore("other")
        val book = TeamBook(db, this)
        val peer = TeamBook(other, this)
        var calls = 0
        val worker = RateWorker(db, book, RateSource { _, _ -> if (++calls == 2) quote else null })
        worker.resolve("USD", day)
        assertNull(book.donationBook.value.value(usd))
        worker.resolve("USD", day)
        worker.resolve("USD", day)
        assertEquals(2, calls)
        val tomorrow = usd.copy(at = T0 + 86400000)
        worker.resolve("USD", tomorrow.dayUtc())
        assertEquals(8600L, book.donationBook.value.value(tomorrow))
        assertNull(book.donationBook.value.cached("USD", usd.copy(at = T0 + 9 * 86400000L).dayUtc()))
        db.update { it.putShared("DONOR_LINK", rm.key, "viewer1", T0) }
        assertTrue(TeamBook(db, this).records().none { it.kind == "DONOR_LINK" })
        peer.take(book.records() + app.liverelay.core.team.Shared("DONOR_LINK", usd.key, T0, "viewer2"), false)
        assertTrue(peer.records().none { it.kind == "DONOR_LINK" })
        val synced = peer.donationBook.value
        assertEquals(8600L, synced.value(usd))
        val page = DonationPage(book = synced, history = listOf(rm, usd))
        assertEquals(2, Donations.top(page.history, synced).single().count)
        coroutineContext.job.children.toList().joinAll()
        assertEquals(synced.rates, TeamBook(other, this).donationBook.value.rates)
        db.close()
        other.close()
    }
}
