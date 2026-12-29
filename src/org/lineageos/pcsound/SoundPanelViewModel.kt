package org.lineageos.pcsound

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.lineageos.pcsound.core.InputDevice
import org.lineageos.pcsound.core.InputKinds
import org.lineageos.pcsound.core.MicGainKeys
import org.lineageos.pcsound.core.MicGains
import org.lineageos.pcsound.core.MuteLevel
import org.lineageos.pcsound.core.OutputGroup
import org.lineageos.pcsound.core.OutputKey
import org.lineageos.pcsound.core.RememberedInput

/** A connected output an app can be sent to. */
data class OutputChoice(val key: OutputKey, val name: String)

/** An app's row: its volume and the output it was sent to (null: the system's output). */
data class AppRow(val app: AppPlayer, val level: MuteLevel, val output: OutputKey?)

/**
 * A microphone the person can pick. [isCallsOnly]: a Bluetooth headset's microphone, which carries sound in calls
 * and meetings only. [gainDb]: its sensitivity, null for an input that has none (Bluetooth, HDMI).
 */
data class InputChoiceRow(
    val device: InputDevice,
    val label: String,
    val isCallsOnly: Boolean,
    val isSelected: Boolean,
    val gainDb: Int?,
)

/** The media volume (the PC's single volume, config_single_volume). */
data class MediaVolume(val value: Int, val max: Int)

@OptIn(ExperimentalCoroutinesApi::class)
class SoundPanelViewModel(application: Application) : AndroidViewModel(application) {
    private val audioManager = application.getSystemService(AudioManager::class.java)
    private val systemOutputs = SystemOutputs(application)
    private val players = AppPlayers(application)
    private val client = AppOutputClient(application.contentResolver)

