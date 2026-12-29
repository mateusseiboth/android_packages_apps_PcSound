package org.lineageos.pcsound.core

/**
 * Outputs that play through one stream of the audio policy, so they never play two things at once.
 *
 * An app sent to an output of its own gets a render mix, and the audio policy then routes that output's whole
 * stream to the mix's device (AudioPolicyMixCollection::getDeviceAndMixForOutput). When the rest of the system
 * plays on the same stream, it would be dragged along. So an app is only sent to an output of another group
 * than the system's current one; otherwise it simply follows the system.
 *
 * Groups, from the PC's audio policy (device/pc/pc_x86_64/audio): the sound card's own jack, speaker and line
 * share "primary output"; every display shares "hdmi output"; USB devices share the usb module's output;
 * Bluetooth has its own modules. Values are AudioDeviceInfo.TYPE_* (public API, stable numbers).
 */
object OutputGroup {
    const val ANALOG = "analog"
    const val DISPLAY = "display"
    const val USB = "usb"
    const val BLUETOOTH = "bluetooth"
    const val BLE = "ble"

    private val GROUP_BY_TYPE: Map<Int, String> = mapOf(
        2 to ANALOG, // TYPE_BUILTIN_SPEAKER
        3 to ANALOG, // TYPE_WIRED_HEADSET
        4 to ANALOG, // TYPE_WIRED_HEADPHONES
        5 to ANALOG, // TYPE_LINE_ANALOG
        6 to ANALOG, // TYPE_LINE_DIGITAL
        19 to ANALOG, // TYPE_AUX_LINE
        24 to ANALOG, // TYPE_BUILTIN_SPEAKER_SAFE
        9 to DISPLAY, // TYPE_HDMI
        10 to DISPLAY, // TYPE_HDMI_ARC
        29 to DISPLAY, // TYPE_HDMI_EARC
        11 to USB, // TYPE_USB_DEVICE
        12 to USB, // TYPE_USB_ACCESSORY
        13 to USB, // TYPE_DOCK
        22 to USB, // TYPE_USB_HEADSET
        31 to USB, // TYPE_DOCK_ANALOG
        8 to BLUETOOTH, // TYPE_BLUETOOTH_A2DP
        23 to BLUETOOTH, // TYPE_HEARING_AID
        26 to BLE, // TYPE_BLE_HEADSET
        27 to BLE, // TYPE_BLE_SPEAKER
        30 to BLE, // TYPE_BLE_BROADCAST
    )

    /** Types the sound panel offers as an output. Others (earpiece, telephony, remote submix) are not outputs here. */
    val OUTPUT_TYPES: Set<Int> = GROUP_BY_TYPE.keys

    fun of(type: Int): String = GROUP_BY_TYPE[type] ?: "type-$type"

    fun isSameGroup(a: OutputKey, b: OutputKey): Boolean = of(a.type) == of(b.type)
}
