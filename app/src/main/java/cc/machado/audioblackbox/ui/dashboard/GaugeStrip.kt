package cc.machado.audioblackbox.ui.dashboard

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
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

private val LABEL_SIZE = 11.sp
private val DIAL_VALUE_SIZE = 14.sp
private val INLINE_VALUE_SIZE = 12.sp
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
            // The longest window is allowed to fill 85% (DeviceMemoryBudget), so that is not an alert.
            level(heap, caution = 0.9f, warning = 0.95f),
        ),
        Gauge(
            R.string.dashboard_gauge_battery,
            battery?.let { "$it%" } ?: NO_READING,
            battery?.let { it / 100f },
            // Nothing to act on while it charges.
            if (reading.isCharging) GaugeLevel.NORMAL else levelBelow(battery?.toLong(), 20L, 10L),
            charging = reading.isCharging,
        ),
        Gauge(
            R.string.dashboard_gauge_storage,
            free?.let(::storageText) ?: NO_READING,
            fraction(free, reading.totalStorageBytes),
            levelBelow(free, 2 * GB, GB / 2),
        ),
        Gauge(
            R.string.dashboard_gauge_temperature,
            celsius?.let(::celsiusText) ?: NO_READING,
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

/** At most four characters: the unit's letter gives way to the sign of a very cold battery. */
internal fun celsiusText(celsius: Int): String = if (celsius < -9) "$celsius°" else "$celsius°C"

/** How the strip is arranged. Chosen from the screen, text size and language, never from a reading. */
internal enum class GaugeLayout(val columns: Int) { DIALS(4), ONE_LINE(4), TWO_LINES(2), FOUR_LINES(1) }

/** Every value fits in this many characters, so its room can be reserved before it is known. */
private const val VALUE_CHARS = 4
private const val MONOSPACE_ADVANCE = 0.6f
private val DIAL_SIZE = 28.dp
private val DIAL_GAP = 5.dp
private val INLINE_GAP = 4.dp
private val BOLT_WIDTH = 7.dp
private val BOLT_GAP = 2.dp
/** Kept free between neighbours, and absorbs rounding. */
private val SLOT_GAP = 4.dp

private val GAUGE_LABELS = listOf(
    R.string.dashboard_gauge_heap, R.string.dashboard_gauge_battery,
    R.string.dashboard_gauge_storage, R.string.dashboard_gauge_temperature,
)

/** Label width of each gauge, the battery's with its charging bolt whether or not it is lit. */
@Composable
private fun labelWidths(): List<Dp> {
    val advance = with(LocalDensity.current) { LABEL_SIZE.toDp() } * MONOSPACE_ADVANCE
    return GAUGE_LABELS.map { label ->
        advance * stringResource(label).length +
            if (label == R.string.dashboard_gauge_battery) BOLT_GAP + BOLT_WIDTH else 0.dp
    }
}

@Composable
private fun inlineSlots(): List<Dp> {
    val value = with(LocalDensity.current) { INLINE_VALUE_SIZE.toDp() } * MONOSPACE_ADVANCE * VALUE_CHARS.toFloat()
    return labelWidths().map { it + INLINE_GAP + value + SLOT_GAP }
}

/** The richest layout whose every slot holds its longest reading in [width]. */
@Composable
internal fun gaugeLayout(width: Dp, roomForDials: Boolean): GaugeLayout {
    val value = with(LocalDensity.current) { DIAL_VALUE_SIZE.toDp() } * MONOSPACE_ADVANCE * VALUE_CHARS.toFloat()
    val dialSlot = DIAL_SIZE + DIAL_GAP + maxOf(labelWidths().max(), value)
    val slots = inlineSlots()
    return when {
        roomForDials && dialSlot * 4 <= width -> GaugeLayout.DIALS
        slots.fold(0.dp) { sum, slot -> sum + slot } <= width -> GaugeLayout.ONE_LINE
        slots.max() * 2 <= width -> GaugeLayout.TWO_LINES
        else -> GaugeLayout.FOUR_LINES
    }
}

/** What TalkBack says for a gauge: whole units, and in words what the colour says. */
@Composable
private fun spoken(gauge: Gauge): String {
    if (gauge.value == NO_READING) return stringResource(R.string.dashboard_gauge_unavailable)
    val value = when (gauge.value.last()) {
        'M', 'G', 'T' -> "${gauge.value.dropLast(1)} ${gauge.value.last()}B"
        else -> gauge.value
    }
    val state = when {
        gauge.level == GaugeLevel.CAUTION -> stringResource(R.string.dashboard_gauge_caution)
        gauge.level == GaugeLevel.WARNING -> stringResource(R.string.dashboard_gauge_critical)
        gauge.charging -> stringResource(R.string.settings_consumption_battery_charging)
        else -> return value
    }
    return "$value, $state"
}

/**
 * Four small gauges at the top of the chassis, with dials where [layout] has room for them and only
 * the numbers elsewhere. Every gauge has a fixed slot, so a new value moves nothing.
 * A tap opens the screen with the memory and battery details.
 */
@Composable
internal fun GaugeStrip(reading: DeviceGauges, layout: GaugeLayout, onOpenTelemetry: () -> Unit) {
    val gauges = gaugesFor(reading)
    val description = stringResource(
        R.string.dashboard_gauges_cd, spoken(gauges[0]), spoken(gauges[1]), spoken(gauges[2]), spoken(gauges[3]),
    )
    // Side by side, a longer label gets the wider slot; stacked columns stay aligned.
    val slots = if (layout == GaugeLayout.ONE_LINE) inlineSlots() else null
    Column(
        Modifier
            .fillMaxWidth()
            .testTag(GAUGE_STRIP_TEST_TAG)
            .clickable(
                onClickLabel = stringResource(R.string.dashboard_gauges_open),
                role = Role.Button,
                onClick = onOpenTelemetry,
            )
            // One sentence for the whole strip: TalkBack reads it instead of the abbreviations inside.
            .semantics { contentDescription = description },
    ) {
        for (row in gauges.indices.chunked(layout.columns)) {
            Row {
                for (index in row) {
                    val gauge = gauges[index]
                    val inline = layout != GaugeLayout.DIALS
                    Row(
                        Modifier.weight(slots?.get(index)?.value ?: 1f),
                        horizontalArrangement = Arrangement.spacedBy(if (inline) INLINE_GAP else DIAL_GAP),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (inline) {
                            GaugeLabel(gauge)
                            GaugeValue(gauge, INLINE_VALUE_SIZE)
                        } else {
                            Dial(gauge)
                            Column {
                                GaugeLabel(gauge)
                                GaugeValue(gauge, DIAL_VALUE_SIZE)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GaugeLabel(gauge: Gauge) {
    Row(horizontalArrangement = Arrangement.spacedBy(BOLT_GAP), verticalAlignment = Alignment.CenterVertically) {
        GaugeText(stringResource(gauge.label), LABEL_SIZE, 13.sp, TextMuted)
        if (gauge.charging) {
            Canvas(Modifier.size(BOLT_WIDTH, 10.dp)) {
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
private fun GaugeValue(gauge: Gauge, size: TextUnit) =
    GaugeText(gauge.value, size, 16.sp, gauge.level.color(TextStencil))

@Composable
private fun GaugeText(text: String, size: TextUnit, line: TextUnit, color: Color) {
    Text(
        text = text,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = size,
        lineHeight = line,
        color = color,
        maxLines = 1,
        softWrap = false,
    )
}

/** An engine-instrument dial: a 270° scale open at the bottom, its filled part and a needle. */
@Composable
private fun Dial(gauge: Gauge) {
    val color = gauge.level.color(TextSoft)
    Canvas(Modifier.size(DIAL_SIZE).testTag(GAUGE_DIAL_TEST_TAG)) {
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
