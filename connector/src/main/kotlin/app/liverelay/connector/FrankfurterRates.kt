package app.liverelay.connector

import app.liverelay.core.donations.RateSource
import app.liverelay.core.donations.RinggitRate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Dedicated client. No donor metadata, credentials, transaction identifiers or amounts. */
class FrankfurterRates : RateSource {
    private val client = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).followRedirects(false).build()
    override suspend fun fetch(currency: String, day: String): RinggitRate? = runInterruptible(Dispatchers.IO) {
        require(currency.matches(Regex("[A-Z]{3}")) && LocalDate.parse(day).toString() == day)
        val request = Request.Builder().url("https://api.frankfurter.dev/v2/rate/$currency/MYR?date=$day").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else parse(response.peekBody(4096).string(), currency, day)
        }
    }

    internal fun parse(body: String, currency: String, day: String): RinggitRate? {
        val json = Json.parseToJsonElement(body).jsonObject
        fun field(name: String) = json[name]?.jsonPrimitive?.content.orEmpty()
        if (field("base") != currency || field("quote") != "MYR") return null
        return RinggitRate(currency, day, field("rate"), field("date"), System.currentTimeMillis()).takeIf { it.valid() }
    }
}
