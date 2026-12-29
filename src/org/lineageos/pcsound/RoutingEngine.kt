package org.lineageos.pcsound

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiopolicy.AudioMix
import android.media.audiopolicy.AudioMixingRule
import android.media.audiopolicy.AudioPolicy
import android.os.Handler
import android.os.HandlerThread
import android.os.HandlerExecutor
import android.util.Log
import org.lineageos.pcsound.core.AppRef
import org.lineageos.pcsound.core.MixPlanner
import org.lineageos.pcsound.core.OutputGroup
import org.lineageos.pcsound.core.OutputKey
import org.lineageos.pcsound.core.PlannedMix
import org.lineageos.pcsound.core.ResolvedRule

/**
 * Sends each app the person moved to an output of its own there, with a dynamic audio policy: one render mix per
 * app, matching the app's uid and the media usages. The audio policy picks a mix before the strategy's preferred
 * device, so the app plays there while the rest of the system follows the output chosen for everything.
 *
 * Nothing is registered while no app has an output of its own, so the system's routing stays as it is. The mixes
 * are planned again whenever an output comes or goes, the system's output changes, an app is installed or
 * removed (its uid), or a rule changes. A render mix needs its device connected, so an app whose output is gone
 * follows the system until it is back.
 */
class RoutingEngine(private val context: Context, private val store: AppOutputStore) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val thread = HandlerThread("PcSoundRouting").apply { start() }
    private val handler = Handler(thread.looper)
    private var policy: AudioPolicy? = null
    private var registeredPlan: List<PlannedMix> = emptyList()

    fun start() {
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
        audioManager.addOnDevicesForAttributesChangedListener(
            MEDIA_ATTRIBUTES, HandlerExecutor(handler)) { _, _ -> requestRebuild() }
        val packages = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        context.registerReceiverForAllUsers(packageReceiver, packages, null, handler)
        requestRebuild()
    }

    fun requestRebuild() {
        handler.removeCallbacks(rebuild)
        handler.postDelayed(rebuild, DEBOUNCE_MS)
    }

    private val rebuild = Runnable { applyPlan(buildPlan()) }

    private fun buildPlan(): List<PlannedMix> {
        val rules = store.read()
        if (rules.isEmpty()) return emptyList()
        val connected = findOutputs().map(::keyOf)
        val systemOutput = audioManager.getDevicesForAttributes(MEDIA_ATTRIBUTES).firstOrNull()
            ?.let { OutputKey(it.type, it.address) }
        val resolved = rules.outputs.mapNotNull { (app, output) ->
            findUid(app)?.let { ResolvedRule(it, output) }
        }
        return MixPlanner.plan(resolved, connected, systemOutput)
    }

    private fun applyPlan(plan: List<PlannedMix>) {
        if (plan == registeredPlan) return
        unregister()
        if (plan.isEmpty()) return
        val devices = findOutputs()
        val builder = AudioPolicy.Builder(context)
        plan.forEach { mix ->
            devices.firstOrNull { keyOf(it) == mix.device }?.let { builder.addMix(buildMix(mix.uid, it)) }
        }
        val newPolicy = builder.build()
        val status = audioManager.registerAudioPolicy(newPolicy)
        if (status != AudioManager.SUCCESS) {
            Log.w(TAG, "Could not register the app outputs ($status): $plan")
            return
        }
        policy = newPolicy
        registeredPlan = plan
        Log.i(TAG, "App outputs: $plan")
    }

    private fun unregister() {
        policy?.let(audioManager::unregisterAudioPolicy)
        policy = null
        registeredPlan = emptyList()
    }

    private fun buildMix(uid: Int, device: AudioDeviceInfo): AudioMix {
        val rule = AudioMixingRule.Builder().apply {
            ROUTED_USAGES.forEach { usage ->
                addMixRule(
                    AudioMixingRule.RULE_MATCH_ATTRIBUTE_USAGE,
                    AudioAttributes.Builder().setUsage(usage).build(),
                )
            }
            // Usage rules and the uid rule are different kinds, and a mix needs one of each to match.
            addMixRule(AudioMixingRule.RULE_MATCH_UID, uid)
        }.build()
        return AudioMix.Builder(rule)
            .setRouteFlags(AudioMix.ROUTE_FLAG_RENDER)
            .setDevice(device)
            .build()
    }

    private fun findOutputs(): List<AudioDeviceInfo> =
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.isSink && it.type in OutputGroup.OUTPUT_TYPES }

    private fun findUid(app: AppRef): Int? =
        try {
            context.packageManager.getPackageUidAsUser(app.packageName, app.userId)
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = requestRebuild()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = requestRebuild()
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = requestRebuild()
    }

    companion object {
        private const val TAG = "PcSound"
        private const val DEBOUNCE_MS = 300L

        val MEDIA_ATTRIBUTES: AudioAttributes =
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()

        // What an app plays as itself: music and video, games, and players that name no usage. Its notifications,
        // alarms and calls keep the system's routing.
        private val ROUTED_USAGES = listOf(
            AudioAttributes.USAGE_MEDIA,
            AudioAttributes.USAGE_GAME,
            AudioAttributes.USAGE_UNKNOWN,
        )

        fun keyOf(device: AudioDeviceInfo): OutputKey = OutputKey(device.type, device.address)
    }
}
