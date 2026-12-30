package org.lineageos.pcsound

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Process
import android.os.UserHandle
import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** An app of this user with a player. */
data class AppPlayer(
    val uid: Int,
    val packageName: String,
    val label: String,
    val icon: Bitmap,
)

/**
 * The apps that play sound, and their volume. An app joins when one of its players starts and stays while it still
 * has a player, so its row does not vanish when it pauses (the same rule as the volume panel's app sliders).
 * The volume is AudioService's per-app level (frameworks/base, #654): it scales every player of the app and is kept
 * for the user, so the panel and the volume panel always agree.
 *
 * Linux apps play through PcWayland, which runs as the system uid: its players are left out here with every other
 * system player, and [LinuxPlayers] lists them.
 */
class AppPlayers(private val context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val userId = UserHandle.myUserId()

    fun observe(): Flow<List<AudioPlaybackConfiguration>> = callbackFlow {
        val callback = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                trySend(configs.toList())
            }
        }
        audioManager.registerAudioPlaybackCallback(callback, null)
        trySend(audioManager.activePlaybackConfigurations)
        awaitClose { audioManager.unregisterAudioPlaybackCallback(callback) }
    }

    fun updateApps(shown: List<AppPlayer>, configs: List<AudioPlaybackConfiguration>): List<AppPlayer> {
        val ours = configs.filter { isShownUid(it.clientUid) }
        val withPlayer = ours.mapTo(HashSet()) { it.clientUid }
        val kept = shown.filter { it.uid in withPlayer }
        val keptUids = kept.mapTo(HashSet()) { it.uid }
        val added = ours
            .filter { it.playerState == AudioPlaybackConfiguration.PLAYER_STATE_STARTED }
            .map { it.clientUid }
            .distinct()
            .filter { it !in keptUids }
            .mapNotNull(::loadApp)
        return (kept + added).sortedBy { it.label.lowercase() }
    }

    fun readVolume(app: AppPlayer): Int =
        try {
            audioManager.getPcAppVolume(app.packageName, userId)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not read the volume of ${app.packageName}", e)
            FULL_VOLUME
        }

    fun saveVolume(app: AppPlayer, percent: Int) {
        try {
            audioManager.setPcAppVolume(app.packageName, userId, percent)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not set the volume of ${app.packageName}", e)
        }
    }

    // Apps of this user only: the panel of another user shows that user's apps.
    private fun isShownUid(uid: Int): Boolean =
        UserHandle.isApp(uid) && UserHandle.getUserId(uid) == userId && uid != Process.myUid()

    private fun loadApp(uid: Int): AppPlayer? {
        val packageManager = context.packageManager
        val packageName = packageManager.getPackagesForUid(uid)?.firstOrNull() ?: return null
        return try {
            val info = packageManager.getApplicationInfo(packageName, 0)
            AppPlayer(
                uid = uid,
                packageName = packageName,
                label = packageManager.getApplicationLabel(info).toString(),
                icon = drawIcon(packageManager.getApplicationIcon(info)),
            )
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    /** The icon of an installed package (PcWayland's, for the Linux apps' own rows), or null. */
    fun loadPackageIcon(packageName: String): Bitmap? =
        try {
            drawIcon(context.packageManager.getApplicationIcon(packageName))
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }

    private fun drawIcon(drawable: Drawable): Bitmap {
        val size = (ICON_DP * context.resources.displayMetrics.density).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    private companion object {
        const val TAG = "PcSound"
        const val FULL_VOLUME = 100
        const val ICON_DP = 32
    }
}
