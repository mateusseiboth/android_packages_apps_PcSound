package org.lineageos.pcsound

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.IOException
import org.lineageos.pcsound.core.AppOutputRules
import org.lineageos.pcsound.core.AppRef
import org.lineageos.pcsound.core.OutputKey

/**
 * The apps' outputs of every user, in the system user's device protected storage, so they apply from boot,
 * before anyone signs in (a player of the login screen, a USB DAC connected at power on).
 */
class AppOutputStore(context: Context) {
    private val file = AtomicFile(File(context.createDeviceProtectedStorageContext().filesDir, FILE_NAME))
    private val lock = Any()

    fun read(): AppOutputRules = synchronized(lock) { readLocked() }

    fun setOutput(app: AppRef, output: OutputKey?): AppOutputRules = synchronized(lock) {
        val rules = readLocked().withOutput(app, output)
        writeLocked(rules)
        rules
    }

    private fun readLocked(): AppOutputRules =
        try {
            AppOutputRules.parse(file.readFully().toString(Charsets.UTF_8))
        } catch (e: IOException) {
            AppOutputRules()
        }

    private fun writeLocked(rules: AppOutputRules) {
        val out = file.startWrite()
        try {
            out.write(rules.encode().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            Log.w(TAG, "Could not save the apps' outputs", e)
        }
    }

    private companion object {
        const val TAG = "PcSound"
        const val FILE_NAME = "app-outputs.txt"
    }
}
