package org.lineageos.pcsound

import android.content.Context
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.media.RouteDiscoveryPreference
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** An output the whole system can play on, as the output switcher lists it. */
data class SystemOutput(val routeId: String, val name: String, val type: Int, val isSelected: Boolean)

/**
 * The system's output, through Android's own media routing: the same list and the same choice as the output
 * switcher of quick settings and the media player. Picking one here is picking it there: frameworks/base's
 * AudioManagerRouteController makes it the media strategy's preferred device and keeps a wired, USB or display
 * output in persist.sys.pc.audio.last_output, so it is chosen again after a restart and when it is plugged in
 * again (#317); a Bluetooth pick goes back to Android's rule, the last connected device plays.
 *
 * The system routes are only visible to an app with MODIFY_AUDIO_ROUTING (this app runs as the system uid).
 */
class SystemOutputs(private val context: Context) {
    private val router = MediaRouter2.getInstance(context)

    fun observe(): Flow<List<SystemOutput>> = callbackFlow {
        val send = { trySend(readOutputs()) }
        val routeCallback = object : MediaRouter2.RouteCallback() {
            override fun onRoutesUpdated(routes: List<MediaRoute2Info>) {
                send()
            }
        }
        val controllerCallback = object : MediaRouter2.ControllerCallback() {
            override fun onControllerUpdated(controller: MediaRouter2.RoutingController) {
                send()
            }
        }
        val executor = context.mainExecutor
        router.registerRouteCallback(executor, routeCallback, DISCOVERY)
        router.registerControllerCallback(executor, controllerCallback)
        send()
        awaitClose {
            router.unregisterControllerCallback(controllerCallback)
            router.unregisterRouteCallback(routeCallback)
        }
    }

    fun select(routeId: String) {
        router.routes.firstOrNull { it.id == routeId }?.let(router::transferTo)
    }

    private fun readOutputs(): List<SystemOutput> {
        val selected = router.systemController.selectedRoutes.mapTo(HashSet()) { it.id }
        return router.routes
            .filter { it.isSystemRoute }
            .map { route ->
                SystemOutput(
                    routeId = route.id,
                    name = OutputLabels.buildName(context, route.type, route.name),
                    type = route.type,
                    isSelected = route.id in selected,
                )
            }
    }

    private companion object {
        val DISCOVERY: RouteDiscoveryPreference =
            RouteDiscoveryPreference.Builder(listOf(MediaRoute2Info.FEATURE_LIVE_AUDIO), false).build()
    }
}
