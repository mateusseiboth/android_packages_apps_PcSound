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
    private const val TYPE_BLE_HEADSET = 26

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
        TYPE_BLE_HEADSET,
    )

    // Every source apps record with: MIC (most apps), CAMCORDER (video), VOICE_RECOGNITION (voice search,
    // dictation), VOICE_COMMUNICATION (calls and meetings), UNPROCESSED (recorders, tuners), VOICE_PERFORMANCE
    // (karaoke, live). During a call the audio policy maps all of them to VOICE_COMMUNICATION.
    private const val SOURCE_VOICE_COMMUNICATION = 7
    private val ALL_SOURCES: List<Int> = listOf(1, 5, 6, SOURCE_VOICE_COMMUNICATION, 9, 10)

    // A Bluetooth headset's microphone only carries sound while the call link is up, which Android opens for
    // calls and meetings. Given to the other sources it would record silence, so a Bluetooth pick is for calls.
    private val SOURCES_BY_TYPE: Map<Int, List<Int>> = mapOf(
        TYPE_BLUETOOTH_SCO to listOf(SOURCE_VOICE_COMMUNICATION),
        TYPE_BLE_HEADSET to listOf(SOURCE_VOICE_COMMUNICATION),
    )

    /** Every source a pick can touch, so a new pick or "Android's choice" clears the others. */
    val SOURCES: List<Int> = ALL_SOURCES

    fun findSources(type: Int): List<Int> = SOURCES_BY_TYPE[type] ?: ALL_SOURCES

    fun isCallsOnly(type: Int): Boolean = type in SOURCES_BY_TYPE
}

/** The preferred device of each capture source: a source missing from the map has no preference. */
object InputPlanner {
    fun plan(device: OutputKey?): Map<Int, OutputKey> =
        device?.let { key -> InputKinds.findSources(key.type).associateWith { key } } ?: emptyMap()
}
