package org.lineageos.pcsound

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import org.lineageos.pcsound.core.AppOutputRules
import org.lineageos.pcsound.core.AppRef
import org.lineageos.pcsound.core.OutputKey
import org.lineageos.pcsound.core.RememberedInput

/**
 * The sound panel's view of the apps' outputs, for the panel of every user. One instance, in the system user's
 * process (singleUser); only this app (the system app id, in any user) may call it, and each caller sees and
 * changes the apps of its own user.
 *   get_outputs | set_output(package, output: "type,address", empty for "same as the system")
 * Both answer with the caller's apps: packages[] and outputs[] ("type,address").
 *   get_input | set_input(input: "type<TAB>address<TAB>name", empty for Android's choice)
 * Both answer with the microphone picked for the whole device: input, or no key for Android's choice.
 *   set_gain(input: "type<TAB>address<TAB>name", gain: dB)
 * Answers like get_input, plus gain_inputs[] and gains[]: the sensitivity of each microphone that has one.
 */
class AppOutputProvider : ContentProvider() {
    private val app get() = context!!.applicationContext as SoundApp

    private val methods: Map<String, (Int, Bundle?) -> AppOutputRules> = mapOf(
        METHOD_GET_OUTPUTS to { _, _ -> app.store.read() },
        METHOD_SET_OUTPUT to ::setOutput,
    )

    private val inputMethods: Map<String, (Bundle?) -> Unit> = mapOf(
        METHOD_GET_INPUT to { _ -> },
        METHOD_SET_INPUT to ::setInput,
        METHOD_SET_GAIN to ::setGain,
    )

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val callingUid = Binder.getCallingUid()
        if (UserHandle.getAppId(callingUid) != Process.SYSTEM_UID || !app.isReady) return null
        inputMethods[method]?.let { change ->
            change(extras)
            return buildInputState()
        }
        val userId = UserHandle.getUserId(callingUid)
        val rules = methods[method]?.invoke(userId, extras) ?: return null
        return buildState(rules, userId)
    }

    private fun setOutput(userId: Int, extras: Bundle?): AppOutputRules {
        val packageName = extras?.getString(KEY_PACKAGE).orEmpty()
        if (packageName.isEmpty()) return app.store.read()
        val output = OutputKey.parse(extras?.getString(KEY_OUTPUT).orEmpty())
        val rules = app.store.setOutput(AppRef(userId, packageName), output)
        app.engine.requestRebuild()
        return rules
    }

    // The microphone is one choice for the whole device, like the system output.
    private fun setInput(extras: Bundle?) {
        app.inputStore.write(RememberedInput.parse(extras?.getString(KEY_INPUT).orEmpty()))
        app.inputEngine.requestApply()
    }

    // A microphone's sensitivity is kept for the whole device too: it belongs to the microphone.
    private fun setGain(extras: Bundle?) {
        val input = RememberedInput.parse(extras?.getString(KEY_INPUT).orEmpty()) ?: return
        app.gainStore.setGain(input, extras?.getInt(KEY_GAIN) ?: 0)
        app.inputEngine.requestApply()
    }

    private fun buildInputState(): Bundle = Bundle().apply {
        app.inputStore.read()?.let { putString(KEY_INPUT, it.encode()) }
        val gains = app.gainStore.read().gains
        putStringArray(KEY_GAIN_INPUTS, gains.keys.map { it.encode() }.toTypedArray())
        putIntArray(KEY_GAINS, gains.values.toIntArray())
    }

    private fun buildState(rules: AppOutputRules, userId: Int): Bundle {
        val outputs = rules.forUser(userId)
        return Bundle().apply {
            putStringArray(KEY_PACKAGES, outputs.keys.toTypedArray())
            putStringArray(KEY_OUTPUTS, outputs.values.map { it.encode() }.toTypedArray())
        }
    }

    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        const val AUTHORITY = "org.lineageos.pcsound.outputs"
        const val METHOD_GET_OUTPUTS = "get_outputs"
        const val METHOD_SET_OUTPUT = "set_output"
        const val KEY_PACKAGE = "package"
        const val KEY_OUTPUT = "output"
        const val KEY_PACKAGES = "packages"
        const val KEY_OUTPUTS = "outputs"
        const val METHOD_GET_INPUT = "get_input"
        const val METHOD_SET_INPUT = "set_input"
        const val KEY_INPUT = "input"
        const val METHOD_SET_GAIN = "set_gain"
        const val KEY_GAIN = "gain"
        const val KEY_GAIN_INPUTS = "gain_inputs"
        const val KEY_GAINS = "gains"
    }
}
