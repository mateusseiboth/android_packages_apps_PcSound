package org.lineageos.pcsound

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.util.Log
import org.lineageos.pcsound.core.OutputKey
import org.lineageos.pcsound.core.RememberedInput

/** The panel's side of [AppOutputProvider]: the outputs of this user's apps, in the system user's engine. */
class AppOutputClient(private val resolver: ContentResolver) {

    fun readOutputs(): Map<String, OutputKey> = parse(call(AppOutputProvider.METHOD_GET_OUTPUTS, Bundle.EMPTY))

    fun setOutput(packageName: String, output: OutputKey?): Map<String, OutputKey> {
        val extras = Bundle().apply {
            putString(AppOutputProvider.KEY_PACKAGE, packageName)
            putString(AppOutputProvider.KEY_OUTPUT, output?.encode().orEmpty())
        }
        return parse(call(AppOutputProvider.METHOD_SET_OUTPUT, extras))
    }

    fun readInput(): RememberedInput? = parseInput(call(AppOutputProvider.METHOD_GET_INPUT, Bundle.EMPTY))

    fun setInput(input: RememberedInput?): RememberedInput? {
        val extras = Bundle().apply { putString(AppOutputProvider.KEY_INPUT, input?.encode().orEmpty()) }
        return parseInput(call(AppOutputProvider.METHOD_SET_INPUT, extras))
    }

    private fun parseInput(state: Bundle?): RememberedInput? =
        state?.getString(AppOutputProvider.KEY_INPUT)?.let(RememberedInput::parse)

    private fun call(method: String, extras: Bundle): Bundle? =
        try {
            resolver.call(URI, method, null, extras)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Sound engine not reachable", e)
            null
        }

    private fun parse(state: Bundle?): Map<String, OutputKey> {
        val packages = state?.getStringArray(AppOutputProvider.KEY_PACKAGES) ?: return emptyMap()
        val outputs = state.getStringArray(AppOutputProvider.KEY_OUTPUTS) ?: return emptyMap()
        return packages.zip(outputs).mapNotNull { (pkg, value) -> OutputKey.parse(value)?.let { pkg to it } }.toMap()
    }

    private companion object {
        const val TAG = "PcSound"
        val URI: Uri = Uri.parse("content://${AppOutputProvider.AUTHORITY}")
    }
}
