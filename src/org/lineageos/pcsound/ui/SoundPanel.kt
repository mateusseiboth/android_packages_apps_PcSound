package org.lineageos.pcsound.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.lineageos.pcsound.AppRow
import org.lineageos.pcsound.OutputChoice
import org.lineageos.pcsound.R
import org.lineageos.pcsound.SoundPanelViewModel
import org.lineageos.pcsound.SystemOutput
import org.lineageos.pcsound.core.MuteLevel
import org.lineageos.pcsound.core.OutputGroup
import org.lineageos.pcsound.core.OutputKey

/** Icon of an output by its group: speaker, headphones and line share the sound card's icons. */
private val GROUP_ICONS: Map<String, ImageVector> = mapOf(
    OutputGroup.ANALOG to Icons.Rounded.Speaker,
    OutputGroup.DISPLAY to Icons.Rounded.Monitor,
    OutputGroup.USB to Icons.Rounded.Usb,
    OutputGroup.BLUETOOTH to Icons.Rounded.Bluetooth,
    OutputGroup.BLE to Icons.Rounded.Bluetooth,
)

// Headphones in the jack get their own icon, the rest of the sound card the speaker.
private val TYPE_ICONS: Map<Int, ImageVector> = mapOf(
    3 to Icons.Rounded.Headphones, // TYPE_WIRED_HEADSET
    4 to Icons.Rounded.Headphones, // TYPE_WIRED_HEADPHONES
    22 to Icons.Rounded.Headphones, // TYPE_USB_HEADSET
)

private fun findIcon(type: Int): ImageVector =
    TYPE_ICONS[type] ?: GROUP_ICONS[OutputGroup.of(type)] ?: Icons.AutoMirrored.Rounded.VolumeUp

private val VOLUME_ICONS: Map<Boolean, ImageVector> = mapOf(
    false to Icons.AutoMirrored.Rounded.VolumeUp,
    true to Icons.AutoMirrored.Rounded.VolumeOff,
)

@Composable
fun SoundPanel(viewModel: SoundPanelViewModel, onOpenSettings: () -> Unit) {
    val outputs by viewModel.outputs.collectAsStateWithLifecycle()
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val media by viewModel.mediaVolume.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .width(420.dp)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.panel_title), style = MaterialTheme.typography.titleLarge)
        VolumeRow(
            icon = VOLUME_ICONS.getValue(media.value == 0),
            label = stringResource(R.string.panel_volume),
            value = media.value,
            max = media.max,
            onToggle = viewModel::toggleMediaMute,
            onChange = viewModel::setMediaVolume,
        )
        SectionTitle(stringResource(R.string.panel_output))
        outputs.forEach { output -> OutputRow(output) { viewModel.selectOutput(output) } }
        SectionTitle(stringResource(R.string.panel_apps))
        if (rows.isEmpty()) {
            Text(
                stringResource(R.string.panel_no_apps),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        rows.forEach { row -> AppVolumeRow(row, choices, viewModel) }
        TextButton(onClick = onOpenSettings, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.panel_sound_settings))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun OutputRow(output: SystemOutput, onSelect: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = output.isSelected, onClick = onSelect)
        Icon(findIcon(output.type), contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Text(output.name, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun VolumeRow(
    icon: ImageVector,
    label: String,
    value: Int,
    max: Int,
    onToggle: () -> Unit,
    onChange: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onToggle) { Icon(icon, contentDescription = label) }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt()) },
            valueRange = 0f..max.toFloat(),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AppVolumeRow(row: AppRow, choices: List<OutputChoice>, viewModel: SoundPanelViewModel) {
    val muteLabel = stringResource(R.string.app_mute, row.app.label)
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val image = remember(row.app.uid) { row.app.icon.asImageBitmap() }
            IconButton(onClick = { viewModel.toggleAppMute(row) }) {
                Box(contentAlignment = Alignment.Center) {
                    Image(image, contentDescription = muteLabel, modifier = Modifier.size(28.dp))
                    MutedBadge(row.level.isMuted)
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(row.app.label, style = MaterialTheme.typography.bodyLarge)
                Slider(
                    value = row.level.percent.toFloat(),
                    onValueChange = { viewModel.setAppVolume(row, it.toInt()) },
                    valueRange = 0f..MuteLevel.MAX_PERCENT.toFloat(),
                )
            }
        }
        AppOutputPicker(row, choices) { viewModel.setAppOutput(row, it) }
    }
}

@Composable
private fun BoxScope.MutedBadge(isMuted: Boolean) {
    if (!isMuted) return
    Icon(
        Icons.AutoMirrored.Rounded.VolumeOff,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.error,
        modifier = Modifier.size(16.dp).align(Alignment.BottomEnd),
    )
}

@Composable
private fun AppOutputPicker(row: AppRow, choices: List<OutputChoice>, onPick: (OutputKey?) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    val systemLabel = stringResource(R.string.app_output_system)
    val current = row.output?.let { saved ->
        choices.firstOrNull { saved.matches(it.key) }?.name ?: stringResource(R.string.app_output_missing)
    } ?: systemLabel
    Box(modifier = Modifier.padding(start = 48.dp)) {
        TextButton(onClick = { isOpen = true }) {
            Text(stringResource(R.string.app_output_label, current))
            Icon(Icons.Rounded.ExpandMore, contentDescription = null)
        }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            DropdownMenuItem(
                text = { Text(systemLabel) },
                onClick = { isOpen = false; onPick(null) },
            )
            choices.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(choice.name) },
                    leadingIcon = { Icon(findIcon(choice.key.type), contentDescription = null) },
                    onClick = { isOpen = false; onPick(choice.key) },
                )
            }
        }
    }
}
