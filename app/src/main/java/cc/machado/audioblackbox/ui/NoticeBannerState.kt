package cc.machado.audioblackbox.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.machado.audioblackbox.notice.NoticeCenter
import cc.machado.audioblackbox.notice.NoticeEntry
import cc.machado.audioblackbox.notice.NoticeType
import kotlinx.coroutines.delay

class NoticeBannerController internal constructor() {
    var entry by mutableStateOf<NoticeEntry?>(null)
        internal set
    fun dismiss() { entry = null }
}

internal fun baseNoticeDurationMillis(type: NoticeType): Int = when (type) {
    NoticeType.ENCODER_FAILED, NoticeType.PARTIAL_FILE, NoticeType.SAVE_FAILED -> 10_000
    else -> 6_000
}

/** Claims a pending notice only while Cockpit is selected. Claiming persists before display, so
 * tab changes and Activity recreation cannot replay it. */
@Composable
fun rememberNoticeBannerController(center: NoticeCenter, isSelected: Boolean): NoticeBannerController {
    val context = LocalContext.current
    val snapshot by center.state.collectAsStateWithLifecycle()
    val controller = remember(center) { NoticeBannerController() }
    LaunchedEffect(center, isSelected, snapshot.pendingBanner) {
        if (isSelected) center.claimBanner()?.let { controller.entry = it }
        else controller.dismiss()
    }
    LaunchedEffect(controller.entry) {
        val entry = controller.entry ?: return@LaunchedEffect
        val manager = context.getSystemService(AccessibilityManager::class.java)
        val duration = manager?.getRecommendedTimeoutMillis(baseNoticeDurationMillis(entry.type),
            AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS)
            ?: baseNoticeDurationMillis(entry.type)
        delay(duration.toLong())
        if (controller.entry == entry) controller.dismiss()
    }
    return controller
}
