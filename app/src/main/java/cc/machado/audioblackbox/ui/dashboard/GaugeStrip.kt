package cc.machado.audioblackbox.ui.dashboard

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.telemetry.DeviceGauges
import cc.machado.audioblackbox.ui.theme.CautionAmber
import cc.machado.audioblackbox.ui.theme.CockpitRivetBorder
import cc.machado.audioblackbox.ui.theme.FlightOrange
import cc.machado.audioblackbox.ui.theme.TextMuted
import cc.machado.audioblackbox.ui.theme.TextSoft
import cc.machado.audioblackbox.ui.theme.TextStencil
import cc.machado.audioblackbox.ui.theme.WarningRed
import java.text.DecimalFormatSymbols
import kotlin.math.cos
import kotlin.math.sin

const val GAUGE_STRIP_TEST_TAG = "dashboard_gauge_strip"
/** One dial, present only where the screen has the height for it. */
const val GAUGE_DIAL_TEST_TAG = "dashboard_gauge_dial"

internal enum class GaugeLevel { NORMAL, CAUTION, WARNING }

/** What one gauge shows. [fraction] is null when there is no reading. */
internal data class Gauge(
    @StringRes val label: Int,
    val value: String,
    val fraction: Float?,
    val level: GaugeLevel,
    val charging: Boolean = false,
)

private const val NO_READING = "--"
private const val MB = 1024L * 1024L
/** Storage is counted the way Android's own settings and phone boxes count it. */
private const val GB = 1_000_000_000L

/** App memory, battery, free storage and battery temperature, in the order they are drawn. */
internal fun gaugesFor(reading: DeviceGauges): List<Gauge> {
    val heap = fraction(reading.usedHeapBytes, reading.maxHeapBytes)
    val free = reading.freeStorageBytes
    val battery = reading.batteryPercent
    val celsius = reading.batteryCelsius
    return listOf(
        Gauge(
            R.string.dashboard_gauge_heap,
            if (heap == null) NO_READING else "${reading.usedHeapBytes!! / MB}M",
            heap,
            level(heap, caution = 0.8f, warning = 0.9f),
        ),
        Gauge(
            R.string.dashboard_gauge_battery,
            battery?.let { "$it%" } ?: NO_READING,
            battery?.let { it / 100f },
            // Nothing to act on while it charges.
            if (reading.isPluggedIn) GaugeLevel.NORMAL else levelBelow(battery?.toLong(), 20L, 10L),
            charging = reading.isPluggedIn,
        ),
        Gauge(
            R.string.dashboard_gauge_storage,
            free?.let(::storageText) ?: NO_READING,
            fraction(free, reading.totalStorageBytes),
            levelBelow(free, 2 * GB, GB / 2),
        ),
        Gauge(
            R.string.dashboard_gauge_temperature,
            celsius?.let { "$it°C" } ?: NO_READING,
            // The dial spans 10 to 50 °C.
            celsius?.let { ((it - 10) / 40f).coerceIn(0f, 1f) },
            level(celsius?.toFloat(), caution = 40f, warning = 45f),
        ),
    )
}

private fun fraction(part: Long?, whole: Long?): Float? =
    if (part == null || whole == null || whole <= 0L) null else (part.toFloat() / whole).coerceIn(0f, 1f)

private fun level(value: Float?, caution: Float, warning: Float): GaugeLevel = when {
    value == null || value < caution -> GaugeLevel.NORMAL
    value < warning -> GaugeLevel.CAUTION
    else -> GaugeLevel.WARNING
}

private fun levelBelow(value: Long?, caution: Long, warning: Long): GaugeLevel = when {
    value == null || value > caution -> GaugeLevel.NORMAL
    value > warning -> GaugeLevel.CAUTION
    else -> GaugeLevel.WARNING
}

/** At most four characters, always rounded down: it never promises space that is not there. */
internal fun storageText(bytes: Long): String {
    val tenths = bytes / (GB / 10)
    return when {
        bytes < GB -> "${bytes / 1_000_000L}M"
        tenths < 100 -> "${tenths / 10}${DecimalFormatSymbols.getInstance().decimalSeparator}${tenths % 10}G"
        tenths < 10_000 -> "${tenths / 10}G"
        else -> "${tenths / 10_000}T"
    }
}

