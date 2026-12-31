package org.lineageos.pcsound

import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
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
import java.util.concurrent.ConcurrentHashMap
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

/** Where a row's volume and output are saved. */
interface RowTarget {
    fun saveVolume(percent: Int)
    fun saveOutput(output: OutputKey?)
}

/**
 * A row of the Apps section, an Android app or a Linux app with a player of its own: its volume and the output it
 * plays on (null: the system's output). [id] is "app:<package>" or "linux:<player key>".
 */
data class AppRow(
    val id: String,
    val label: String,
    val icon: Bitmap,
    val level: MuteLevel,
    val output: OutputKey?,
    val target: RowTarget,
)

/**
 * A microphone the person can pick. [isCallLink]: a Bluetooth headset's microphone, which records over the call link,
 * so the headset plays at call quality while it records. [gainDb]: its sensitivity, null for an input that has none
 * (Bluetooth, HDMI).
 */
data class InputChoiceRow(
    val device: InputDevice,
    val label: String,
    val isCallLink: Boolean,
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
    private val volumeChanges = MutableSharedFlow<Pair<RowTarget, Int>>(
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
                    isCallLink = InputKinds.isCallLinkInput(device.key.type),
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
                // A headset's microphone through the source's preference, not by device: InputEngine opens the
                // call link first and prefers the headset after it, so the stream never starts on SCO ahead of it.
                val device = row?.takeUnless { it.isCallLink }?.let { findInputInfo(it.device) }
                if (testing) meter.observe(device) else flowOf(0f)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), 0f)

    val mediaVolume: StateFlow<MediaVolume> =
        observeMediaVolume().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), readMediaVolume())

    private val linuxPlayers = LinuxPlayers(application)
    private val linux = MutableStateFlow<List<LinuxPlayer>>(emptyList())
    private val linuxIcon: Bitmap? by lazy { players.loadPackageIcon(PCWAYLAND_PACKAGE) }
    // Launcher entries' icons, read once from PcWayland; an entry without one keeps PcWayland's.
    private val entryIcons = ConcurrentHashMap<String, Bitmap>()
    private val entriesWithoutIcon: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val configs: Flow<List<AudioPlaybackConfiguration>> =
        players.observe().shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), replay = 1)

    // The Linux apps whose own player is in the playback list, and each container's default sink while it plays: the
    // sound that has no player of its own (all of it while pc_linux_audio_per_app is off). PcWayland runs as the
    // system uid, which the Android apps leave out, so these are the only rows the Linux sound has. A default sink
    // shows only while it plays: a stream moved to its app's own player leaves it paused for a few seconds.
    private val linuxShown: Flow<List<LinuxPlayer>> =
        combine(configs, linux) { list, known ->
            val states = list.associate { it.playerInterfaceId to it.playerState }
            known.filter { isShown(it, states[it.playerId]) }
        }.distinctUntilChanged()

    private val apps: Flow<List<AppPlayer>> =
        combine(configs, linuxShown) { list, shown ->
            val linuxIds = shown.mapTo(HashSet()) { it.playerId }
            list.filter { it.playerInterfaceId !in linuxIds }
        }
            .scan(emptyList<AppPlayer>()) { shown, list -> players.updateApps(shown, list) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)
            .shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), replay = 1)

    val rows: StateFlow<List<AppRow>> =
        combine(apps, linuxShown, levels, appOutputs) { androidApps, linuxApps, levelById, outputByPackage ->
            val androidRows = androidApps.map { buildAndroidRow(it, levelById, outputByPackage) }
            val linuxRows = linuxApps.mapNotNull { buildLinuxRow(it, levelById, linuxApps) }
            (androidRows + linuxRows).sortedBy { it.label.lowercase() }
        }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    /** Whether each Linux app gets a row of its own (PcWayland's per-app players). */
    val isLinuxPerApp: StateFlow<Boolean> =
        linuxPlayers.observePerApp().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), false)

    /** Linux sound is playing: the per-app switch is shown with it. */
    val hasLinuxRows: StateFlow<Boolean> =
        linuxShown.map { it.isNotEmpty() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), false)

    /** The Bluetooth speaker switch (#612). */
    val speaker: StateFlow<SpeakerState> = BluetoothSpeaker.state

    /** "Keep on after restart" under the Bluetooth speaker switch, off by default. */
    val isSpeakerKept: StateFlow<Boolean> = BluetoothSpeaker.kept

    /** The PC's Bluetooth name, the one phones and computers list; null while Bluetooth has none. */
    val bluetoothName: String?
        get() = getApplication<Application>().getSystemService(BluetoothManager::class.java)?.adapter?.name

    init {
        BluetoothSpeaker.refresh()
        viewModelScope.launch(Dispatchers.IO) { appOutputs.value = client.readOutputs() }
        viewModelScope.launch(Dispatchers.IO) { pickedInput.value = client.readInput() }
        viewModelScope.launch(Dispatchers.IO) { gains.value = client.readGains() }
        viewModelScope.launch(Dispatchers.IO) {
            gainChanges.collect { (input, db) -> client.setGain(input, db) }
        }
        viewModelScope.launch(Dispatchers.IO) { apps.collect { loadLevels(it) } }
        viewModelScope.launch(Dispatchers.IO) { linuxPlayers.observe().collect { linux.value = it } }
        viewModelScope.launch(Dispatchers.IO) {
            volumeChanges.collect { (target, percent) -> target.saveVolume(percent) }
        }
    }

    fun selectOutput(output: SystemOutput) = systemOutputs.select(output.routeId)

    fun setSpeaker(on: Boolean) = BluetoothSpeaker.setOn(getApplication<Application>(), on)

    fun setSpeakerKept(on: Boolean) = BluetoothSpeaker.setKept(on)

    fun setLinuxPerApp(on: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { linuxPlayers.setPerApp(on) }
    }

    fun setAppVolume(row: AppRow, percent: Int) = applyLevel(row, row.level.withPercent(percent))

    fun toggleAppMute(row: AppRow) = applyLevel(row, row.level.toggled())

    fun setAppOutput(row: AppRow, output: OutputKey?) {
        viewModelScope.launch(Dispatchers.IO) { row.target.saveOutput(output) }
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

    private fun applyLevel(row: AppRow, level: MuteLevel) {
        levels.update { it + (row.id to level) }
        volumeChanges.tryEmit(row.target to level.percent)
    }

    private fun loadLevels(list: List<AppPlayer>) {
        val missing = list.filter { androidId(it) !in levels.value }
        if (missing.isEmpty()) return
        val loaded = missing.associate { androidId(it) to MuteLevel(players.readVolume(it)) }
        levels.update { loaded + it }
    }

    // An Android app: its volume is AudioService's per-app level, its output a render mix of PcSound's engine.
    private fun buildAndroidRow(
        app: AppPlayer,
        levelById: Map<String, MuteLevel>,
        outputByPackage: Map<String, OutputKey>,
    ) = AppRow(
        id = androidId(app),
        label = app.label,
        icon = app.icon,
        level = levelById[androidId(app)] ?: MuteLevel(MuteLevel.MAX_PERCENT),
        output = outputByPackage[app.packageName],
        target = AndroidAppTarget(app),
    )

    private fun isShown(player: LinuxPlayer, state: Int?): Boolean {
        if (player.playerId == 0 || state == null) return false
        return !player.isShared || state == AudioPlaybackConfiguration.PLAYER_STATE_STARTED
    }

    // A Linux app with a player of its own, or a container's default sink: PcWayland keeps and applies its volume and
    // output. The app's own icon when PcWayland matched it to a launcher entry, else PcWayland's. The container's name
    // is added when Linux apps of more than one container are playing.
    private fun buildLinuxRow(
        player: LinuxPlayer,
        levelById: Map<String, MuteLevel>,
        shown: List<LinuxPlayer>,
    ): AppRow? {
        val icon = findEntryIcon(player.shortcut) ?: linuxIcon ?: return null
        val id = "linux:${player.key}"
        val hasManyContainers = shown.mapTo(HashSet()) { it.container }.size > 1
        return AppRow(
            id = id,
            label = if (hasManyContainers) "${player.name} (${player.container})" else player.name,
            icon = icon,
            level = levelById[id] ?: MuteLevel(player.volume),
            output = player.output,
            target = LinuxAppTarget(player.key),
        )
    }

    // Rows are built again at every volume change: PcWayland is asked once per entry.
    private fun findEntryIcon(shortcut: String): Bitmap? {
        if (shortcut.isEmpty() || shortcut in entriesWithoutIcon) return null
        entryIcons[shortcut]?.let { return it }
        val icon = linuxPlayers.loadIcon(shortcut) ?: return null.also { entriesWithoutIcon.add(shortcut) }
        entryIcons[shortcut] = icon
        return icon
    }

    private fun androidId(app: AppPlayer) = "app:${app.packageName}"

    private inner class AndroidAppTarget(private val app: AppPlayer) : RowTarget {
        override fun saveVolume(percent: Int) = players.saveVolume(app, percent)

        override fun saveOutput(output: OutputKey?) {
            appOutputs.value = client.setOutput(app.packageName, output)
        }
    }

    private inner class LinuxAppTarget(private val key: String) : RowTarget {
        override fun saveVolume(percent: Int) {
            linux.value = linuxPlayers.setVolume(key, percent)
        }

        override fun saveOutput(output: OutputKey?) {
            linux.value = linuxPlayers.setOutput(key, output)
        }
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
        const val PCWAYLAND_PACKAGE = "org.lineageos.pcwayland"
    }
}
