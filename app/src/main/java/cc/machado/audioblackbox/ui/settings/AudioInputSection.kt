package cc.machado.audioblackbox.ui.settings

import android.media.AudioDeviceInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.audio.AudioInputDevice
import cc.machado.audioblackbox.audio.AudioInputState
import cc.machado.audioblackbox.audio.AudioLevel
import cc.machado.audioblackbox.ui.dashboard.SegmentRow
import cc.machado.audioblackbox.ui.dashboard.VuRack
import cc.machado.audioblackbox.ui.theme.AvionicsCard
import cc.machado.audioblackbox.ui.theme.AvionicsCardHeaderBar
import cc.machado.audioblackbox.ui.theme.AvionicsGreen
import cc.machado.audioblackbox.ui.theme.CautionAmber
import cc.machado.audioblackbox.ui.theme.CockpitRivetBorder
import cc.machado.audioblackbox.ui.theme.InstrumentWell
import cc.machado.audioblackbox.ui.theme.TextDim
import cc.machado.audioblackbox.ui.theme.TextMuted
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/** Read-only part 1: only an AudioRecord route confirmation can display "in use". */
@Composable
internal fun AudioInputSection(
    state: AudioInputState,
    level: Float,
    levelFlow: StateFlow<Float>?,
    recording: Boolean,
    paused: Boolean,
    noMicrophone: Boolean,
    returnedToDevice: Boolean,
) {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(60_000)
        }
    }
    val rows = state.devices + state.disconnected
    val connectedKeys = state.devices.map { it.key }.toSet()
    AvionicsCard(modifier = Modifier.fillMaxWidth().testTag("audio_input_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AvionicsCardHeaderBar(stringResource(R.string.audio_input_title))
            InstrumentWell(modifier = Modifier.testTag("audio_input_automatic_row"),
                spacing = 4.dp, verticalPadding = 6.dp) {
                Text(stringResource(R.string.audio_input_automatic),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.audio_input_automatic_description),
                    style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
            rows.forEach { device ->
                val connected = device.key in connectedKeys
                val confirmed = connected && state.actual == device.key
                val active = confirmed && (recording || paused)
                val name = inputName(device.key.type)
                val status = when {
                    !connected -> stringResource(R.string.audio_input_disconnected)
                    confirmed && paused -> stringResource(R.string.dashboard_status_paused)
                    confirmed && recording -> stringResource(R.string.audio_input_in_use)
                    noMicrophone -> stringResource(R.string.audio_input_connected)
                    recording -> stringResource(R.string.audio_input_connected)
                    paused -> stringResource(R.string.audio_input_connected)
                    else -> stringResource(R.string.audio_input_recording_off)
                }
                InstrumentWell(modifier = Modifier.testTag("audio_input_row_${device.key.type}_${device.key.id}"),
                    selected = active, spacing = 4.dp, verticalPadding = 6.dp) {
                    Text(name, style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold)
                    Text(status, style = MaterialTheme.typography.bodySmall,
                        color = if (paused && confirmed) CautionAmber else if (active) AvionicsGreen else TextMuted,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (active) {
                        if (levelFlow != null) {
                            val liveLevel by levelFlow.collectAsStateWithLifecycle()
                            VuRack(if (paused) 0f else liveLevel)
                        } else VuRack(if (paused) 0f else level)
                    } else {
                        val energy = device.previousEnergy
                        Text(if (energy == null) stringResource(R.string.audio_input_no_history) else {
                            val minutes = ((now - energy.collectedAtMillis).coerceAtLeast(0L) / 60_000L)
                            stringResource(R.string.audio_input_previous_average,
                                energy.dbfs().roundToInt().toString(),
                                minutes)
                        }, style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace, color = TextMuted)
                        val lit = energy?.let {
                            (((it.dbfs() - AudioLevel.MIN_DBFS) / -AudioLevel.MIN_DBFS) * 20)
                                .toInt().coerceIn(0, 20)
                        } ?: 0
                        SegmentRow(20, lit, { TextDim }, CockpitRivetBorder, 16.dp, 3.dp)
                    }
                }
            }
            if (rows.any { it.key.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.key.type == AudioDeviceInfo.TYPE_BLE_HEADSET }) {
                Text(stringResource(R.string.audio_input_bluetooth_warning),
                    style = MaterialTheme.typography.bodySmall, color = CautionAmber)
            }
            if (returnedToDevice && state.actual?.type == AudioDeviceInfo.TYPE_BUILTIN_MIC) {
                Text(stringResource(R.string.audio_input_return_notice),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag("audio_input_return_notice"),
                    style = MaterialTheme.typography.bodySmall, color = CautionAmber)
            }
            if (noMicrophone) {
                Text(stringResource(R.string.audio_input_no_microphone_retrying),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag("audio_input_no_microphone"),
                    style = MaterialTheme.typography.bodySmall, color = CautionAmber)
            }
        }
    }
}

@Composable
private fun inputName(type: Int): String = stringResource(when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_MIC -> R.string.audio_input_device_mic
    AudioDeviceInfo.TYPE_WIRED_HEADSET -> R.string.audio_input_wired
    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_USB_ACCESSORY -> R.string.audio_input_usb
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET ->
        R.string.audio_input_bluetooth
    else -> R.string.audio_input_other
})
