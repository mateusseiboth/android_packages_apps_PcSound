package org.lineageos.pcsound

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Quick settings tile that turns the Bluetooth speaker mode on or off (#612). */
class SpeakerTileService : TileService() {
    private var scope: CoroutineScope? = null

    override fun onStartListening() {
        BluetoothSpeaker.refresh()
        val listening = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        listening.launch { BluetoothSpeaker.state.collect { show(it) } }
        scope = listening
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
    }

    override fun onClick() = BluetoothSpeaker.toggle(this)

    private fun show(state: SpeakerState) {
        val tile = qsTile ?: return
        tile.state = TILE_STATES.getValue(state.isOn)
        tile.subtitle = getString(SUBTITLES.getValue(state.isBusy))
        tile.updateTile()
    }

    private companion object {
        val TILE_STATES: Map<Boolean, Int> = mapOf(true to Tile.STATE_ACTIVE, false to Tile.STATE_INACTIVE)
        val SUBTITLES: Map<Boolean, Int> = mapOf(true to R.string.speaker_tile_busy, false to R.string.speaker_tile_subtitle)
    }
}
