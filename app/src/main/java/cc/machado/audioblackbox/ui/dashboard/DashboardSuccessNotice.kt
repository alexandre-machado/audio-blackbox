package cc.machado.audioblackbox.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.ui.theme.AvionicsGreen
import cc.machado.audioblackbox.ui.theme.CockpitRivetBorder
import cc.machado.audioblackbox.ui.theme.CockpitSlate
import cc.machado.audioblackbox.ui.theme.RADIUS_SM
import cc.machado.audioblackbox.ui.theme.TextStencil
import kotlinx.coroutines.delay

const val SUCCESS_NOTICE_TEST_TAG = "dashboard_success_notice"
const val SUCCESS_LIVE_REGION_TEST_TAG = "dashboard_success_live_region"
internal const val SUCCESS_NOTICE_DURATION_MILLIS = 4_000L

internal data class SuccessNoticeText(val body: String, val announcement: String)

internal fun SaveUiState.needsOutcomeCard(): Boolean = this is SaveUiState.Error

internal fun ForwardRecordingUiState.needsOutcomeCard(): Boolean =
    this is ForwardRecordingUiState.Error ||
        (this is ForwardRecordingUiState.Success && freeLimitReached)

/**
 * Only consumed identities survive recreation. Visible text is deliberately NOT saveable.
 * Acknowledge immediately in the ViewModel too, so leaving the tab before timeout cannot replay.
 * Each independent source is tracked: an older Live result cannot reappear after a newer Save.
 */
@Composable
internal fun rememberSuccessNotice(
    save: SaveUiState,
    forward: ForwardRecordingUiState,
    onSaveConsumed: () -> Unit,
    onForwardConsumed: () -> Unit,
): SuccessNoticeText? {
    val saveSuccess = save as? SaveUiState.Success
    val forwardSuccess = (forward as? ForwardRecordingUiState.Success)?.takeUnless { it.freeLimitReached }
    val saveText = saveSuccess?.let {
        val body = stringResource(R.string.dashboard_save_success_body, it.displayName)
        SuccessNoticeText(body, stringResource(R.string.dashboard_save_outcome_announcement,
            stringResource(R.string.dashboard_save_success_title), body))
    }
    val forwardText = forwardSuccess?.let {
        val body = stringResource(R.string.dashboard_forward_success_body, it.displayName)
        SuccessNoticeText(body, stringResource(R.string.dashboard_forward_outcome_announcement,
            stringResource(R.string.dashboard_forward_success_title), body))
    }
    var consumedSave by rememberSaveable { mutableStateOf<String?>(null) }
    var consumedForward by rememberSaveable { mutableStateOf<String?>(null) }
    var visible by remember { mutableStateOf<Pair<Any, SuccessNoticeText>?>(null) }
    val consumeSave by rememberUpdatedState(onSaveConsumed)
    val consumeForward by rememberUpdatedState(onForwardConsumed)
    val accessibility = LocalAccessibilityManager.current
    val saveCard = save.takeIf { it.needsOutcomeCard() }
    val forwardCard = forward.takeIf { it.needsOutcomeCard() }
    LaunchedEffect(saveCard, forwardCard) {
        if (saveCard != null || forwardCard != null) visible = null
    }
    // A new operation retires the previous tip at once. Restarting Live briefly re-emits the old
    // success before Recording arrives, and that flash must not stay up for a whole timeout.
    val savingNow = save is SaveUiState.Exporting
    val recordingNow = forward is ForwardRecordingUiState.Recording
    LaunchedEffect(savingNow) { if (savingNow) visible = null }
    LaunchedEffect(recordingNow) { if (recordingNow) visible = null }
    LaunchedEffect(save, forward) {
        // A new operation may legitimately reuse a filename in a preview/test or custom sink.
        if (save is SaveUiState.Exporting) consumedSave = null
        if (forward is ForwardRecordingUiState.Recording) consumedForward = null
        if (forwardSuccess != null && forwardSuccess.displayName != consumedForward) {
            consumedForward = forwardSuccess.displayName
            visible = Any() to requireNotNull(forwardText)
            consumeForward()
        }
        if (saveSuccess != null && saveSuccess.displayName != consumedSave) {
            consumedSave = saveSuccess.displayName
            visible = Any() to requireNotNull(saveText)
            consumeSave()
        }
    }
    LaunchedEffect(visible) {
        if (visible != null) {
            val timeout = accessibility?.calculateRecommendedTimeoutMillis(
                originalTimeoutMillis = SUCCESS_NOTICE_DURATION_MILLIS,
                containsIcons = true,
                containsText = true,
                containsControls = false,
            ) ?: SUCCESS_NOTICE_DURATION_MILLIS
            delay(timeout)
            visible = null
        }
    }
    return visible?.second
}

/**
 * No Surface, clickable or pointerInput: this overlay cannot intercept the controls underneath.
 * The live region is always present, with non-zero bounds, and only its description changes: a
 * region mounted together with its text can go unannounced, and this tip does not wait for the user.
 */
@Composable
internal fun SuccessNotice(text: SuccessNoticeText?, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().heightIn(min = 1.dp).testTag(SUCCESS_LIVE_REGION_TEST_TAG)
            // One TalkBack stop while the tip shows, and none while the region is empty.
            .semantics(mergeDescendants = text != null) {
                liveRegion = LiveRegionMode.Polite
                if (text != null) contentDescription = text.announcement
            },
    ) {
        if (text != null) SuccessPlate(text)
    }
}

@Composable
private fun SuccessPlate(text: SuccessNoticeText) {
    val shape = RoundedCornerShape(RADIUS_SM)
    Row(
        modifier = Modifier.fillMaxWidth().testTag(SUCCESS_NOTICE_TEST_TAG)
            .background(CockpitSlate, shape).border(1.dp, CockpitRivetBorder, shape)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(AvionicsGreen, CircleShape))
        Text(
            text.body, modifier = Modifier.weight(1f), color = TextStencil,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}
