package org.lineageos.pcsound.core

/** An app rule with the app's uid, once its package was found in its user. */
data class ResolvedRule(val uid: Int, val output: OutputKey)

/** One render mix to register: the players of [uid] go to the connected output [device]. */
data class PlannedMix(val uid: Int, val device: OutputKey)

/**
 * Turns the apps' outputs into the render mixes the audio policy should hold right now.
 *
 * A rule gives no mix when its output is not connected (the app follows the system until it comes back), when it
 * is the system's output already, or when it shares a stream with the system's output ([OutputGroup]).
 */
object MixPlanner {

    fun plan(
        rules: List<ResolvedRule>,
        connected: List<OutputKey>,
        systemOutput: OutputKey?,
    ): List<PlannedMix> =
        rules.mapNotNull { rule ->
            val device = connected.firstOrNull { rule.output.matches(it) } ?: return@mapNotNull null
            if (isCoveredBySystem(device, systemOutput)) null else PlannedMix(rule.uid, device)
        }.sortedWith(compareBy({ it.uid }, { it.device.encode() }))

    private fun isCoveredBySystem(device: OutputKey, systemOutput: OutputKey?): Boolean =
        systemOutput != null && OutputGroup.isSameGroup(device, systemOutput)
}
