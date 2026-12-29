package org.lineageos.pcsound

import android.content.Context
import android.media.AudioDeviceInfo

/**
 * What the panel calls an output. Android names the speaker after the product ("Phone", "Tablet") and a jack after
 * the sound card, so those get plain names; a display keeps the monitor's name from its ELD, and USB and Bluetooth
 * devices keep their own names.
 */
object OutputLabels {
    private val FIXED_NAMES: Map<Int, Int> = mapOf(
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER to R.string.output_speakers,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE to R.string.output_speakers,
        AudioDeviceInfo.TYPE_WIRED_HEADSET to R.string.output_headphones,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES to R.string.output_headphones,
        AudioDeviceInfo.TYPE_LINE_ANALOG to R.string.output_line,
        AudioDeviceInfo.TYPE_LINE_DIGITAL to R.string.output_line,
        AudioDeviceInfo.TYPE_AUX_LINE to R.string.output_line,
    )

    // Used when the device gives no name of its own.
    private val FALLBACK_NAMES: Map<Int, Int> = mapOf(
        AudioDeviceInfo.TYPE_HDMI to R.string.output_display,
        AudioDeviceInfo.TYPE_HDMI_ARC to R.string.output_display,
        AudioDeviceInfo.TYPE_HDMI_EARC to R.string.output_display,
        AudioDeviceInfo.TYPE_USB_DEVICE to R.string.output_usb,
        AudioDeviceInfo.TYPE_USB_HEADSET to R.string.output_usb,
        AudioDeviceInfo.TYPE_USB_ACCESSORY to R.string.output_usb,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP to R.string.output_bluetooth,
        AudioDeviceInfo.TYPE_BLE_HEADSET to R.string.output_bluetooth,
        AudioDeviceInfo.TYPE_BLE_SPEAKER to R.string.output_bluetooth,
    )

    // Microphones: the built-in one and the jack's have plain names, the others their own or a fallback.
    private val INPUT_FIXED_NAMES: Map<Int, Int> = mapOf(
        AudioDeviceInfo.TYPE_BUILTIN_MIC to R.string.input_builtin,
        AudioDeviceInfo.TYPE_WIRED_HEADSET to R.string.input_headset,
        AudioDeviceInfo.TYPE_LINE_ANALOG to R.string.input_line,
        AudioDeviceInfo.TYPE_LINE_DIGITAL to R.string.input_line,
        AudioDeviceInfo.TYPE_AUX_LINE to R.string.input_line,
    )

    private val INPUT_FALLBACK_NAMES: Map<Int, Int> = mapOf(
        AudioDeviceInfo.TYPE_HDMI to R.string.input_hdmi,
        AudioDeviceInfo.TYPE_HDMI_ARC to R.string.input_hdmi,
        AudioDeviceInfo.TYPE_HDMI_EARC to R.string.input_hdmi,
        AudioDeviceInfo.TYPE_USB_DEVICE to R.string.input_usb,
        AudioDeviceInfo.TYPE_USB_HEADSET to R.string.input_usb,
        AudioDeviceInfo.TYPE_USB_ACCESSORY to R.string.input_usb,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO to R.string.output_bluetooth,
        AudioDeviceInfo.TYPE_BLE_HEADSET to R.string.output_bluetooth,
    )

    fun buildInputName(context: Context, type: Int, deviceName: CharSequence?): String {
        INPUT_FIXED_NAMES[type]?.let { return context.getString(it) }
        if (!deviceName.isNullOrBlank()) return deviceName.toString()
        return context.getString(INPUT_FALLBACK_NAMES[type] ?: R.string.input_other)
    }

    fun buildName(context: Context, type: Int, deviceName: CharSequence?): String {
        FIXED_NAMES[type]?.let { return context.getString(it) }
        if (!deviceName.isNullOrBlank()) return deviceName.toString()
        return context.getString(FALLBACK_NAMES[type] ?: R.string.output_other)
    }
}
