package cc.machado.audioblackbox.ui.settings

import android.media.AudioDeviceInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import cc.machado.audioblackbox.ui.theme.FlightOrange
import cc.machado.audioblackbox.ui.theme.InstrumentWell
import cc.machado.audioblackbox.ui.theme.TextDim
import cc.machado.audioblackbox.ui.theme.TextMuted
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

internal enum class AudioInputRowStatus {
    IN_USE,
    PAUSED,
    CONNECTING,
    CONNECTED,
    RECORDING_OFF,
    DISCONNECTED,
    DISCONNECTED_RETURNS,
}

/** Pure card-visibility gate; keeps the release build untouched and exposes absent saved choices. */
internal fun shouldShowAudioInputCard(
    isTestVersion: Boolean,
    state: AudioInputState,
    recovering: Boolean,
): Boolean = isTestVersion &&
    (state.hasExternalInput || state.disconnected.isNotEmpty() ||
        state.selectedDisconnected || recovering)

/** Pure selection helper: only an unambiguous connected row or the chosen absent row is checked. */
internal fun isAudioInputRowSelected(
    state: AudioInputState,
    device: AudioInputDevice,
    connected: Boolean,
): Boolean {
    val chosenType = state.selectedType ?: return false
    if (device.key.type != chosenType) return false
    return if (connected) state.devices.count { it.key.type == chosenType } == 1
    else state.devices.none { it.key.type == chosenType }
}

/** Pure status oracle: an unconfirmed choice never renders as "in use". */
internal fun audioInputRowStatus(
    state: AudioInputState,
    device: AudioInputDevice,
    connected: Boolean,
    recording: Boolean,
    paused: Boolean,
    noMicrophone: Boolean,
): AudioInputRowStatus {
    val confirmed = connected && state.actual == device.key
    val connecting = connected && recording && state.pendingConfirmation &&
        state.requested == device.key && !confirmed
    return when {
        !connected && state.selectedType == device.key.type -> AudioInputRowStatus.DISCONNECTED_RETURNS
        !connected -> AudioInputRowStatus.DISCONNECTED
        confirmed && paused -> AudioInputRowStatus.PAUSED
        confirmed && recording -> AudioInputRowStatus.IN_USE
        connecting -> AudioInputRowStatus.CONNECTING
        noMicrophone || recording || paused -> AudioInputRowStatus.CONNECTED
        else -> AudioInputRowStatus.RECORDING_OFF
    }
}

/**
 * Test-version audio input selector: radio choice and confirmed route remain strictly separate,
 * and only a confirmed AudioRecord route can display "in use" and the live VU meter.
 */
