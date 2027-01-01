package cc.machado.audioblackbox.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.notice.NoticeEntry
import cc.machado.audioblackbox.notice.NoticeType
import cc.machado.audioblackbox.ui.theme.CautionAmber
import cc.machado.audioblackbox.ui.theme.CockpitBorder
import cc.machado.audioblackbox.ui.theme.CockpitPanelRaised
import cc.machado.audioblackbox.ui.theme.RADIUS_SM
import cc.machado.audioblackbox.ui.theme.TextMuted
import java.util.Date

@Composable
private fun noticeText(entry: NoticeEntry): String = when (entry.type) {
    NoticeType.MEMORY_CUT -> stringResource(R.string.automatic_memory_cut_warning)
    NoticeType.SWITCH_FAILED -> stringResource(R.string.memory_switch_failed)
    NoticeType.ENCODER_FAILED -> entry.detail ?: stringResource(R.string.memory_encoder_failed)
    NoticeType.PARTIAL_FILE -> stringResource(R.string.memory_partial_file)
    NoticeType.SAVE_FAILED -> entry.detail ?: stringResource(R.string.dashboard_save_error_title)
    NoticeType.LIVE_FAILED -> entry.detail ?: stringResource(R.string.dashboard_forward_error_title)
    NoticeType.ERROR_LOG -> stringResource(R.string.dashboard_error_log_card_body)
}

@Composable
fun CockpitNoticeBanner(entry: NoticeEntry, onView: () -> Unit, modifier: Modifier = Modifier) {
    val ownText = entry.type == NoticeType.ENCODER_FAILED ||
        entry.type == NoticeType.SAVE_FAILED
    val body = if (ownText) noticeText(entry) else stringResource(R.string.notice_new_in_avionics)
    val action = stringResource(R.string.notice_view)
    val announcement = stringResource(R.string.notice_banner_cd, body)
    Surface(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)
            .testTag("cockpitNoticeBanner")
            .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announcement }
            .clickable(onClick = onView),
        color = CockpitPanelRaised,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(RADIUS_SM),
        border = androidx.compose.foundation.BorderStroke(1.dp, CockpitBorder),
        shadowElevation = 6.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(8.dp).background(CautionAmber, CircleShape))
            Text(body, Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(action, color = CautionAmber, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun AvionicsNoticesCard(
    entries: List<NoticeEntry>,
    onAcknowledge: (NoticeType) -> Unit,
    onViewLog: () -> Unit,
    onRetrySave: () -> Unit,
    onRetryLive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    Surface(
        modifier = modifier.fillMaxWidth().testTag("avionicsNoticesCard"),
        color = CockpitPanelRaised,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(RADIUS_SM),
        border = androidx.compose.foundation.BorderStroke(1.dp, CockpitBorder),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.notice_title_count, entries.size),
                color = CautionAmber, style = MaterialTheme.typography.titleMedium)
            entries.forEach { entry ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(noticeText(entry), style = MaterialTheme.typography.bodyMedium)
                    val context = LocalContext.current
                    Text(DateFormat.getMediumDateFormat(context).format(Date(entry.atMillis)) + " · " +
                        DateFormat.getTimeFormat(context).format(Date(entry.atMillis)),
                        color = TextMuted, style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (entry.type == NoticeType.ERROR_LOG) {
                            OutlinedButton(onClick = onViewLog) { Text(stringResource(R.string.notice_view_log)) }
                        }
                        if (entry.type == NoticeType.SAVE_FAILED) {
                            OutlinedButton(onClick = onRetrySave) { Text(stringResource(R.string.dashboard_error_action_retry)) }
                        }
                        if (entry.type == NoticeType.LIVE_FAILED) {
                            OutlinedButton(onClick = onRetryLive) { Text(stringResource(R.string.dashboard_error_action_retry)) }
                        }
                        OutlinedButton(onClick = { onAcknowledge(entry.type) }) {
                            Text(stringResource(R.string.notice_understood))
                        }
                    }
                }
            }
        }
    }
}
