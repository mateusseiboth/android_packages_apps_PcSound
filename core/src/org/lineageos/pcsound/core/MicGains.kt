package org.lineageos.pcsound.core

/**
 * The sensitivity of each microphone the person changed, in whole dB from [MIN_DB] to [MAX_DB]; a microphone
 * without an entry is at 0 (unchanged). Kept with the microphone's name, like the microphone pick, so a USB
 * microphone whose card number changed keeps its gain. One line per microphone, "type<TAB>address<TAB>name<TAB>dB".
 */
data class MicGains(val gains: Map<RememberedInput, Int> = emptyMap()) {

    fun withGain(input: RememberedInput, db: Int): MicGains {
        val clamped = db.coerceIn(MIN_DB, MAX_DB)
        // The same microphone under an older address (a USB card number that changed) is replaced too.
        val others = gains.filterKeys { !isSameMicrophone(it, input) }
        return MicGains(if (clamped == 0) others else others + (input to clamped))
    }

    /** The gain of a connected microphone: by address, else by type and name. */
    fun findGain(device: InputDevice): Int =
        gains.entries.firstOrNull { it.key.findConnected(listOf(device)) != null }?.value ?: 0

    private fun isSameMicrophone(a: RememberedInput, b: RememberedInput): Boolean =
        a.key == b.key || (a.name.isNotEmpty() && a.name == b.name && a.key.type == b.key.type)

    fun encode(): String = gains.entries.joinToString("\n") { (input, db) -> "${input.encode()}\t$db" }

    companion object {
        const val MIN_DB = -12
        const val MAX_DB = 24

        fun parse(text: String): MicGains = MicGains(text.lineSequence().mapNotNull(::parseLine).toMap())

        private fun parseLine(line: String): Pair<RememberedInput, Int>? {
            val tab = line.lastIndexOf('\t')
            if (tab < 0) return null
            val input = RememberedInput.parse(line.substring(0, tab)) ?: return null
            val db = line.substring(tab + 1).toIntOrNull() ?: return null
            return input to db.coerceIn(MIN_DB, MAX_DB)
        }
    }
}

/**
 * How the audio HAL names a microphone in sys.pc.audio.mic_gain (hardware/interfaces alsa::InputGain): "mic" for
 * the built-in one, "headset" for the sound card's jack, "usb<card>_<device>" for a USB microphone, from its
 * address "card=2;device=0". Other inputs (Bluetooth, HDMI) are not recorded through that path: no sensitivity.
 */
object MicGainKeys {
    private const val MAX_VALUE_LENGTH = 91 // PROP_VALUE_MAX minus the terminator

    private val FIXED_KEYS: Map<Int, String> = mapOf(
        15 to "mic", // TYPE_BUILTIN_MIC
        3 to "headset", // TYPE_WIRED_HEADSET
    )
    private val USB_TYPES: Set<Int> = setOf(
        11, // TYPE_USB_DEVICE
        12, // TYPE_USB_ACCESSORY
        22, // TYPE_USB_HEADSET
    )
    private val USB_ADDRESS = Regex("""card=(\d+);device=(\d+)""")

    fun findKey(key: OutputKey): String? =
        FIXED_KEYS[key.type] ?: key.takeIf { it.type in USB_TYPES }?.let(::findUsbKey)

    private fun findUsbKey(key: OutputKey): String? =
        USB_ADDRESS.find(key.address)?.let { "usb${it.groupValues[1]}_${it.groupValues[2]}" }

    /** The property's value for the connected microphones: "key:dB" pairs, without those at 0. */
    fun buildValue(connected: List<InputDevice>, gains: MicGains): String =
        connected.asSequence()
            .mapNotNull { device -> findKey(device.key)?.let { it to gains.findGain(device) } }
            .filter { (_, db) -> db != 0 }
            .distinctBy { (key, _) -> key }
            .map { (key, db) -> "$key:$db" }
            .fold("") { value, entry -> appendWithin(value, entry) }

    // A property holds 91 characters: entries that would not fit are left out (more than six changed microphones
    // connected at once).
    private fun appendWithin(value: String, entry: String): String {
        val joined = if (value.isEmpty()) entry else "$value,$entry"
        return if (joined.length <= MAX_VALUE_LENGTH) joined else value
    }
}
