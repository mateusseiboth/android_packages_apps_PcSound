package org.lineageos.pcsound.core

/**
 * An audio output as Android names it: the AudioDeviceInfo type and its address ("CARD_0_DEV_3" for a
 * display, the MAC for Bluetooth, "card=1;device=0" for USB, empty for the speaker).
 *
 * Written as "type,address", the same form as frameworks/base's LastMediaOutput keeps the output picked for
 * the whole system (persist.sys.pc.audio.last_output). An empty address matches any device of that type.
 */
data class OutputKey(val type: Int, val address: String) {

    fun encode(): String = "$type,$address"

    fun matches(other: OutputKey): Boolean =
        type == other.type && (address.isEmpty() || address == other.address)

    companion object {
        fun parse(value: String): OutputKey? {
            val comma = value.indexOf(',')
            if (comma < 1) return null
            val type = value.substring(0, comma).toIntOrNull() ?: return null
            return OutputKey(type, value.substring(comma + 1))
        }
    }
}