    private val meter = InputLevelMeter()
    private val pickedInput = MutableStateFlow<RememberedInput?>(null)
    private val gains = MutableStateFlow(MicGains())
    // Slider moves come faster than they need saving: only the latest waiting one is kept.
    private val gainChanges = MutableSharedFlow<Pair<RememberedInput, Int>>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val isTestingState = MutableStateFlow(false)
    private val levels = MutableStateFlow<Map<String, MuteLevel>>(emptyMap())
    private val appOutputs = MutableStateFlow<Map<String, OutputKey>>(emptyMap())
    private val volumeChanges = MutableSharedFlow<Pair<AppPlayer, Int>>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val outputs: StateFlow<List<SystemOutput>> =
        systemOutputs.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    private val deviceChanges: Flow<Unit> =
        observeDeviceChanges().shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), replay = 1)

    val choices: StateFlow<List<OutputChoice>> =
        deviceChanges.map { readChoices() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    /** The microphones, with the picked one (or none: Android's choice) marked. */
    val inputs: StateFlow<List<InputChoiceRow>> =
        combine(deviceChanges.map { InputEngine.findInputs(audioManager) }, pickedInput, gains) { devices, picked, levels ->
            val selected = picked?.findConnected(devices)
            devices.map { device ->
                InputChoiceRow(
                    device = device,
                    label = OutputLabels.buildInputName(application, device.key.type, device.name),
                    isCallsOnly = InputKinds.isCallsOnly(device.key.type),
                    isSelected = device == selected,
                    gainDb = MicGainKeys.findKey(device.key)?.let { levels.findGain(device) },
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    val isInputDefault: StateFlow<Boolean> =
        pickedInput.map { it == null }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), true)

    val isTesting: StateFlow<Boolean> = isTestingState

    /** The tested microphone's level, 0 to 1, while the test is on. */
    val inputLevel: StateFlow<Float> =
        combine(isTestingState, inputs) { testing, rows -> testing to rows.firstOrNull { it.isSelected } }
            .distinctUntilChanged()
            .flatMapLatest { (testing, row) ->
                if (testing) meter.observe(row?.let { findInputInfo(it.device) }) else flowOf(0f)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), 0f)

    val mediaVolume: StateFlow<MediaVolume> =
        observeMediaVolume().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), readMediaVolume())

    private val apps: Flow<List<AppPlayer>> =
        players.observe()
            .scan(emptyList<AppPlayer>()) { shown, configs -> players.updateApps(shown, configs) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)
            .shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), replay = 1)

    val rows: StateFlow<List<AppRow>> =
        combine(apps, levels, appOutputs) { list, levelByPackage, outputByPackage ->
            list.map { app ->
                AppRow(
                    app = app,
                    level = levelByPackage[app.packageName] ?: MuteLevel(MuteLevel.MAX_PERCENT),
                    output = outputByPackage[app.packageName],
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    init {
        viewModelScope.launch(Dispatchers.IO) { appOutputs.value = client.readOutputs() }
        viewModelScope.launch(Dispatchers.IO) { pickedInput.value = client.readInput() }
        viewModelScope.launch(Dispatchers.IO) { gains.value = client.readGains() }
        viewModelScope.launch(Dispatchers.IO) {
            gainChanges.collect { (input, db) -> client.setGain(input, db) }
        }
        viewModelScope.launch(Dispatchers.IO) { apps.collect { loadLevels(it) } }
        viewModelScope.launch(Dispatchers.IO) {
            volumeChanges.collect { (app, percent) -> players.saveVolume(app, percent) }
        }
    }

    fun selectOutput(output: SystemOutput) = systemOutputs.select(output.routeId)

    fun setAppVolume(row: AppRow, percent: Int) = applyLevel(row.app, row.level.withPercent(percent))

    fun toggleAppMute(row: AppRow) = applyLevel(row.app, row.level.toggled())

    fun setAppOutput(row: AppRow, output: OutputKey?) {
        viewModelScope.launch(Dispatchers.IO) {
            appOutputs.value = client.setOutput(row.app.packageName, output)
        }
    }

    /** Picks a microphone for the whole device; null goes back to Android's choice. */
    fun selectInput(row: InputChoiceRow?) {
        val input = row?.let { RememberedInput(it.device.key, it.device.name) }
        pickedInput.value = input
        viewModelScope.launch(Dispatchers.IO) { pickedInput.value = client.setInput(input) }
    }

    fun toggleInputTest() = isTestingState.update { !it }

    /** Sets a microphone's sensitivity, in dB; it applies at once, also to a recording already running. */
    fun setInputGain(row: InputChoiceRow, db: Int) {
        val input = RememberedInput(row.device.key, row.device.name)
        gains.update { it.withGain(input, db) }
        gainChanges.tryEmit(input to db)
    }

    fun setMediaVolume(value: Int) = audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)

    fun toggleMediaMute() =
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)

    private fun applyLevel(app: AppPlayer, level: MuteLevel) {
        levels.update { it + (app.packageName to level) }
        volumeChanges.tryEmit(app to level.percent)
    }

    private fun loadLevels(list: List<AppPlayer>) {
        val missing = list.filter { it.packageName !in levels.value }
        if (missing.isEmpty()) return
        val loaded = missing.associate { it.packageName to MuteLevel(players.readVolume(it)) }
        levels.update { loaded + it }
    }

    private fun readMediaVolume(): MediaVolume {
        val muted = audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
        val value = if (muted) 0 else audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return MediaVolume(value, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
    }

    private fun observeMediaVolume(): Flow<MediaVolume> = callbackFlow {
        val context = getApplication<Application>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(readMediaVolume())
            }
        }
        val filter = IntentFilter().apply {
            addAction(AudioManager.VOLUME_CHANGED_ACTION)
            addAction(AudioManager.STREAM_MUTE_CHANGED_ACTION)
        }
        context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        trySend(readMediaVolume())
        awaitClose { context.unregisterReceiver(receiver) }
    }

    private fun observeDeviceChanges(): Flow<Unit> = callbackFlow {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                trySend(Unit)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                trySend(Unit)
            }
        }
        audioManager.registerAudioDeviceCallback(callback, null)
        trySend(Unit)
        awaitClose { audioManager.unregisterAudioDeviceCallback(callback) }
    }

    private fun findInputInfo(device: InputDevice): AudioDeviceInfo? =
        audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == device.key.type && it.address == device.key.address }

    private fun readChoices(): List<OutputChoice> {
        val context = getApplication<Application>()
        return audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.isSink && it.type in OutputGroup.OUTPUT_TYPES }
            .map { OutputChoice(RoutingEngine.keyOf(it), OutputLabels.buildName(context, it.type, it.productName)) }
            .distinctBy { it.key }
    }

    private companion object {
        const val STOP_MS = 5_000L
    }
}
