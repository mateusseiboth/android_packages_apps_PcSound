package org.lineageos.pcsound

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import org.lineageos.pcsound.ui.PanelTheme
import org.lineageos.pcsound.ui.SoundPanel

/**
 * The sound panel: where the sound goes (the whole system, then each app) and each app's volume. A small window
 * that closes when the person clicks outside it. Opened from quick settings (the Sound tile), Settings > Sound and
 * the [ACTION_SOUND_PANEL] intent.
 */
class SoundPanelActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val viewModel = ViewModelProvider(this)[SoundPanelViewModel::class.java]
        setContent {
            PanelTheme {
                SoundPanel(viewModel, onOpenSettings = ::openSoundSettings)
            }
        }
    }

    private fun openSoundSettings() {
        startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        const val ACTION_SOUND_PANEL = "org.lineageos.pcsound.action.SOUND_PANEL"
    }
}
