package app.liverelay.connector

import app.liverelay.core.monitor.ConnectorException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import kotlin.test.Test

/** Opt-in check against the real tiktok.com: only asks whether an account is live. Never joins a LIVE. */
@EnabledIfEnvironmentVariable(named = "LIVERELAY_PROBE", matches = ".+")
class RealLookupProbe {
    @Test fun lookup() = runBlocking {
        for (name in System.getenv("LIVERELAY_PROBE").split(',')) {
            val r = try { TikTokConnector().lookup(name).toString() } catch (e: ConnectorException) { "FAILED ${e.kind}: ${e.message}" }
            println("PROBE $name -> $r")
        }
    }
}
