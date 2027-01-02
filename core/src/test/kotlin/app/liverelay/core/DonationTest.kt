package app.liverelay.core

import app.liverelay.core.alerts.*
import app.liverelay.core.donations.*
import app.liverelay.db.Donation
import kotlin.random.Random
import kotlin.test.*

class DonationTest {
    @Test fun selectiveDeletionIsLocalAndProtectsRealDonations() {
        val st = memoryStore()
        val other = memoryStore()
        val real = d("real", T0)
        val test = d("test", T0, test = true)
        val changed = test.copy(key = "changed")
        val later = test.copy(key = "later")
        listOf(real, test, changed, later).forEach { st.addDonation(it); other.addDonation(it) }
        st.setDonationTest(changed.key, false)
        assertFalse(st.deleteDonation(changed))
        assertEquals(1L, st.clearDonationTests(setOf("test", "real", "changed")))
        assertEquals(setOf("real", "changed", "later"), st.donations().map { it.key }.toSet())
        assertTrue(st.deleteDonation(later))
        assertFalse(st.deleteDonation(later))
        assertEquals(2, st.donations().size)
        assertTrue(st.deleteDonation(real))
        assertEquals("changed", st.donations().single().key)
        assertEquals(4, other.donations().size)
    }

    private fun d(key: String, at: Long, rm: Long = 1_000, name: String = "Ali", cur: String = "MYR", test: Boolean = false, message: String = "") = Donation(key, at, name, message, rm, cur, if (test) 1 else 0, "")

