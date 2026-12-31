package org.lineageos.pcsound

import android.content.Context
import android.media.AudioDeviceAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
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
 * A Bluetooth headset's microphone (HFP) records only over the call link, and the audio policy takes it, for any
 * source, only while the communication device is that headset. So while it is the pick, it is connected and some app
 * records a microphone, the engine makes the headset the communication device (AudioManager.setCommunicationDevice,
 * privileged as the system uid: it wins whenever no call owns the audio mode), and only then prefers the headset's
 * microphone: the recording starts on the default microphone and moves over, and the Bluetooth stack opens the link
 * when it starts on the headset (SCO managed by audio). Preferring the headset first started the stream before the
 * communication device, and the headset service turned the link down. Music to that headset plays at call quality
 * meanwhile; when the last recording stops, the pick changes or the headset goes away, the engine clears it and A2DP
 * comes back.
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
    private var callLink: AudioDeviceInfo? = null

    fun start() {
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
        audioManager.registerAudioRecordingCallback(recordingCallback, handler)
        requestApply()
    }

    fun requestApply() {
        handler.removeCallbacks(apply)
        handler.post(apply)
    }

    private val apply = Runnable {
        val connected = findInputs(audioManager)
        val picked = resolveDevice(connected)
        // The link before the preference: a recording sent to the headset's microphone makes the Bluetooth stack
        // open the link, and the headset service turns it down while no communication device asked for it (#663).
        applyCallLink(InputKinds.findCallLinkInput(picked, connected, findRecordingSources())?.let(::findLinkOutput))
        applyPlan(InputPlanner.plan(picked, isCallLinkUp = callLink != null))
        applyGains(connected)
    }

    private fun applyGains(connected: List<InputDevice>) {
        val value = MicGainKeys.buildValue(connected, gainStore.read())
        if (SystemProperties.get(GAIN_PROPERTY) == value) return
        SystemProperties.set(GAIN_PROPERTY, value)
        Log.i(TAG, "Microphone sensitivity: $value")
    }

    private fun resolveDevice(connected: List<InputDevice>): OutputKey? {
        val remembered = store.read() ?: return null
        return remembered.findConnected(connected)?.key ?: remembered.key
    }

    private fun findRecordingSources(): List<Int> =
        audioManager.activeRecordingConfigurations.map { it.clientAudioSource }

    // The headset's call output: the communication device is always an output, the microphone comes with it.
    private fun findLinkOutput(input: OutputKey): AudioDeviceInfo? =
        audioManager.availableCommunicationDevices.firstOrNull { it.type == input.type && it.address == input.address }

    private fun applyCallLink(device: AudioDeviceInfo?) {
        if (device?.id == callLink?.id) return
        callLink = device
        Log.i(TAG, "Bluetooth microphone link: ${device?.address ?: "off"}")
        if (device == null) {
            audioManager.clearCommunicationDevice()
            return
        }
        if (!audioManager.setCommunicationDevice(device)) Log.w(TAG, "Could not open the link of ${device.address}")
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

    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) = requestApply()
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
