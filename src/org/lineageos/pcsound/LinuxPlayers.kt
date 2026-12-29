package org.lineageos.pcsound

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import org.lineageos.pcsound.core.OutputKey

/**
 * A Linux app with an Android player of its own. [playerId] is the player's AudioPlaybackConfiguration interface
 * id, 0 while it has no track.
 */
data class LinuxPlayer(
    val key: String,
    val name: String,
    val container: String,
    val playerId: Int,
    val volume: Int,
    val output: OutputKey?,
)

/**
 * The Linux apps' own players, from PcWayland's LinuxAudioProvider (content://org.lineageos.pcwayland.audio). With
 * Settings.Secure pc_linux_audio_per_app on, PcWayland plays each Linux app on an AudioTrack of its own; all of them
 * belong to PcWayland's uid, so Android's per-app volume and PcSound's render mixes cannot tell them apart. Their
 * volume and output go to PcWayland instead, which applies them to that app's track (AudioTrack.setVolume and
 * setPreferredDevice). With the setting off, or without PcWayland, the list is empty and the Linux apps stay one
 * row, "Linux apps".
 *
 * The provider runs in PcWayland's process of this user and answers the system app id only.
 */
class LinuxPlayers(private val context: Context) {

    fun observe(): Flow<List<LinuxPlayer>> = callbackFlow {
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                trySend(readPlayers())
            }
        }
        context.contentResolver.registerContentObserver(PLAYERS_URI, false, observer)
        trySend(readPlayers())
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }.flowOn(Dispatchers.IO)

    fun readPlayers(): List<LinuxPlayer> = parse(call(METHOD_GET_PLAYERS, Bundle.EMPTY))

    fun setVolume(key: String, percent: Int): List<LinuxPlayer> {
        val extras = Bundle().apply {
            putString(KEY_PLAYER, key)
            putInt(KEY_VOLUME, percent)
        }
        return parse(call(METHOD_SET_VOLUME, extras))
    }

    fun setOutput(key: String, output: OutputKey?): List<LinuxPlayer> {
        val extras = Bundle().apply {
            putString(KEY_PLAYER, key)
            putString(KEY_OUTPUT, output?.encode().orEmpty())
        }
        return parse(call(METHOD_SET_OUTPUT, extras))
    }

    private fun call(method: String, extras: Bundle): Bundle? =
        try {
            context.contentResolver.call(URI, method, null, extras)
        } catch (e: RuntimeException) {
            // No PcWayland on this build, or its process is not reachable: no Linux players.
            Log.d(TAG, "Linux players not available", e)
            null
        }

    private fun parse(state: Bundle?): List<LinuxPlayer> {
        val keys = state?.getStringArray(KEY_PLAYERS) ?: return emptyList()
        val names = state.getStringArray(KEY_NAMES) ?: return emptyList()
        val containers = state.getStringArray(KEY_CONTAINERS) ?: return emptyList()
        val playerIds = state.getIntArray(KEY_PLAYER_IDS) ?: return emptyList()
        val volumes = state.getIntArray(KEY_VOLUMES) ?: return emptyList()
        val outputs = state.getStringArray(KEY_OUTPUTS) ?: return emptyList()
        val count = minOf(keys.size, names.size, containers.size, playerIds.size, volumes.size, outputs.size)
        return (0 until count).map { i ->
            LinuxPlayer(
                key = keys[i],
                name = names[i],
                container = containers[i],
                playerId = playerIds[i],
                volume = volumes[i],
                output = OutputKey.parse(outputs[i]),
            )
        }
    }

    private companion object {
        const val TAG = "PcSound"
        // PcWayland's LinuxAudioProvider: the authority, its change URI, methods and keys.
        val URI: Uri = Uri.parse("content://org.lineageos.pcwayland.audio")
        val PLAYERS_URI: Uri = Uri.parse("content://org.lineageos.pcwayland.audio/players")
        const val METHOD_GET_PLAYERS = "get_players"
        const val METHOD_SET_VOLUME = "set_volume"
        const val METHOD_SET_OUTPUT = "set_output"
        const val KEY_PLAYER = "player"
        const val KEY_VOLUME = "volume"
        const val KEY_OUTPUT = "output"
        const val KEY_PLAYERS = "players"
        const val KEY_NAMES = "names"
        const val KEY_CONTAINERS = "containers"
        const val KEY_PLAYER_IDS = "player_ids"
        const val KEY_VOLUMES = "volumes"
        const val KEY_OUTPUTS = "outputs"
    }
}
