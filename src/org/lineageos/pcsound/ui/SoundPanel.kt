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
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import kotlin.math.roundToInt
import org.lineageos.pcsound.AppRow
import org.lineageos.pcsound.InputChoiceRow
import org.lineageos.pcsound.OutputChoice
import org.lineageos.pcsound.R
import org.lineageos.pcsound.SoundPanelViewModel
import org.lineageos.pcsound.SpeakerState
import org.lineageos.pcsound.SystemOutput
import org.lineageos.pcsound.core.MicGains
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

// Microphones: the jack's headset and USB headsets get the headset icon, the rest a microphone, Bluetooth its own.
private val INPUT_ICONS: Map<Int, ImageVector> = mapOf(
    3 to Icons.Rounded.HeadsetMic, // TYPE_WIRED_HEADSET
    22 to Icons.Rounded.HeadsetMic, // TYPE_USB_HEADSET
    7 to Icons.Rounded.Bluetooth, // TYPE_BLUETOOTH_SCO
    26 to Icons.Rounded.Bluetooth, // TYPE_BLE_HEADSET
    9 to Icons.Rounded.Monitor, // TYPE_HDMI
)

private fun findInputIcon(type: Int): ImageVector = INPUT_ICONS[type] ?: Icons.Rounded.Mic

private val TEST_LABELS: Map<Boolean, Int> = mapOf(
    false to R.string.input_test,
    true to R.string.input_test_stop,
)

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
        InputSection(viewModel)
        SectionTitle(stringResource(R.string.panel_apps))
        if (rows.isEmpty()) {
            Text(
                stringResource(R.string.panel_no_apps),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        rows.forEach { row -> AppVolumeRow(row, choices, viewModel) }
        LinuxPerAppRow(viewModel)
        SpeakerSection(viewModel)
        TextButton(onClick = onOpenSettings, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.panel_sound_settings))
        }
    }
}

@Composable
private fun InputSection(viewModel: SoundPanelViewModel) {
    val inputs by viewModel.inputs.collectAsStateWithLifecycle()
    val isDefault by viewModel.isInputDefault.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTesting.collectAsStateWithLifecycle()
    val level by viewModel.inputLevel.collectAsStateWithLifecycle()

    SectionTitle(stringResource(R.string.panel_input))
    ChoiceRow(
        icon = Icons.Rounded.Mic,
        label = stringResource(R.string.input_android_choice),
        note = null,
        isSelected = isDefault,
        onSelect = { viewModel.selectInput(null) },
    )
    inputs.forEach { row -> InputRow(row, viewModel) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = viewModel::toggleInputTest) {
            Text(stringResource(TEST_LABELS.getValue(isTesting)))
        }
        LinearProgressIndicator(
            progress = { level },
            modifier = Modifier.weight(1f).height(6.dp),
        )
    }
}

// PcWayland's per-app players: each Linux app its own row instead of one for all. Shown while Linux sound plays, and
// while it is on, so it can always be turned off again.
@Composable
private fun LinuxPerAppRow(viewModel: SoundPanelViewModel) {
    val isOn by viewModel.isLinuxPerApp.collectAsStateWithLifecycle()
    val hasLinux by viewModel.hasLinuxRows.collectAsStateWithLifecycle()
    if (!isOn && !hasLinux) return
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.linux_per_app),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = isOn, onCheckedChange = viewModel::setLinuxPerApp)
    }
}

// Bluetooth speaker mode (#612): one switch; the line under it says what to do on the phone or computer, and a
// second switch keeps the mode on after a restart (off by default: the mode turns off at every start).
@Composable
private fun SpeakerSection(viewModel: SoundPanelViewModel) {
    val speaker by viewModel.speaker.collectAsStateWithLifecycle()
    val isKept by viewModel.isSpeakerKept.collectAsStateWithLifecycle()
    val name = viewModel.bluetoothName ?: stringResource(R.string.speaker_this_pc)

    SectionTitle(stringResource(R.string.speaker_section))
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Speaker, contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Text(
            stringResource(R.string.speaker_switch),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = speaker.isOn, onCheckedChange = viewModel::setSpeaker, enabled = !speaker.isBusy)
    }
    Text(
        describeSpeaker(speaker, name),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.speaker_keep),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = isKept, onCheckedChange = viewModel::setSpeakerKept)
    }
}

@Composable
private fun describeSpeaker(state: SpeakerState, name: String): String = when {
    state.isBusy -> stringResource(R.string.speaker_busy)
    state.isOn -> stringResource(R.string.speaker_summary_on, name)
    else -> stringResource(R.string.speaker_summary_off)
}

@Composable
private fun InputRow(row: InputChoiceRow, viewModel: SoundPanelViewModel) {
    val note = stringResource(R.string.input_call_quality).takeIf { row.isCallLink }
    ChoiceRow(findInputIcon(row.device.key.type), row.label, note, row.isSelected) { viewModel.selectInput(row) }
    row.gainDb?.let { db -> GainRow(db) { viewModel.setInputGain(row, it) } }
}

// The microphone's sensitivity, under its row: -12 to +24 dB in steps of 1, 0 leaves it as it is.
@Composable
private fun GainRow(db: Int, onChange: (Int) -> Unit) {
    Column(modifier = Modifier.padding(start = 48.dp)) {
        Text(
            stringResource(R.string.input_sensitivity, formatGain(db)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Slider(
            value = db.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = MicGains.MIN_DB.toFloat()..MicGains.MAX_DB.toFloat(),
            steps = MicGains.MAX_DB - MicGains.MIN_DB - 1,
        )
    }
}

private fun formatGain(db: Int): String = if (db > 0) "+$db dB" else "$db dB"

@Composable
private fun ChoiceRow(icon: ImageVector, label: String, note: String?, isSelected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = isSelected, onClick = onSelect)
        Icon(icon, contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            note?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
private fun OutputRow(output: SystemOutput, onSelect: () -> Unit) =
    ChoiceRow(findIcon(output.type), output.name, null, output.isSelected, onSelect)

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
    val muteLabel = stringResource(R.string.app_mute, row.label)
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val image = remember(row.id, row.icon) { row.icon.asImageBitmap() }
            IconButton(onClick = { viewModel.toggleAppMute(row) }) {
                Box(contentAlignment = Alignment.Center) {
                    Image(image, contentDescription = muteLabel, modifier = Modifier.size(28.dp))
                    MutedBadge(row.level.isMuted)
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(row.label, style = MaterialTheme.typography.bodyLarge)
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
