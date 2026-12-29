package org.lineageos.pcsound

import android.content.Context
import android.media.AudioDeviceAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemProperties
import android.util.Log
import org.lineageos.pcsound.core.InputDevice
import org.lineageos.pcsound.core.InputKinds
import org.lineageos.pcsound.core.InputPlanner
import org.lineageos.pcsound.core.MicGainKeys
import org.lineageos.pcsound.core.OutputKey

/**
 * Makes the microphone the person picked the preferred input of every capture source apps record with
 * (AudioManager.setPreferredDeviceForCapturePreset). The audio policy keeps a preference while its device is
 * away and uses it again when it comes back, but AudioService forgets it at a restart, so it is applied again at
 * boot, from the system user's persistent process. It is also applied again whenever an input comes or goes, so a
 * USB microphone found again under another card number (see RememberedInput) gets its new address.
 *
 * Android's own choice (no pick) clears only the preferences this engine set: nothing is touched on a PC where no
 * one picked a microphone.
 *
 * It also writes the sensitivity of the connected microphones to [GAIN_PROPERTY] for the audio HAL
 * (alsa::InputGain), with their current addresses, at boot and whenever an input comes or goes or a gain changes.
 */
class InputEngine(
    context: Context,
    private val store: InputStore,
    private val gainStore: MicGainStore,
    looper: Looper,
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(looper)
    private var applied: Map<Int, OutputKey> = emptyMap()

    fun start() {
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
        requestApply()
    }

    fun requestApply() {
        handler.removeCallbacks(apply)
        handler.post(apply)
    }

    private val apply = Runnable {
        applyPlan(InputPlanner.plan(resolveDevice()))
        applyGains()
    }

    private fun applyGains() {
        val value = MicGainKeys.buildValue(findInputs(audioManager), gainStore.read())
        if (SystemProperties.get(GAIN_PROPERTY) == value) return
        SystemProperties.set(GAIN_PROPERTY, value)
        Log.i(TAG, "Microphone sensitivity: $value")
    }

    private fun resolveDevice(): OutputKey? {
        val remembered = store.read() ?: return null
        return remembered.findConnected(findInputs(audioManager))?.key ?: remembered.key
    }

    private fun applyPlan(plan: Map<Int, OutputKey>) {
        if (plan == applied) return
        InputKinds.SOURCES.filter { it in applied && it !in plan }
            .forEach { audioManager.clearPreferredDevicesForCapturePreset(it) }
        plan.forEach { (source, key) ->
            val device = AudioDeviceAttributes(AudioDeviceAttributes.ROLE_INPUT, key.type, key.address)
            if (!audioManager.setPreferredDeviceForCapturePreset(source, device)) {
                Log.w(TAG, "Could not prefer $key for source $source")
            }
        }
        applied = plan
        Log.i(TAG, "Microphone: $plan")
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = requestApply()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = requestApply()
    }

    companion object {
        private const val TAG = "PcSound"
        private const val GAIN_PROPERTY = "sys.pc.audio.mic_gain"

        /** Inputs a person can pick, with the names the panel shows. */
        fun findInputs(audioManager: AudioManager): List<InputDevice> =
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .filter { it.isSource && it.type in InputKinds.INPUT_TYPES }
                .map { InputDevice(OutputKey(it.type, it.address), it.productName?.toString().orEmpty()) }
                .distinctBy { it.key }
    }
}
