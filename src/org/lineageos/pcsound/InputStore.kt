package org.lineageos.pcsound

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.IOException
import org.lineageos.pcsound.core.RememberedInput

/**
 * The microphone picked for the whole system, in the system user's device protected storage, so it applies from
 * boot. No file means Android's own choice.
 */
class InputStore(context: Context) {
    private val file = AtomicFile(File(context.createDeviceProtectedStorageContext().filesDir, FILE_NAME))
    private val lock = Any()

    fun read(): RememberedInput? = synchronized(lock) {
        try {
            RememberedInput.parse(file.readFully().toString(Charsets.UTF_8))
        } catch (e: IOException) {
            null
        }
    }

    fun write(input: RememberedInput?) {
        synchronized(lock) { writeLocked(input) }
    }

    private fun writeLocked(input: RememberedInput?) {
        if (input == null) {
            file.delete()
            return
        }
        val out = file.startWrite()
        try {
            out.write(input.encode().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            Log.w(TAG, "Could not save the microphone", e)
        }
    }

    private companion object {
        const val TAG = "PcSound"
        const val FILE_NAME = "system-input.txt"
    }
}