@Composable
internal fun AudioInputSection(
    state: AudioInputState,
    level: Float,
    levelFlow: StateFlow<Float>?,
    recording: Boolean,
    paused: Boolean,
    noMicrophone: Boolean,
    returnedToDevice: Boolean,
    onSelectInput: (Int?) -> Unit,
) {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(60_000)
        }
    }
    val rows = state.devices + state.disconnected
    val connectedKeys = state.devices.map { it.key }.toSet()
    val automaticSelected = state.selectedType == null
    val radioColors = RadioButtonDefaults.colors(
        selectedColor = FlightOrange,
        unselectedColor = TextMuted,
    )
    AvionicsCard(modifier = Modifier.fillMaxWidth().testTag("audio_input_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AvionicsCardHeaderBar(
                label = stringResource(R.string.audio_input_title),
                consistentHeight = true,
            )
            Text(
                text = stringResource(R.string.audio_input_applies_immediately),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                InstrumentWell(
                    selected = automaticSelected,
                    spacing = 4.dp,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .selectable(
                            selected = automaticSelected,
                            onClick = { onSelectInput(null) },
                            role = Role.RadioButton,
                        )
                        .testTag("audio_input_automatic_row"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = automaticSelected,
                            onClick = null,
                            colors = radioColors,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.audio_input_automatic),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (automaticSelected) Color.White
                                    else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.audio_input_automatic_description),
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                            )
                        }
                    }
                }
                rows.forEach { device ->
                    val connected = device.key in connectedKeys
                    val chosen = isAudioInputRowSelected(state, device, connected)
                    val interactive = connected || chosen
                    val confirmed = connected && state.actual == device.key
                    val active = confirmed && (recording || paused)
                    val rowStatus = audioInputRowStatus(
                        state = state,
                        device = device,
                        connected = connected,
                        recording = recording,
                        paused = paused,
                        noMicrophone = noMicrophone,
                    )
                    val name = inputName(device.key.type)
                    val statusText = statusLabel(rowStatus)
                    val statusColor = when (rowStatus) {
                        AudioInputRowStatus.IN_USE -> AvionicsGreen
                        AudioInputRowStatus.PAUSED, AudioInputRowStatus.CONNECTING -> CautionAmber
                        else -> TextMuted
                    }
                    val rowModifier = Modifier
                        .then(
                            if (interactive) {
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .selectable(
                                        selected = chosen,
                                        onClick = { onSelectInput(device.key.type) },
                                        role = Role.RadioButton,
                                    )
                            } else Modifier,
                        )
                        .testTag("audio_input_row_${device.key.type}_${device.key.id}")
                    InstrumentWell(
                        modifier = rowModifier,
                        selected = chosen,
                        spacing = 6.dp,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (interactive) {
                                RadioButton(
                                    selected = chosen,
                                    onClick = null,
                                    colors = radioColors,
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (chosen) Color.White
                                        else MaterialTheme.colorScheme.onSurface,
                                )
                                if (connected) {
                                    // Reserve the taller of "Connecting…" and "In use" so the row
                                    // height stays constant when route confirmation lands.
                                    Box {
                                        Text(
                                            text = stringResource(R.string.audio_input_connecting),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.Transparent,
                                            modifier = Modifier.clearAndSetSemantics {},
                                        )
                                        Text(
                                            text = stringResource(R.string.audio_input_in_use),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.Transparent,
                                            modifier = Modifier.clearAndSetSemantics {},
                                        )
                                        Text(
                                            text = statusText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = statusColor,
                                            modifier = Modifier.semantics {
                                                liveRegion = LiveRegionMode.Polite
                                            },
                                        )
                                    }
                                } else {
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = statusColor,
                                        modifier = Modifier.semantics {
                                            liveRegion = LiveRegionMode.Polite
                                        },
                                    )
                                }
                            }
                        }
                        if (connected) {
                            val energy = device.previousEnergy
                            val historyText = previousAverageLabel(energy, now)
                            val historyLit = historySegmentCount(energy)
                            // Keep the meter slot at the max of the live VU header and both
                            // historical label variants so "Connecting…" -> "In use" never
                            // shifts layout even as previousEnergy transitions to null.
                            Box(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().alpha(0f).clearAndSetSemantics {},
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    VuRack(0f)
                                }
                                Column(
                                    modifier = Modifier.fillMaxWidth().alpha(0f).clearAndSetSemantics {},
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box {
                                        Text(
                                            text = stringResource(R.string.audio_input_previous_average, "-60", 999),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                        Text(
                                            text = stringResource(R.string.audio_input_no_history),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                    SegmentRow(20, 0, { TextDim }, CockpitRivetBorder, 16.dp, 3.dp)
                                }
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (active) {
                                        if (levelFlow != null) {
                                            val liveLevel by levelFlow.collectAsStateWithLifecycle()
                                            VuRack(if (paused) 0f else liveLevel)
                                        } else VuRack(if (paused) 0f else level)
                                    } else {
                                        Text(
                                            text = historyText,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = TextMuted,
                                        )
                                        SegmentRow(20, historyLit, { TextDim }, CockpitRivetBorder, 16.dp, 3.dp)
                                    }
                                }
                            }
                        } else {
                            val energy = device.previousEnergy
                            Text(
                                text = previousAverageLabel(energy, now),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = TextMuted,
                            )
                            SegmentRow(20, historySegmentCount(energy), { TextDim }, CockpitRivetBorder, 16.dp, 3.dp)
                        }
                    }
                }
            }
            if (rows.any { it.key.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.key.type == AudioDeviceInfo.TYPE_BLE_HEADSET }) {
                Text(stringResource(R.string.audio_input_bluetooth_warning),
                    style = MaterialTheme.typography.bodySmall, color = CautionAmber)
            }
            if (showsReturnNotice(state, returnedToDevice)) {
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

/** The text says the device microphone is recording, so the confirmed route must agree. */
internal fun showsReturnNotice(state: AudioInputState, returnedToDevice: Boolean): Boolean =
    returnedToDevice && state.actual?.type == AudioDeviceInfo.TYPE_BUILTIN_MIC

@Composable
private fun statusLabel(status: AudioInputRowStatus): String = stringResource(when (status) {
    AudioInputRowStatus.IN_USE -> R.string.audio_input_in_use
    AudioInputRowStatus.PAUSED -> R.string.dashboard_status_paused
    AudioInputRowStatus.CONNECTING -> R.string.audio_input_connecting
    AudioInputRowStatus.CONNECTED -> R.string.audio_input_connected
    AudioInputRowStatus.RECORDING_OFF -> R.string.audio_input_recording_off
    AudioInputRowStatus.DISCONNECTED -> R.string.audio_input_disconnected
    AudioInputRowStatus.DISCONNECTED_RETURNS -> R.string.audio_input_disconnected_returns
})

@Composable
private fun previousAverageLabel(
    energy: cc.machado.audioblackbox.audio.AudioInputEnergy?,
    nowMillis: Long,
): String = if (energy == null) {
    stringResource(R.string.audio_input_no_history)
} else {
    val minutes = ((nowMillis - energy.collectedAtMillis).coerceAtLeast(0L) / 60_000L)
    stringResource(
        R.string.audio_input_previous_average,
        energy.dbfs().roundToInt().toString(),
        minutes,
    )
}

private fun historySegmentCount(energy: cc.machado.audioblackbox.audio.AudioInputEnergy?): Int =
    energy?.let {
        (((it.dbfs() - AudioLevel.MIN_DBFS) / -AudioLevel.MIN_DBFS) * 20)
            .toInt().coerceIn(0, 20)
    } ?: 0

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
