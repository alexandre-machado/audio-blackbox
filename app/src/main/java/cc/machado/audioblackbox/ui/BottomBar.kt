package cc.machado.audioblackbox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.ui.theme.CockpitBorderStrong
import cc.machado.audioblackbox.ui.theme.CockpitPanelRaised
import cc.machado.audioblackbox.ui.theme.FlightOrange
import cc.machado.audioblackbox.ui.theme.TextDim
import cc.machado.audioblackbox.ui.theme.CautionAmber
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/** The app's screens, switched by [FloatingBottomBar]. Deliberately a hoisted
 * `enum` + `selected`/`onSelect` state, not `navigation-compose` -- three destinations do not justify
 * that dependency and its API surface. */
enum class Destination {
    DASHBOARD,
    GALLERY,
    SETTINGS,
}

/**
 * Identifies the bar's own [Surface] -- i.e. its visible rectangle, excluding the caller's margin
 * -- to the instrumented layout harness (issue #78, `ScreenLayoutTest`), which asserts that screen
 * content stays clear of exactly that rectangle. Deliberately a tag on the bar rather than on every
 * element the tests check: the bar is the one thing whose measured bounds every one of those
 * assertions needs, and deriving them from the nav items' bounds instead would silently exclude the
 * bar's own padding -- the strip PR #74's defect actually covered content with.
 */
const val FLOATING_BOTTOM_BAR_TEST_TAG = "floating_bottom_bar"

/** Test tag on the selected tab's 3dp orange top bar, so tests verify it has non-zero width. */
const val ACTIVE_TAB_INDICATOR_TEST_TAG = "active_tab_indicator"

/**
 * Flat bottom navigation built from Material 3 primitives. The legacy function and test-tag names
 * are retained for callers; the visible bar now fills the width with a top rule on the active tab.
 *
 * [cc.machado.audioblackbox.ui.MainActivity] hosts this in [androidx.compose.material3.Scaffold]'s
 * own `bottomBar` slot, not a manually `align`ed/measured overlay -- PR #74 review found that a
 * hand-rolled `Box` + `onSizeChanged` approach left the bar drawn over Dashboard content on a real
 * device (a self-measurement race, not something the JVM-only preview/test tiers could catch).
 * `Scaffold`'s `bottomBar` slot measures this composable structurally, on every layout pass, and
 * derives its content `innerPadding` from that real measurement. The Row applies navigation-bar
 * insets to its own content, keeping tabs above system controls without a guessed content offset.
 *
 * [selectable] with [Role.Tab] exposes the selected state to TalkBack at every font scale.
 */
@Composable
fun FloatingBottomBar(
    selected: Destination,
    onSelect: (Destination) -> Unit,
    modifier: Modifier = Modifier,
    hasUnseenNotices: Boolean = false,
) {
    // Flat, flush-to-bottom bar (AB-2212-02): the surface runs under the system navigation bar and
    // its content is padded by those insets, so tabs never sit beneath gesture/3-button chrome. The
    // selected tab is marked by a FlightOrange top border, not a pill.
    val enlarged = LocalDensity.current.fontScale > 1f
    val tabs = listOf(
        Destination.DASHBOARD to stringResource(R.string.nav_dashboard_label),
        Destination.GALLERY to stringResource(R.string.nav_gallery_label),
        Destination.SETTINGS to stringResource(R.string.nav_settings_label),
    )
    Surface(
        modifier = modifier.fillMaxWidth().testTag(FLOATING_BOTTOM_BAR_TEST_TAG),
        shape = RectangleShape,
        color = CockpitPanelRaised,
    ) {
        Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(CockpitBorderStrong))
        Row(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.navigationBars)
                .fillMaxWidth()
                .then(if (enlarged) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for ((destination, label) in tabs) {
                NavTab(
                    label = label,
                    isSelected = selected == destination,
                    enlarged = enlarged,
                    hasUnseenNotices = destination == Destination.SETTINGS && hasUnseenNotices,
                    onClick = { onSelect(destination) },
                )
            }
        }
        }
    }
}

@Composable
private fun RowScope.NavTab(label: String, isSelected: Boolean, enlarged: Boolean,
    hasUnseenNotices: Boolean, onClick: () -> Unit) {
    val unseenDescription = stringResource(R.string.notice_nav_unseen_cd)
    Column(
        modifier = Modifier
            .then(
                // Inside horizontalScroll maxWidth is infinite; IntrinsicSize.Max gives the Column
                // a bounded width (at least 96dp) so the 3dp indicator and centered label fill it.
                if (enlarged) Modifier.defaultMinSize(minWidth = 96.dp).width(IntrinsicSize.Max)
                else Modifier.weight(1f),
            )
            .defaultMinSize(minHeight = 56.dp)
            .then(if (hasUnseenNotices) Modifier.semantics { contentDescription = unseenDescription } else Modifier)
            .selectable(selected = isSelected, role = Role.Tab, onClick = onClick),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(if (isSelected) FlightOrange else Color.Transparent)
                .then(if (isSelected) Modifier.testTag(ACTIVE_TAB_INDICATOR_TEST_TAG) else Modifier),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 53.dp)
                .padding(horizontal = if (enlarged) 16.dp else 6.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = if (hasUnseenNotices) CautionAmber else if (isSelected) FlightOrange else TextDim,
                    maxLines = if (enlarged) 1 else 2,
                    softWrap = !enlarged,
                    textAlign = TextAlign.Center,
                )
                if (hasUnseenNotices) Box(Modifier.padding(start = 3.dp).offset(y = (-5).dp)
                    .size(7.dp).background(CautionAmber, CircleShape)
                    .testTag("avionicsUnseenLamp"))
            }
        }
    }
}
