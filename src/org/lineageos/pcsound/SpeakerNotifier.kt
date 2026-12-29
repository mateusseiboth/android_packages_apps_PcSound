package org.lineageos.pcsound

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothA2dpSink
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.UserHandle

/**
 * The notification of the Bluetooth speaker mode: "Playing from <device>" while a phone, tablet or laptop is
 * connected to the PC's A2DP sink, with the track and previous, play or pause, next and Turn off.
 *
 * Runs in the system user's process, where the Bluetooth stack lives: its media session (the AVRCP controller's
 * BluetoothMediaBrowserService) is a session of the system user, read here as the system uid. The notification is
 * posted for every user so the person sees it; it carries that session, so the shade's media player shows it too.
 */
class SpeakerNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var deviceName: String? = null
    private var controller: MediaController? = null

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = update()

        override fun onPlaybackStateChanged(state: PlaybackState?) = update()

        override fun onSessionDestroyed() = watch(null)
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        watch(list?.firstOrNull { it.packageName == BLUETOOTH_PACKAGE })
    }

    // A sink connection names the device; Bluetooth turning off (the mode switching restarts it) ends it, as the
    // stack may not report the disconnection while its process stops.
    private val connectionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            CONNECTION_HANDLERS[intent.action]?.invoke(this@SpeakerNotifier, intent)
            update()
        }
    }

    private val actionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            ACTION_HANDLERS[intent.action]?.invoke(this@SpeakerNotifier)
        }
    }

    fun start() {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.speaker_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val connections = IntentFilter().apply { CONNECTION_HANDLERS.keys.forEach { addAction(it) } }
        context.registerReceiver(connectionReceiver, connections, Context.RECEIVER_EXPORTED)
        val actions = IntentFilter().apply { ACTION_HANDLERS.keys.forEach { addAction(it) } }
        context.registerReceiver(actionReceiver, actions, Context.RECEIVER_NOT_EXPORTED)
        sessions.addOnActiveSessionsChangedListener(sessionsListener, null, handler)
        sessionsListener.onActiveSessionsChanged(sessions.getActiveSessions(null))
    }

    private fun watch(next: MediaController?) {
        if (next?.sessionToken == controller?.sessionToken) return
        controller?.unregisterCallback(controllerCallback)
        controller = next
        next?.registerCallback(controllerCallback, handler)
        update()
    }

    private fun update() {
        val name = deviceName
        if (name == null || !BluetoothSpeaker.isOn()) {
            manager.cancelAsUser(null, NOTIFICATION_ID, UserHandle.ALL)
            return
        }
        manager.notifyAsUser(null, NOTIFICATION_ID, build(name), UserHandle.ALL)
    }

    private fun build(name: String): Notification {
        val session = controller
        val isPlaying = session?.playbackState?.state == PlaybackState.STATE_PLAYING
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_speaker)
            .setContentTitle(context.getString(R.string.speaker_playing_from, name))
            .setContentText(describeTrack(session?.metadata))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
        val style = Notification.MediaStyle()
        session?.let {
            builder.addAction(buildAction(R.string.speaker_previous, ACTION_PREVIOUS))
            builder.addAction(buildAction(PLAY_LABELS.getValue(isPlaying), ACTION_PLAY_PAUSE))
            builder.addAction(buildAction(R.string.speaker_next, ACTION_NEXT))
            style.setMediaSession(it.sessionToken).setShowActionsInCompactView(0, 1, 2)
        }
        builder.addAction(buildAction(R.string.speaker_turn_off, ACTION_TURN_OFF))
        return builder.setStyle(style).build()
    }

    // "Song · Artist", or the title alone, or nothing while the device sends no track.
    private fun describeTrack(metadata: MediaMetadata?): String? {
        val parts = listOfNotNull(
            metadata?.getString(MediaMetadata.METADATA_KEY_TITLE),
            metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST),
        ).filter { it.isNotBlank() }
        return parts.joinToString(" · ").ifEmpty { null }
    }

    private fun buildAction(label: Int, action: String): Notification.Action {
        val intent = Intent(action).setPackage(context.packageName)
        val pending = PendingIntent.getBroadcast(context, action.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(null, context.getString(label), pending).build()
    }

    private fun playPause() {
        val session = controller ?: return
        val isPlaying = session.playbackState?.state == PlaybackState.STATE_PLAYING
        PLAY_PAUSE.getValue(isPlaying).invoke(session.transportControls)
    }

    private fun turnOff() {
        BluetoothSpeaker.setOn(context, false)
        deviceName = null
        update()
    }

    private fun onSinkConnection(intent: Intent) {
        val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
        val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        deviceName = device?.takeIf { state == BluetoothProfile.STATE_CONNECTED }?.let { readName(it) }
    }

    private fun onAdapterState(intent: Intent) {
        val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF)
        if (state == BluetoothAdapter.STATE_ON) return
        deviceName = null
    }

    private fun readName(device: BluetoothDevice): String =
        device.alias ?: device.name ?: context.getString(R.string.speaker_unknown_device)

    companion object {
        private const val BLUETOOTH_PACKAGE = "com.android.bluetooth"
        private const val CHANNEL = "bluetooth_speaker"
        private const val NOTIFICATION_ID = 612
        private const val ACTION_PREVIOUS = "org.lineageos.pcsound.speaker.PREVIOUS"
        private const val ACTION_PLAY_PAUSE = "org.lineageos.pcsound.speaker.PLAY_PAUSE"
        private const val ACTION_NEXT = "org.lineageos.pcsound.speaker.NEXT"
        private const val ACTION_TURN_OFF = "org.lineageos.pcsound.speaker.TURN_OFF"

        private val ACTION_HANDLERS: Map<String, (SpeakerNotifier) -> Unit> = mapOf(
            ACTION_PREVIOUS to { it.controller?.transportControls?.skipToPrevious() },
            ACTION_PLAY_PAUSE to { it.playPause() },
            ACTION_NEXT to { it.controller?.transportControls?.skipToNext() },
            ACTION_TURN_OFF to { it.turnOff() },
        )

        private val CONNECTION_HANDLERS: Map<String, (SpeakerNotifier, Intent) -> Unit> = mapOf(
            BluetoothA2dpSink.ACTION_CONNECTION_STATE_CHANGED to { notifier, intent -> notifier.onSinkConnection(intent) },
            BluetoothAdapter.ACTION_STATE_CHANGED to { notifier, intent -> notifier.onAdapterState(intent) },
        )

        private val PLAY_LABELS: Map<Boolean, Int> = mapOf(
            false to R.string.speaker_play,
            true to R.string.speaker_pause,
        )

        private val PLAY_PAUSE: Map<Boolean, (MediaController.TransportControls) -> Unit> = mapOf(
            false to { it.play() },
            true to { it.pause() },
        )
    }
}
