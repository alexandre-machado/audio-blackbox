package cc.machado.audioblackbox.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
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
import cc.machado.audioblackbox.ui.theme.CautionAmberDim
import cc.machado.audioblackbox.ui.theme.CockpitBorder
import cc.machado.audioblackbox.ui.theme.CockpitPanelRaised
import cc.machado.audioblackbox.ui.theme.RADIUS_SM
import cc.machado.audioblackbox.ui.theme.TextMuted
import cc.machado.audioblackbox.ui.theme.AvionicsCard
import cc.machado.audioblackbox.ui.theme.AvionicsCardHeaderBar
import cc.machado.audioblackbox.ui.theme.AvionicsTag
import cc.machado.audioblackbox.ui.theme.InstrumentWell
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
fun CockpitNoticeRegion(entry: NoticeEntry?, onView: () -> Unit,
    modifier: Modifier = Modifier) {
    val announcement = entry?.let { stringResource(R.string.notice_banner_cd, bannerBody(it)) }
    Box(modifier.fillMaxWidth().heightIn(min = 1.dp)
        .testTag("cockpitNoticeRegion")
        .semantics(mergeDescendants = entry != null) {
            liveRegion = LiveRegionMode.Polite
            if (announcement != null) contentDescription = announcement
        }) {
        if (entry != null) CockpitNoticeBanner(entry, onView)
    }
}

@Composable
private fun bannerBody(entry: NoticeEntry): String =
    if (entry.type == NoticeType.ENCODER_FAILED || entry.type == NoticeType.PARTIAL_FILE ||
        entry.type == NoticeType.SAVE_FAILED)
        noticeText(entry) else stringResource(R.string.notice_new_in_avionics)

@Composable
fun CockpitNoticeBanner(entry: NoticeEntry, onView: () -> Unit, modifier: Modifier = Modifier) {
    val body = bannerBody(entry)
    val action = stringResource(R.string.notice_view)
    Surface(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)
            .testTag("cockpitNoticeBanner")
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
fun AvionicsNoticesCard(
    entries: List<NoticeEntry>,
    onAcknowledge: (NoticeType) -> Unit,
    onViewLog: () -> Unit,
    onRetrySave: () -> Unit,
    onRetryLive: () -> Unit,
    canRetrySave: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    AvionicsCard(modifier = modifier.fillMaxWidth().testTag("avionicsNoticesCard")) {
        AvionicsCardHeaderBar(label = stringResource(R.string.notice_title), tag = {
            AvionicsTag(entries.size.toString(), color = CautionAmber,
                containerColor = CautionAmberDim)
        })
        entries.forEach { entry ->
            InstrumentWell(modifier = Modifier.padding(bottom = 8.dp), spacing = 4.dp) {
                Text(noticeText(entry), style = MaterialTheme.typography.bodyMedium)
                val context = LocalContext.current
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(DateFormat.getMediumDateFormat(context).format(Date(entry.atMillis)) + " · " +
                        DateFormat.getTimeFormat(context).format(Date(entry.atMillis)),
                        color = TextMuted, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.End) {
                        if (entry.type == NoticeType.ERROR_LOG) {
                            NoticeAction(stringResource(R.string.notice_view_log), onViewLog)
                        } else {
                            if ((entry.type == NoticeType.SAVE_FAILED && canRetrySave) ||
                                entry.type == NoticeType.LIVE_FAILED) {
                                NoticeAction(stringResource(R.string.dashboard_error_action_retry),
                                    if (entry.type == NoticeType.SAVE_FAILED) onRetrySave else onRetryLive)
                            }
                            NoticeAction(stringResource(R.string.notice_understood)) {
                                onAcknowledge(entry.type)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoticeAction(label: String, onClick: () -> Unit) {
    Text(label, color = CautionAmber, fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .wrapContentHeight(Alignment.CenterVertically)
            .clickable(onClick = onClick))
}
