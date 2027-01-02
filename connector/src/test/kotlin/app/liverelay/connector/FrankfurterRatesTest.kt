package app.liverelay.connector

import kotlin.test.*

class FrankfurterRatesTest {
    @Test fun decimalRateAndWrongPair() {
        val source = FrankfurterRates()
        val day = "2026-04-01"
        val json = """{"date":"2026-04-01","base":"IDR","quote":"MYR","rate":0.00023765}"""
        assertEquals(2377L, source.parse(json, "IDR", day)?.convert(10000000))
        assertNull(source.parse(json, "USD", day))
        assertNull(source.parse(json.replace("MYR", "SGD"), "IDR", day))
        assertNull(source.parse(json, "IDR", "2026-04-15"))
        assertNull(source.parse(json, "IDR", "2026-03-31"))
    }
}
