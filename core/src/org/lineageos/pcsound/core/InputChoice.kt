package org.lineageos.pcsound.core

/** A connected microphone or input, as the audio framework lists it. */
data class InputDevice(val key: OutputKey, val name: String)

/**
 * The microphone the person picked for the whole system, kept with its name.
 *
 * The name matters for USB: its address is the ALSA card and device ("card=2;device=0"), and the card number can
 * change from one boot to the next or when other USB audio comes first. A remembered USB microphone that is not
 * found by address is found again by type and name. Written as "type<TAB>address<TAB>name".
 */
data class RememberedInput(val key: OutputKey, val name: String) {

    fun encode(): String = "${key.type}\t${key.address}\t$name"

    /** The connected device this pick means now: the same address, else the same type and name. */
    fun findConnected(connected: List<InputDevice>): InputDevice? =
        connected.firstOrNull { key.matches(it.key) }
            ?: connected.firstOrNull { name.isNotEmpty() && it.key.type == key.type && it.name == name }

    companion object {
        fun parse(text: String): RememberedInput? {
            val parts = text.trim('\n').split('\t')
            if (parts.size != 3) return null
            val type = parts[0].toIntOrNull() ?: return null
            return RememberedInput(OutputKey(type, parts[1]), parts[2])
        }
    }
}

/**
 * Which inputs the panel lists and which capture presets a pick applies to. Values are AudioDeviceInfo.TYPE_*
 * and MediaRecorder.AudioSource.* (public API, stable numbers).
 */
object InputKinds {
    private const val TYPE_BLUETOOTH_SCO = 7

    /** Microphones and inputs a person can pick. Not the telephony, tuner, echo reference or remote submix ones. */
    val INPUT_TYPES: Set<Int> = setOf(
        15, // TYPE_BUILTIN_MIC
        3, // TYPE_WIRED_HEADSET
        5, // TYPE_LINE_ANALOG
        6, // TYPE_LINE_DIGITAL
        19, // TYPE_AUX_LINE
        11, // TYPE_USB_DEVICE
        12, // TYPE_USB_ACCESSORY
        22, // TYPE_USB_HEADSET
        13, // TYPE_DOCK
        9, // TYPE_HDMI
        10, // TYPE_HDMI_ARC
        29, // TYPE_HDMI_EARC
        TYPE_BLUETOOTH_SCO,
        26, // TYPE_BLE_HEADSET
    )

    // Every source apps record with: MIC (most apps), CAMCORDER (video), VOICE_RECOGNITION (voice search,
    // dictation), VOICE_COMMUNICATION (calls and meetings), UNPROCESSED (recorders, tuners), VOICE_PERFORMANCE
    // (karaoke, live). During a call the audio policy maps all of them to VOICE_COMMUNICATION.
    /** Every source a pick applies to, so a new pick or "Android's choice" clears the others. */
    val SOURCES: List<Int> = listOf(1, 5, 6, 7, 9, 10)

    private const val SOURCE_DEFAULT = 0

    // DEFAULT is MIC to the audio policy. Not REMOTE_SUBMIX (screen recording) nor the echo reference: they do not
    // record a microphone.
    private val MICROPHONE_SOURCES: Set<Int> = (SOURCES + SOURCE_DEFAULT).toSet()

    /**
     * A Bluetooth headset's microphone (HFP) carries sound only while the call link is up, and the audio policy
     * records from it only while the communication device is that headset (Engine::isBtScoActive). LE Audio
     * microphones need nothing of the sort.
     */
    fun isCallLinkInput(type: Int): Boolean = type == TYPE_BLUETOOTH_SCO

    /**
     * The input whose call link has to be up now: the picked microphone when it is a Bluetooth headset, connected,
     * and some app records a microphone. Null otherwise, and then the link is left to Android (calls).
     */
    fun findCallLinkInput(picked: OutputKey?, connected: List<InputDevice>, recordingSources: List<Int>): OutputKey? =
        picked?.takeIf { key ->
            isCallLinkInput(key.type) &&
                connected.any { key.matches(it.key) } &&
                recordingSources.any { it in MICROPHONE_SOURCES }
        }
}

/**
 * The preferred device of each capture source: a source missing from the map has no preference. A Bluetooth
 * headset's microphone is preferred only while its call link is up (the headset is the communication device):
 * a stream that starts on it before that makes the Bluetooth stack open a link the headset service turns down.
 */
object InputPlanner {
    fun plan(device: OutputKey?, isCallLinkUp: Boolean): Map<Int, OutputKey> =
        device?.takeIf { isCallLinkUp || !InputKinds.isCallLinkInput(it.type) }
            ?.let { key -> InputKinds.SOURCES.associateWith { key } }
            ?: emptyMap()
}
