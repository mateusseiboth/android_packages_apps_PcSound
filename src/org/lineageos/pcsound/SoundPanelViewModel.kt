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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.lineageos.pcsound.core.MuteLevel
import org.lineageos.pcsound.core.OutputGroup
import org.lineageos.pcsound.core.OutputKey

/** A connected output an app can be sent to. */
data class OutputChoice(val key: OutputKey, val name: String)

/** An app's row: its volume and the output it was sent to (null: the system's output). */
data class AppRow(val app: AppPlayer, val level: MuteLevel, val output: OutputKey?)

/** The media volume (the PC's single volume, config_single_volume). */
data class MediaVolume(val value: Int, val max: Int)

class SoundPanelViewModel(application: Application) : AndroidViewModel(application) {
    private val audioManager = application.getSystemService(AudioManager::class.java)
    private val systemOutputs = SystemOutputs(application)
    private val players = AppPlayers(application)
    private val client = AppOutputClient(application.contentResolver)

    private val levels = MutableStateFlow<Map<String, MuteLevel>>(emptyMap())
    private val appOutputs = MutableStateFlow<Map<String, OutputKey>>(emptyMap())
    private val volumeChanges = MutableSharedFlow<Pair<AppPlayer, Int>>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val outputs: StateFlow<List<SystemOutput>> =
        systemOutputs.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    val choices: StateFlow<List<OutputChoice>> =
        observeChoices().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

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

    private fun observeChoices(): Flow<List<OutputChoice>> = callbackFlow {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                trySend(readChoices())
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                trySend(readChoices())
            }
        }
        audioManager.registerAudioDeviceCallback(callback, null)
        trySend(readChoices())
        awaitClose { audioManager.unregisterAudioDeviceCallback(callback) }
    }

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
