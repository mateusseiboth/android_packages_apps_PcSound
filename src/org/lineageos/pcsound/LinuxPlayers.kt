package org.lineageos.pcsound

import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import org.lineageos.pcsound.core.OutputKey

/**
 * A Linux app with an Android player of its own, or a container's default sink ([isShared]: the sound of the Linux
 * apps without a player of their own). [playerId] is the player's AudioPlaybackConfiguration interface id, 0 while
 * it has no track. [shortcut] is the app's launcher entry in PcWayland, whose icon the row shows; empty when none
 * matched.
 */
data class LinuxPlayer(
    val key: String,
    val name: String,
    val container: String,
    val playerId: Int,
    val volume: Int,
    val output: OutputKey?,
    val shortcut: String = "",
) {
    // PcWayland's keys: "<container>/<app>" for an app, the container's name alone for its default sink.
    val isShared: Boolean get() = '/' !in key
}

/**
 * The Linux apps' own players, from PcWayland's LinuxAudioProvider (content://org.lineageos.pcwayland.audio). With
 * Settings.Secure pc_linux_audio_per_app on, PcWayland plays each Linux app on an AudioTrack of its own; all of them
 * belong to PcWayland's uid, so Android's per-app volume and PcSound's render mixes cannot tell them apart. Their
 * volume and output go to PcWayland instead, which applies them to that app's track (AudioTrack.setVolume and
 * setPreferredDevice). With the setting off, or without PcWayland, the list is empty and the Linux apps stay one
 * row, "Linux apps".
 *
 * PcWayland names each app's player after its launcher entry (a Flatpak by its app id) and gives the entry's id; the
 * icon is read from PcWayland's LinuxAppsProvider. Each container's default sink is listed too, so the Linux sound
 * has a row even while per-app players are off: PcWayland runs as the system uid, which Android's per-app volume and
 * the playback list's app rows leave out.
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

    /**
     * The icon of a Linux app's launcher entry, the size of an app row's icon, or null (no entry, or PcWayland has no
     * icon for it). The entry's id holds a slash ("<container>/<app>"): appendPath keeps it one segment.
     */
    fun loadIcon(shortcut: String): Bitmap? {
        if (shortcut.isEmpty()) return null
        val uri = ICON_URI.buildUpon().appendPath(shortcut).build()
        val decoded = try {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            Log.d(TAG, "No icon for $shortcut", e)
            null
        } ?: return null
        val size = (ICON_DP * context.resources.displayMetrics.density).toInt()
        return Bitmap.createScaledBitmap(decoded, size, size, true)
    }

    /** Whether each Linux app plays on a player of its own (PcWayland's Settings.Secure switch), watched. */
    fun observePerApp(): Flow<Boolean> = callbackFlow {
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                trySend(isPerApp())
            }
        }
        context.contentResolver.registerContentObserver(Settings.Secure.getUriFor(PER_APP_KEY), false, observer)
        trySend(isPerApp())
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }.flowOn(Dispatchers.IO)

    fun setPerApp(on: Boolean) {
        Settings.Secure.putInt(context.contentResolver, PER_APP_KEY, if (on) 1 else 0)
    }

    private fun isPerApp() = Settings.Secure.getInt(context.contentResolver, PER_APP_KEY, 1) != 0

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
        // An older PcWayland sends no launcher entries.
        val shortcuts = state.getStringArray(KEY_SHORTCUTS) ?: emptyArray()
        val count = minOf(keys.size, names.size, containers.size, playerIds.size, volumes.size, outputs.size)
        return (0 until count).map { i ->
            LinuxPlayer(
                key = keys[i],
                name = names[i],
                container = containers[i],
                playerId = playerIds[i],
                volume = volumes[i],
                output = OutputKey.parse(outputs[i]),
                shortcut = shortcuts.getOrNull(i).orEmpty(),
            )
        }
    }

    private companion object {
        const val TAG = "PcSound"
        const val ICON_DP = 32
        // PcWayland's LinuxAudioProvider: the authority, its change URI, methods and keys.
        val URI: Uri = Uri.parse("content://org.lineageos.pcwayland.audio")
        val PLAYERS_URI: Uri = Uri.parse("content://org.lineageos.pcwayland.audio/players")
        // PcWayland's LinuxAppsProvider: a launcher entry's icon, PNG.
        val ICON_URI: Uri = Uri.parse("content://org.lineageos.pcwayland.apps/icon")
        // PcWayland's switch: 1 gives each Linux app a player of its own.
        const val PER_APP_KEY = "pc_linux_audio_per_app"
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
        const val KEY_SHORTCUTS = "shortcuts"
    }
}