private fun GaugeLevel.color(normal: Color): Color = when (this) {
    GaugeLevel.NORMAL -> normal
    GaugeLevel.CAUTION -> CautionAmber
    GaugeLevel.WARNING -> WarningRed
}

/**
 * Four small gauges at the top of the chassis. With [showDials] each has a dial; without, on a short
 * screen or with large text, only the numbers stay, in the height of one line of text. The choice
 * depends on the screen alone, never on a reading, so a new value moves nothing.
 * A tap opens the screen with the full numbers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GaugeStrip(reading: DeviceGauges, showDials: Boolean, onOpenTelemetry: () -> Unit) {
    val gauges = gaugesFor(reading)
    val charging = stringResource(R.string.settings_consumption_battery_charging)
    val description = stringResource(
        R.string.dashboard_gauges_cd,
        gauges[0].value, gauges[1].value + if (reading.isPluggedIn) ", $charging" else "",
        gauges[2].value, gauges[3].value,
    )
    val openLabel = stringResource(R.string.dashboard_gauges_open)
    val strip = Modifier
        .fillMaxWidth()
        .testTag(GAUGE_STRIP_TEST_TAG)
        .clickable(onClickLabel = openLabel, role = Role.Button, onClick = onOpenTelemetry)
        // One sentence for the whole strip: TalkBack reads it instead of the abbreviations inside.
        .semantics { contentDescription = description }
    if (showDials) {
        Row(strip) {
            for (gauge in gauges) {
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Dial(gauge)
                    Column {
                        GaugeLabel(gauge)
                        GaugeValue(gauge)
                    }
                }
            }
        }
    } else {
        FlowRow(strip, horizontalArrangement = Arrangement.SpaceBetween) {
            for (gauge in gauges) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    GaugeLabel(gauge)
                    GaugeValue(gauge, small = true)
                }
            }
        }
    }
}

@Composable
private fun GaugeLabel(gauge: Gauge) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        GaugeText(stringResource(gauge.label), 11f, 13f, TextMuted)
        if (gauge.charging) {
            Canvas(Modifier.size(7.dp, 10.dp)) {
                val bolt = Path().apply {
                    moveTo(size.width * 0.6f, 0f)
                    lineTo(0f, size.height * 0.57f)
                    lineTo(size.width * 0.4f, size.height * 0.57f)
                    lineTo(size.width * 0.3f, size.height)
                    lineTo(size.width, size.height * 0.36f)
                    lineTo(size.width * 0.5f, size.height * 0.36f)
                    close()
                }
                drawPath(bolt, TextStencil)
            }
        }
    }
}

@Composable
private fun GaugeValue(gauge: Gauge, small: Boolean = false) =
    GaugeText(gauge.value, if (small) 12f else 14f, 16f, gauge.level.color(TextStencil))

@Composable
private fun GaugeText(text: String, size: Float, line: Float, color: Color) {
    Text(
        text = text,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = size.sp,
        lineHeight = line.sp,
        color = color,
        maxLines = 1,
        softWrap = false,
    )
}

/** An engine-instrument dial: a 270° scale open at the bottom, its filled part and a needle. */
@Composable
private fun Dial(gauge: Gauge) {
    val color = gauge.level.color(TextSoft)
    Canvas(Modifier.size(28.dp).testTag(GAUGE_DIAL_TEST_TAG)) {
        val width = 3.5.dp.toPx()
        val arc = Size(size.width - width, size.height - width)
        val corner = Offset(width / 2, width / 2)
        drawArc(CockpitRivetBorder, 135f, 270f, false, corner, arc, style = Stroke(width))
        val fraction = gauge.fraction ?: return@Canvas
        drawArc(color, 135f, 270f * fraction, false, corner, arc, style = Stroke(width))
        val angle = Math.toRadians(135.0 + 270.0 * fraction)
        val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
        drawLine(FlightOrange, center + direction * (size.width * 0.08f), center + direction * (arc.width / 2), 2.dp.toPx())
    }
}
