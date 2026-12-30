package app.liverelay.android

import android.content.Context
import android.util.Log
import app.liverelay.connector.Endpoints
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** Debug builds can be pointed at the fake LIVE (connector's FakeLive) by writing its address to files/test-server. */
internal fun endpoints(c: Context) = File(c.filesDir, "test-server").takeIf { it.exists() }?.readText()?.trim()?.let { Endpoints(it, it) }.also { testSound(c) } ?: Endpoints()

/** A file at files/test-sound.mp3 is added like a sound the user picks, for devices whose file picker cannot be used in a test. */
private fun testSound(c: Context) { val f = File(c.filesDir, "test-sound.mp3"); val app = c.applicationContext as? App ?: return; if (f.exists()) app.scope.launch { delay(3_000)
    try { val t = System.nanoTime(); Log.i("LiveRelayTest", "sound added: ${app.core!!.addSound(f.name, f)} in ${(System.nanoTime() - t) / 1_000_000} ms") } catch (e: Exception) { Log.e("LiveRelayTest", "sound refused", e) } } }
