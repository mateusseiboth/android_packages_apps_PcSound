package org.lineageos.pcsound.core

import kotlin.math.log10

/** A 16-bit peak as a meter position: -60 dB and below is 0, full scale is 1, even steps in dB between. */
object MeterScale {
    private const val FULL_SCALE = 32768.0
    private const val FLOOR_DB = -60.0

    fun toLevel(peak: Int): Float {
        if (peak <= 0) return 0f
        val db = 20 * log10(peak / FULL_SCALE)
        return ((db - FLOOR_DB) / -FLOOR_DB).coerceIn(0.0, 1.0).toFloat()
    }
}
