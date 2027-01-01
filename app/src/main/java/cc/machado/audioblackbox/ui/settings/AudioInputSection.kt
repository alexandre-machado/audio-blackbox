package cc.machado.audioblackbox.ui.settings

import android.media.AudioDeviceInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.audio.AudioInputDevice
import cc.machado.audioblackbox.audio.AudioInputState
import cc.machado.audioblackbox.audio.AudioLevel
import cc.machado.audioblackbox.ui.dashboard.SegmentRow
import cc.machado.audioblackbox.ui.dashboard.VuRack
import cc.machado.audioblackbox.ui.theme.AvionicsCard
import cc.machado.audioblackbox.ui.theme.AvionicsCardHeaderBar
import cc.machado.audioblackbox.ui.theme.CockpitRivetBorder
import cc.machado.audioblackbox.ui.theme.InstrumentWell
import cc.machado.audioblackbox.ui.theme.TextDim
import cc.machado.audioblackbox.ui.theme.TextMuted
import kotlinx.coroutines.delay

/** Read-only part 1: only an AudioRecord route confirmation can display "in use". */
@Composable
internal fun AudioInputSection(
    state: AudioInputState,
    lastExternalInputs: List<AudioInputDevice>,
    level: Float,
    recording: Boolean,
) {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(60_000)
        }
    }
    val connectedKeys = state.devices.map { it.key }.toSet()
    val disconnected = lastExternalInputs.filter { it.key !in connectedKeys }
    val rows = state.devices + disconnected
    AvionicsCard(modifier = Modifier.fillMaxWidth().testTag("audio_input_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AvionicsCardHeaderBar(stringResource(R.string.audio_input_title))
            Text(stringResource(R.string.audio_input_automatic),
                style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.audio_input_automatic_description),
                style = MaterialTheme.typography.bodySmall, color = TextMuted)
            rows.forEach { device ->
                HorizontalDivider(color = CockpitRivetBorder)
                val connected = device.key in connectedKeys
                val active = connected && state.actual == device.key && recording
                val name = inputName(device.key.type)
                val status = when {
                    !connected -> stringResource(R.string.audio_input_disconnected)
                    active -> stringResource(R.string.audio_input_in_use)
                    recording -> stringResource(R.string.audio_input_connected)
                    else -> stringResource(R.string.audio_input_recording_off)
                }
                InstrumentWell(modifier = Modifier.testTag("audio_input_row_${device.key.type}_${device.key.id}")) {
                    Text(name, style = MaterialTheme.typography.titleSmall)
                    Text(status, style = MaterialTheme.typography.bodySmall, color = TextMuted,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (active) {
                        VuRack(level)
                    } else {
                        val energy = device.previousEnergy
                        Text(if (energy == null) stringResource(R.string.audio_input_no_history) else {
                            val minutes = ((now - energy.collectedAtMillis).coerceAtLeast(0L) / 60_000L)
                            stringResource(R.string.audio_input_previous_average,
                                "%.1f".format(java.util.Locale.ROOT, energy.dbfs()),
                                minutes.coerceAtLeast(1L))
                        }, style = MaterialTheme.typography.bodySmall, color = TextDim)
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
                    style = MaterialTheme.typography.bodySmall, color = TextMuted)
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
