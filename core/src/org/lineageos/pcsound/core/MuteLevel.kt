package org.lineageos.pcsound.core

/**
 * An app's volume (0 to 100) and the level it goes back to when unmuted. Muting is volume 0, the same as the
 * volume panel's app sliders do, so both show the same state.
 */
data class MuteLevel(val percent: Int, val levelBeforeMute: Int = percent.takeIf { it > 0 } ?: MAX_PERCENT) {

    val isMuted: Boolean get() = percent == 0

    fun withPercent(value: Int): MuteLevel {
        val clamped = value.coerceIn(0, MAX_PERCENT)
        return MuteLevel(clamped, if (clamped > 0) clamped else levelBeforeMute)
    }

    fun toggled(): MuteLevel =
        if (isMuted) MuteLevel(levelBeforeMute, levelBeforeMute) else MuteLevel(0, percent)

    companion object {
        const val MAX_PERCENT = 100
    }
}
