package app.liverelay.android

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.*

/** The switch for comments on the screen, in the panel one pulls down from the top. The same switch as in the app and on the PC. */
class ChatTile : TileService() {
    private var work: Job? = null
    override fun onStartListening() { val c = app.core; if (c == null) { qsTile?.apply { state = Tile.STATE_UNAVAILABLE; updateTile() }; return }
        work?.cancel(); work = app.scope.launch(Dispatchers.Main) { c.chatOn.collect { on -> qsTile?.apply { state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; label = "Comments"; if (Build.VERSION.SDK_INT >= 29) subtitle = if (on) "On screen" else "Off"; updateTile() } } } }
    override fun onStopListening() { work?.cancel(); work = null }
    override fun onClick() { app.core?.let { it.setChat(!it.chatOn.value) } }
}