    @Test fun `amounts are read however they are written`() {
        for ((raw, cur, want) in listOf(Triple("10", "MYR", 1_000L), Triple("10.5", "MYR", 1_050L), Triple("10.50", "MYR", 1_050L), Triple("RM 5", "MYR", 500L), Triple("1,250.00", "MYR", 125_000L), Triple("1.250,00", "MYR", 125_000L), Triple("1,250", "MYR", 125_000L), Triple("10.000", "MYR", 1_000L), Triple("25.000", "IDR", 2_500_000L), Triple("Rp1.250.000", "IDR", 125_000_000L), Triple("25000", "IDR", 2_500_000L), Triple("0.01", "MYR", 1L), Triple(" 7 ", "USD", 700L)))
            assertEquals(want, Donations.cents(raw, cur), "$raw $cur")
        for (raw in listOf("", "abc", "0", "0.00", "-5", ".", ",", "99999999999999999999")) assertNull(Donations.cents(raw, "MYR"), raw)
        val r = Random(3); repeat(20_000) { Donations.cents(String(CharArray(r.nextInt(12)) { "0123456789.,- RMx"[r.nextInt(17)] }), if (it % 2 == 0) "MYR" else "IDR")?.let { c -> assertTrue(c >= 0) } }
        assertEquals(listOf("RM600", "RM12.50", "Rp25,000", "USD 12"), listOf(Donations.short(60_000, "MYR"), Donations.short(1_250, "MYR"), Donations.short(2_500_000, "IDR"), Donations.short(1_200, "USD"))); assertEquals(listOf("RM 10.00", "RM 1,250.05", "Rp 25,000", "USD 12.00"), listOf(Donations.money(1_000, "MYR"), Donations.money(125_005, "MYR"), Donations.money(2_500_000, "IDR"), Donations.money(1_200, "USD")))
        assertEquals(listOf("MYR", "MYR", "MYR", "IDR", "USD", "IDR"), listOf(Donations.currency("RM"), Donations.currency(""), Donations.currency(" myr "), Donations.currency("Rp"), Donations.currency("usd"), Donations.currency("", "idr")))
    }
    @Test fun `viewers do not get to read bad words, links and phone numbers`() {
        val l = DonationLook(words = listOf("noob", "Si Kecik")); fun c(s: String) = Donations.clean(s, l)
        for (s in listOf("babi", "BABI!!", "b4b1", "baaabiii", "B\u0041BI", "\uD835\uDCEB\uD835\uDCEA\uD835\uDCEB\uD835\uDCF2", "fuck", "NOOB", "n00b")) assertEquals("hai ••• bang", c("hai $s bang"), s)
        for (s in listOf("https://x.example/abc?d=1", "www.scam.com", "bit.ly/3xYz", "t.me/abc", "0123456789", "+60 12-345 6789", "012-3456789")) assertEquals("tekan ••• sekarang", c("tekan $s sekarang"), s)
        for (s in listOf("terbaik bang, main elok-elok!", "main 737373737 (2001)", "RM10.50 untuk abang", "sialkan? tak", "Assalamualaikum. Saya dari Kelantan", "jom main ml...ok", "\uD83D\uDD25\uD83D\uDD25", "ياسمين")) assertEquals(s.replace("sialkan", c("sialkan")), c(s), s)
        assertEquals("babi https://a.com", Donations.clean(" babi   https://a.com ", l.copy(hide = false))); assertEquals("", c("  "))
    }
    @Test fun `the address given to Sociabuzz does not contain the key`() {
        val s = DonationSetup("https://relay.example.workers.dev/", Donations.newKey(), "streamer"); assertFalse(s.key in s.webhook); assertTrue(s.webhook.matches(Regex("https://relay\\.example\\.workers\\.dev/v1/sociabuzz/[0-9a-f]{64}")))
        assertEquals(s, Donations.fromCode(" ${Donations.code(s)}\n")); for (x in listOf("", "LRSB1.", "LRSB1.abc", "LR1.xyz", Donations.code(s).dropLast(9), Donations.code(s.copy(url = "http://a")), Donations.code(s.copy(key = "x")))) assertNull(Donations.fromCode(x), x)
    }
    @Test fun `a donation is stored once and finds its LIVE by its time`() { val st = memoryStore()
        val a = st.openSession("7300000000000000001", "streamer", liveStartedAt = T0); st.setStatus(a, "ENDED", T0 + 3_600_000)
        assertTrue(st.addDonation(d("k1", T0 + 60_000))); assertFalse(st.addDonation(d("k1", T0 + 60_000, 9_999)), "the same one again"); st.addDonation(d("k2", T0 + 3_600_001)); st.addDonation(d("k3", T0 + 120_000, test = true))
        val r = st.donationTime(st.session(a)!!, false); assertEquals(listOf("k3", "k1"), st.donations().filter { it.at in r }.map { it.key }); assertEquals(1_000, st.donations().first { it.key == "k1" }.cents)
        val b = st.openSession("7300000000000000002", "streamer", liveStartedAt = T0 + 9_000_000); assertEquals(Long.MAX_VALUE, st.donationTime(st.session(b)!!, true).last); assertTrue(st.donationTime(st.session(b)!!, false).last < Long.MAX_VALUE, "recording stopped before the end")
        val page = DonationPage(a, listOf(d("1", 1), d("2", 2, 5_000, "ALI "), d("3", 3, 2_000, "Siti"), d("4", 4, 9_999, "Test", test = true), d("5", 5, 1_200_000, "Budi", "IDR"))); assertEquals(4, page.count); assertEquals(listOf("MYR" to 8_000L, "IDR" to 1_200_000L), page.sums); assertEquals("2", page.largest!!.key)
        assertEquals(listOf("Ali" to 6_000L, "Siti" to 2_000L, "Budi" to 1_200_000L), Donations.top(page.live).map { it.name to it.sums.single().second }); assertEquals(listOf(2, 1, 1), Donations.top(page.live).map { it.count })
        st.setDonationTest("k3", false); assertEquals(0, st.donations().first { it.key == "k3" }.test); st.deleteAllSessions(); assertEquals(3, st.donations().size, "donations stay"); st.deleteDonations(); assertTrue(st.donations().isEmpty())
    }
    @Test fun `only safe addresses are taken for voice and video`() { fun m(u: String, k: String = "video") = DonationMedia(k, u)
        assertEquals("dQw4w9WgXcQ", m("https://www.youtube.com/watch?app=desktop&v=dQw4w9WgXcQ&t=5").youTube); for (u in listOf("https://youtu.be/dQw4w9WgXcQ?si=x", "https://m.youtube.com/shorts/dQw4w9WgXcQ", "https://www.youtube.com/embed/dQw4w9WgXcQ")) assertEquals("dQw4w9WgXcQ", m(u).youTube, u)
        for (u in listOf("https://evil.example/youtu.be/dQw4w9WgXcQ", "https://youtube.com.evil.example/watch?v=dQw4w9WgXcQ", "https://www.youtube.com/watch?v=short")) assertNull(m(u).youTube, u)
        assertTrue(m("https://cdn.example/a.MP4?x=1").embeds); assertFalse(m("https://www.tiktok.com/@a/video/1").embeds); assertFalse(m("https://cdn.example/a.mp4", "voice").embeds)
        for (u in listOf("http://a.example/a.mp3", "javascript:alert(1)", "https://a.example/\"onload=", "https://a.example/a b", "https://a.example/" + "a".repeat(1_000), "file:///etc/passwd")) assertFalse(m(u, "voice").valid, u); assertFalse(m("https://a.example/a.mp3", "page").valid)
        val l = listOf(m("https://a.example/a.mp3", "voice"), m("https://youtu.be/dQw4w9WgXcQ")); assertEquals(l, DonationMedia.decode(DonationMedia.encode(l))); for (x in listOf("", "x", "[{}]", """[{"kind":"voice","url":"file:///a"}]""")) assertTrue(DonationMedia.decode(x).isEmpty(), x)
    }
}
