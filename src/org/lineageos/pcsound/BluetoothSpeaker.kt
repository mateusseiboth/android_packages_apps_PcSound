package org.lineageos.pcsound

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.SystemProperties
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The Bluetooth speaker switch: [isOn] as last applied, [isBusy] while Bluetooth restarts. */
data class SpeakerState(val isOn: Boolean, val isBusy: Boolean)

/**
 * Bluetooth speaker mode (#612): a phone, tablet or laptop pairs with the PC and plays its sound through it.
 *
 * The device's pc-bt-speaker.rc swaps A2DP source and AVRCP target for A2DP sink and AVRCP controller when
 * [MODE_PROP] is 1 and back when it is 0. The stack reads those properties when the Bluetooth process starts,
 * and the process is killed at every Bluetooth off, so the switch sets the property, waits for init to apply it
 * and restarts Bluetooth. [MODE_PROP] is not persistent: the mode is off after every restart of the PC, unless
 * the person turns on [kept] ("Keep on after restart", off by default). Then [AT_BOOT_PROP] follows the mode, and
 * pc-bt-speaker.rc sets [MODE_PROP] from it when init loads the persistent properties, before system_server starts
 * Bluetooth, so the stack starts as a speaker without a restart.
 */
object BluetoothSpeaker {
    private const val MODE_PROP = "sys.pc.bt.speaker"
    private const val SINK_PROP = "bluetooth.profile.a2dp.sink.enabled"
    private const val SOURCE_PROP = "bluetooth.profile.a2dp.source.enabled"
    private const val KEEP_PROP = "persist.sys.pc.bt.speaker_keep"
    private const val AT_BOOT_PROP = "persist.sys.pc.bt.speaker_at_boot"
    private const val POLL_MS = 200L
    private const val PROPS_TIMEOUT_MS = 3_000L
    private const val STATE_TIMEOUT_MS = 15_000L
    private val DISCOVERABLE_FOR: Duration = Duration.ofMinutes(5)

    private val MODE_VALUES: Map<Boolean, String> = mapOf(true to "1", false to "0")

    // The switch outlives the panel: a restart takes a few seconds and must finish once started.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateFlow = MutableStateFlow(SpeakerState(isOn = readMode(), isBusy = false))

    val state: StateFlow<SpeakerState> = stateFlow

    private val keptFlow = MutableStateFlow(readKept())

    /** "Keep on after restart": the mode comes back on at the next start when it was on. */
    val kept: StateFlow<Boolean> = keptFlow

    fun isOn(): Boolean = readMode()

    /** Re-reads the property: another process (the tile or the panel of another user) may have changed it. */
    fun refresh() {
        keptFlow.value = readKept()
        if (stateFlow.value.isBusy) return
        stateFlow.value = SpeakerState(isOn = readMode(), isBusy = false)
    }

    fun toggle(context: Context) = setOn(context, !readMode())

    fun setKept(on: Boolean) {
        SystemProperties.set(KEEP_PROP, MODE_VALUES.getValue(on))
        saveAtBoot(on && readMode())
        keptFlow.value = readKept()
    }

    fun setOn(context: Context, on: Boolean) {
        if (stateFlow.value.isBusy) return
        stateFlow.value = SpeakerState(isOn = on, isBusy = true)
        val appContext = context.applicationContext
        scope.launch {
            apply(appContext, on)
            stateFlow.value = SpeakerState(isOn = readMode(), isBusy = false)
        }
    }

    private suspend fun apply(context: Context, on: Boolean) {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val wasOff = adapter.state == BluetoothAdapter.STATE_OFF
        SystemProperties.set(MODE_PROP, MODE_VALUES.getValue(on))
        saveAtBoot(on && readKept())
        awaitProfiles(on)
        // Turning the mode off with Bluetooth off: the next start reads the restored properties.
        if (wasOff && !on) return
        restartBluetooth(adapter, wasOff)
        if (!on) return
        makeDiscoverable(adapter)
    }

    // pc-bt-speaker.rc sets the sink property last when turning on and the source property last when turning
    // off: both match only once init ran the whole trigger.
    private suspend fun awaitProfiles(on: Boolean) = awaitCondition(PROPS_TIMEOUT_MS) {
        SystemProperties.getBoolean(SINK_PROP, false) == on && SystemProperties.getBoolean(SOURCE_PROP, true) == !on
    }

    private suspend fun restartBluetooth(adapter: BluetoothAdapter, wasOff: Boolean) {
        if (!wasOff) {
            adapter.disable()
            awaitCondition(STATE_TIMEOUT_MS) { adapter.state == BluetoothAdapter.STATE_OFF }
        }
        adapter.enable()
        awaitCondition(STATE_TIMEOUT_MS) { adapter.state == BluetoothAdapter.STATE_ON }
    }

    // Visible for a few minutes, as Settings does while its Bluetooth page is open; a device that paired once
    // connects again without it.
    private fun makeDiscoverable(adapter: BluetoothAdapter) {
        adapter.setDiscoverableTimeout(DISCOVERABLE_FOR)
        adapter.setScanMode(BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE)
    }

    private suspend fun awaitCondition(timeoutMs: Long, condition: () -> Boolean) {
        withTimeoutOrNull(timeoutMs) {
            while (!condition()) delay(POLL_MS)
        }
    }

    // Only "1" brings the mode back at boot (pc-bt-speaker.rc): written 0 whenever the mode or the option is off.
    private fun saveAtBoot(on: Boolean) = SystemProperties.set(AT_BOOT_PROP, MODE_VALUES.getValue(on))

    private fun readMode(): Boolean = SystemProperties.get(MODE_PROP) == MODE_VALUES.getValue(true)

    private fun readKept(): Boolean = SystemProperties.get(KEEP_PROP) == MODE_VALUES.getValue(true)
}
