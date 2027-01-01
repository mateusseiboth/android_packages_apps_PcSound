package org.lineageos.pcsound

import android.app.Application
import android.os.Looper
import android.os.Process

/**
 * Persistent, in the system user: owns the routing engine that sends apps to their own output. The sound panel of
 * every user reaches it through [AppOutputProvider].
 */
class SoundApp : Application() {
    lateinit var store: AppOutputStore
    lateinit var engine: RoutingEngine
    lateinit var inputStore: InputStore
    lateinit var gainStore: MicGainStore
    lateinit var inputEngine: InputEngine
    lateinit var speakerNotifier: SpeakerNotifier
    lateinit var recorderSwitch: RecorderSwitch

    /** False until onCreate ran: the provider is published before it, and a call may come in that early. */
    val isReady: Boolean get() = ::inputEngine.isInitialized

    override fun onCreate() {
        super.onCreate()
        // One engine for the whole device: an audio policy is global, and the person's own process (user 10 and
        // later with a headless system user) only shows the panel.
        if (!Process.myUserHandle().isSystem) return
        store = AppOutputStore(this)
        engine = RoutingEngine(this, store)
        engine.start()
        inputStore = InputStore(this)
        gainStore = MicGainStore(this)
        inputEngine = InputEngine(this, inputStore, gainStore, Looper.getMainLooper())
        inputEngine.start()
        // The Bluetooth stack and its media session live in the system user: the speaker notification too.
        speakerNotifier = SpeakerNotifier(this)
        speakerNotifier.start()
        // Follows every user's installs from here, the one process that runs for all of them (#777).
        recorderSwitch = RecorderSwitch(this)
        recorderSwitch.start()
    }
}
