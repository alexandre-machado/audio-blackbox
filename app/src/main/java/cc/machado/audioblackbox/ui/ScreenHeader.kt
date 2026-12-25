package cc.machado.audioblackbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.machado.audioblackbox.ui.theme.DashedDivider
import cc.machado.audioblackbox.ui.theme.FlightOrange
import cc.machado.audioblackbox.ui.theme.TextStencil
import androidx.compose.ui.unit.Dp

const val SCREEN_HEADER_TEST_TAG = "screen_header"
const val SCREEN_SUBTITLE_TEST_TAG = "screen_subtitle"

/** Shared v3 header. Actions reserve their own space and stack below enlarged text. */
@Composable
fun ScreenHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    dividerGap: Dp = 12.dp,
    action: (@Composable () -> Unit)? = null,
) {
    val labels: @Composable () -> Unit = {
        Text(
            title, fontSize = 24.sp, lineHeight = 30.sp,
            fontWeight = FontWeight.ExtraBold, color = TextStencil,
        )
        Text(
            subtitle.uppercase(), modifier = Modifier.testTag(SCREEN_SUBTITLE_TEST_TAG),
            fontSize = 12.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold, color = FlightOrange,
        )
    }
    Column(modifier.fillMaxWidth().testTag(SCREEN_HEADER_TEST_TAG)) {
        if (action == null) {
            labels()
        } else if (LocalDensity.current.fontScale > 1.15f) {
            labels()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { action() }
        } else {
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) { labels() }
                action()
            }
        }
        Spacer(Modifier.height(dividerGap))
        DashedDivider()
    }
}
