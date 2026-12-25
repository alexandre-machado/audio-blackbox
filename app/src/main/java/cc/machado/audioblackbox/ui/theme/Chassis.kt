package cc.machado.audioblackbox.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val RIVET_RADIUS = 3.5.dp
private val RIVET_MARGIN = 7.dp

/** How far the corner rivets of a [ChassisPlate] reach in from its edges. */
val RIVET_ZONE = RIVET_MARGIN + RIVET_RADIUS * 2

/**
 * The metal chassis: panel fill, firm 1dp frame, top highlight / bottom shade, four rivets.
 * Matches the spec's `.chassis` (docs/design/index.html), 8dp corners.
 */
@Composable
fun ChassisPlate(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(CARD_INNER_PADDING),
    spacing: Dp = 0.dp,
    showRivets: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(RADIUS_SM)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CockpitPanel)
            .border(1.dp, CockpitRivetBorder, shape)
            .drawBehind {
                drawRect(Color.White.copy(alpha = 0.10f), size = Size(size.width, 2.dp.toPx()))
                val shade = 3.dp.toPx()
                drawRect(
                    Color.Black.copy(alpha = 0.5f),
                    topLeft = Offset(0f, size.height - shade),
                    size = Size(size.width, shade),
                )
                val r = RIVET_RADIUS.toPx()
                val inset = RIVET_MARGIN.toPx() + r
                for (x in if (showRivets) listOf(inset, size.width - inset) else emptyList()) {
                    for (y in listOf(inset, size.height - inset)) {
                        drawCircle(CockpitRivet, radius = r, center = Offset(x, y))
                    }
                }
            },
    ) {
        CompositionLocalProvider(LocalContentColor provides TextStencil) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(spacing),
                content = content,
            )
        }
    }
}

/** A recessed instrument window: darkest fill, firm 2dp frame, square-ish corners. */
@Composable
fun InstrumentWell(
    modifier: Modifier = Modifier,
    verticalPadding: Dp = 12.dp,
    spacing: Dp = 10.dp,
    selected: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(RADIUS_RIVET)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CockpitWell, shape)
            .border(2.dp, if (selected) FlightOrange else CockpitRivetBorder, shape)
            .padding(horizontal = 12.dp, vertical = verticalPadding),
        // Centred, so extra height from the parent becomes even padding.
        verticalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterVertically),
    ) { CompositionLocalProvider(LocalContentColor provides TextStencil) { content() } }
}
