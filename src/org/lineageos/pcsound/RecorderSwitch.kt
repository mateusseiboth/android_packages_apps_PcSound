package org.lineageos.pcsound

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PatternMatcher
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import org.lineageos.pcsound.core.RecorderChoice

/**
 * Hides the LineageOS Recorder's launcher entry from a person who installed Google Recorder, and shows it again when
 * Google's is removed (#777), for that user only: the recorder's launcher activity is disabled for the user, the app
 * stays installed. Runs in the system user's process, which follows every user's installs; every user is checked
 * at start and each user at unlock, for installs made while nothing was listening.
 */
class RecorderSwitch(private val context: Context) {
    private val thread = HandlerThread("PcSoundRecorder").apply { start() }
    private val handler = Handler(thread.looper)

    fun start() {
        val packages = IntentFilter().apply {
            PACKAGE_ACTIONS.forEach(::addAction)
            addDataScheme("package")
            RecorderChoice.PACKAGES.forEach { addDataSchemeSpecificPart(it, PatternMatcher.PATTERN_LITERAL) }
        }
        context.registerReceiverForAllUsers(receiver, packages, null, handler)
        context.registerReceiverForAllUsers(receiver, IntentFilter(Intent.ACTION_USER_UNLOCKED), null, handler)
        handler.post(::updateAll)
    }

    private fun updateAll() = context.getSystemService(UserManager::class.java).getUserHandles(true).forEach(::update)

    private fun update(user: UserHandle) {
        runCatching { updateEntries(user) }
            .onFailure { Log.w(TAG, "Recorder entry of user ${user.identifier}: ${it.message}") }
    }

    private fun updateEntries(user: UserHandle) {
        val packageManager = context.createContextAsUser(user, 0).packageManager
        if (!isInstalled(packageManager, RecorderChoice.LINEAGE_PACKAGE)) return
        val isShown = RecorderChoice.isLineageShown(
            hasGoogle = isInstalled(packageManager, RecorderChoice.GOOGLE_PACKAGE),
            canGoogleStart = packageManager.hasSystemFeature(RecorderChoice.GOOGLE_FEATURE),
        )
        val state = TARGET_STATES.getValue(isShown)
        val entries = findEntries(packageManager).filter { packageManager.getComponentEnabledSetting(it) != state }
        if (entries.isEmpty()) return
        entries.forEach { packageManager.setComponentEnabledSetting(it, state, PackageManager.DONT_KILL_APP) }
        Log.i(TAG, "LineageOS Recorder ${VERBS.getValue(isShown)} for user ${user.identifier}")
    }

    // A disabled app counts as absent: hiding ours behind a Google Recorder that is off would leave none.
    private fun isInstalled(packageManager: PackageManager, packageName: String): Boolean =
        runCatching { packageManager.getApplicationInfo(packageName, MATCH_ANY_BOOT).enabled }.getOrDefault(false)

    // Disabled entries still match, so they can be turned back on; the user may still be locked at boot.
    private fun findEntries(packageManager: PackageManager): List<ComponentName> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(RecorderChoice.LINEAGE_PACKAGE)
        return packageManager.queryIntentActivities(launcher, PackageManager.MATCH_DISABLED_COMPONENTS or MATCH_ANY_BOOT)
            .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val user = sendingUser
            if (user == UserHandle.ALL) return updateAll()
            update(user)
        }
    }

    private companion object {
        const val TAG = "PcSound"
        const val MATCH_ANY_BOOT = PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE

        val PACKAGE_ACTIONS = listOf(
            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_REMOVED,
            Intent.ACTION_PACKAGE_REPLACED,
            Intent.ACTION_PACKAGE_CHANGED,
        )

        // Shown goes back to the manifest's default, so nothing of ours stays on the recorder.
        val TARGET_STATES = mapOf(
            true to PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            false to PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        )
        val VERBS = mapOf(true to "shown", false to "hidden")
    }
}
