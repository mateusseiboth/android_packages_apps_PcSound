package org.lineageos.pcsound

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.IOException
import org.lineageos.pcsound.core.MicGains
import org.lineageos.pcsound.core.RememberedInput

/** The microphones' sensitivity, in the system user's device protected storage, so it applies from boot. */
class MicGainStore(context: Context) {
    private val file = AtomicFile(File(context.createDeviceProtectedStorageContext().filesDir, FILE_NAME))
    private val lock = Any()

    fun read(): MicGains = synchronized(lock) { readLocked() }

    fun setGain(input: RememberedInput, db: Int): MicGains = synchronized(lock) {
        val gains = readLocked().withGain(input, db)
        writeLocked(gains)
        gains
    }

    private fun readLocked(): MicGains =
        try {
            MicGains.parse(file.readFully().toString(Charsets.UTF_8))
        } catch (e: IOException) {
            MicGains()
        }

    private fun writeLocked(gains: MicGains) {
        val out = file.startWrite()
        try {
            out.write(gains.encode().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            Log.w(TAG, "Could not save the microphone sensitivity", e)
        }
    }

    private companion object {
        const val TAG = "PcSound"
        const val FILE_NAME = "mic-gains.txt"
    }
}
