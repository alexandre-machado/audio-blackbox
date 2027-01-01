package cc.machado.audioblackbox.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/** The same v3 chassis used on the dashboard, shared by cards and modal windows. */
@Composable
fun AvionicsCard(
    modifier: Modifier = Modifier,
    showRivets: Boolean = true,
    innerPadding: Dp = CARD_INNER_PADDING,
    content: @Composable ColumnScope.() -> Unit,
) {
    ChassisPlate(
        modifier = modifier,
        showRivets = showRivets,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(innerPadding),
        content = content,
    )
}

/** Monospace label with an optional tag at the end; the tag wraps below when both do not fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AvionicsCardHeaderBar(
    label: String,
    modifier: Modifier = Modifier,
    tag: (@Composable () -> Unit)? = null,
    labelColor: Color = TextMuted,
    consistentHeight: Boolean = false,
) {
    val minimumHeight = (40f * maxOf(1f, LocalDensity.current.fontScale)).dp
    FlowRow(
        modifier = modifier.fillMaxWidth()
            .then(if (consistentHeight) Modifier.heightIn(min = minimumHeight) else Modifier)
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            // The end padding keeps a minimum gap when label and tag share the line.
            modifier = Modifier.padding(end = 8.dp),
            text = label.uppercase(), fontFamily = FontFamily.Monospace,
            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = labelColor,
        )
        tag?.invoke()
    }
}

/**
 * Stencil tag / badge matching `docs/design/index.html`'s `.top-tag`.
 */
@Composable
fun AvionicsTag(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = FlightOrange,
    containerColor: Color = FlightOrangeContainer,
    borderColor: Color = color.copy(alpha = 0.35f),
    preserveUnitCase: Boolean = false,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(RADIUS_RIVET),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Text(
            text = if (preserveUnitCase) text.uppercase().replace(" KHZ", "\u00a0kHz")
                else text.uppercase(),
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.04.sp,
            color = avionicsTagTextColor(color),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** Bright ink for the two tag fills whose original foreground falls below 4.5:1. */
internal fun avionicsTagTextColor(color: Color): Color = when (color) {
    FlightOrange -> FlightOrangeLight
    WarningRed -> TextStencil
    else -> color
}

/**
 * A monospace label/value data-plate row that cannot overflow by construction (issue #342).
 *
 * ## Why this exists
 * #337 (the dashboard sample-rate tag) and #342 (the circular-buffer retention row) are the same
 * defect shape: a label and a value placed in a plain `Row(fillMaxWidth, SpaceBetween)` with
 * neither child weighted, so at narrow widths -- or with pt-BR's longer label text -- both
 * children measure at their own unbounded intrinsic width and the row overflows instead of
 * shrinking. That is a component-level defect, not two unrelated call-site bugs, and this is the
 * third time it has shipped on this one screen in a week. Per-call-site font-size or string
 * shortening tweaks do not close the underlying gap: the next new row would reintroduce it. This
 * primitive closes the *shape*, not just the two known instances of it -- [AvionicsCardHeaderBar]
 * above gets its own, slightly different fix (a trailing tag chip, not a value) for the same
 * reason.
 *
 * ## The structural fix
 * [label] is weighted with `fill = false` and allowed to wrap onto a second line (`maxLines = 2`)
 * before it ellipsizes -- so it yields width to [value] instead of pushing it off the card. [value]
 * is never weighted, never wraps and never ellipsizes: a partially-cut number or percentage would
 * be actively misleading (`44.1 KHZ · EST…`-shaped ambiguity, which issue #337 explicitly ruled
 * out), so it is measured at its natural width and the layout is only "safe" in the sense that the
 * *label* always yields to make room for it.
 *
 * New label/value rows on this screen (or a future one) should use this rather than a bare `Row`.
 */
@Composable
fun AvionicsLabelValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    labelColor: Color = TextMuted,
    valueColor: Color = FlightOrange,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = labelColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(end = 8.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * A softly breathing status LED: matches the annunciator's own recording indicator
 * (`DashboardScreen`'s green pulse, issue #6) exactly -- same 900ms linear tween, same
 * 0.35..1f alpha swing, reversed rather than restarted -- so every "this is live right now" light
 * in the app shares one timing and one feel, whatever colour it happens to be lit. Introduced for
 * issue #335's [AvionicsPanelButton] `pulsing` state (the orange LIVE button LED, per the owner's
 * call) and reused by the annunciator, which used to carry its own private copy of this animation.
 *
 * `clearAndSetSemantics {}` mirrors the annunciator's own dot: a purely decorative, infinitely
 * animating node has nothing a screen reader should announce, and TalkBack polling an
 * `infiniteRepeatable` for a description would be actively unhelpful.
 */
@Composable
fun PulsingDot(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 10.dp,
) {
    val transition = rememberInfiniteTransition(label = "avionics-pulse")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "avionics-pulse-alpha",
    )
    Box(
        modifier = modifier
            .size(size)
            .alpha(alpha)
            .background(color, CircleShape)
            .clearAndSetSemantics {},
    )
}

/** How far the tag must be pulled before releasing it counts as removing it (issue #284). */
val RBF_PULL_THRESHOLD = 72.dp

/** How far the tag slides in from as it is put back on the panel. */
private val RBF_ENTRY_SLIDE = 24.dp

private const val RBF_ENTRY_DURATION_MS = 320

/** How much further the tag carries on in the pull direction as it comes off the panel. */
private val RBF_EXIT_TRAVEL = 40.dp

private const val RBF_EXIT_DURATION_MS = 180

/** Degrees the tag swings about its grommet at a full-threshold pull. */
private const val RBF_MAX_SWING_DEGREES = 7f

/**
 * "REMOVE BEFORE FLIGHT" ribbon / tag banner matching `docs/design/index.html`'s `.rbf-tag`.
 * Rendered when capture is idle / on standby.
 *
 * Pass [onRemove] to make it behave like the real thing: the tag can be dragged off the panel in
 * any direction, and letting go past [RBF_PULL_THRESHOLD] removes it and runs [onRemove] once
 * (issue #284). Left null -- the default -- it is the passive banner it has always been.
 *
 * This is deliberately an *extra* path to the same action, never the only one. The dashboard's
 * engine `Switch` stays exactly where it was and does exactly the same thing; a drag is a nicer
 * way to reach it, not a toll gate in front of it. Accordingly the gesture is never the only
 * affordance: when it is live the tag also carries a named accessibility action
 * ([removeActionLabel]) so TalkBack, Switch Access and keyboard users get the same one-step route
 * without having to produce a drag, and the tag's own text stays readable as plain status.
 *
 * A dragging tag needs a host that neither clips it nor lets it take part in the layout, and this
 * composable does not provide one -- it is an ordinary `fillMaxWidth()` Surface. On the dashboard
 * that host is `RbfTagOverlay` in `DashboardScreen`, which lays it over the mic-input-level rack
 * outside the card's clipping `Surface`. While it is away from its resting place it is painted by
 * the window's [LiftOverlayHost], above every other component; with no such host around it, the tag
 * is cut off at the first ancestor that clips.
 *
 * @param onRemove invoked at most once, when the tag is pulled clear. Null makes the tag inert.
 * @param removeEnabled mirrors the engine switch's own enabled gate; false freezes the gesture in
 *   place (the tag does not even move) so the two controls can never disagree about whether the
 *   recorder may be armed right now.
 * @param removeActionLabel the accessibility-action label. Required for the action to be offered.
 * @param playEntryAnimation true when the tag is being put *back* on the panel, so it slides and
 *   fades in instead of appearing between two frames. False on first render, so the screen does
 *   not animate on arrival.
 */
@Composable
fun RemoveBeforeFlightTag(
    text: String,
    modifier: Modifier = Modifier,
    onRemove: (() -> Unit)? = null,
    removeEnabled: Boolean = true,
    removeActionLabel: String? = null,
    playEntryAnimation: Boolean = false,
) {
    val animationsEnabled = rememberSystemAnimationsEnabled()
    val density = LocalDensity.current
    val thresholdPx = with(density) { RBF_PULL_THRESHOLD.toPx() }
    val entrySlidePx = with(density) { RBF_ENTRY_SLIDE.toPx() }
    val exitTravelPx = with(density) { RBF_EXIT_TRAVEL.toPx() }

    val currentOnRemove by rememberUpdatedState(onRemove)
    val gate = remember(thresholdPx) {
        RemoveBeforeFlightDragGate(thresholdPx) { currentOnRemove?.invoke() }
    }
    val gestureLive = onRemove != null && removeEnabled
    gate.enabled = gestureLive

    val scope = rememberCoroutineScope()
    val offset = remember {
        Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)
    }

    // 0 = just being put back on the panel, 1 = settled. Starts settled unless this is a return
    // and the user still wants animations, so neither a cold start nor an animations-off device
    // ever sees a transition here.
    val entry = remember {
        Animatable(if (playEntryAnimation && animationsEnabled) 0f else 1f)
    }

    // 1 = on the panel, 0 = off it. Only the successful pull drives this, so it is separate from
    // [entry]: a tag being put back on the panel and a tag coming off it are different motions in
    // opposite directions, and multiplying the two alphas keeps either one from having to know
    // about the other.
    val departure = remember { Animatable(1f) }

    LaunchedEffect(entry) {
        if (entry.value != 1f) {
            entry.animateTo(1f, tween(RBF_ENTRY_DURATION_MS, easing = FastOutSlowInEasing))
        }
    }

    suspend fun settleHome() {
        if (animationsEnabled) {
            offset.animateTo(
                targetValue = Offset.Zero,
                animationSpec = spring(
                    dampingRatio = 0.42f,
                    stiffness = Spring.StiffnessLow,
                    visibilityThreshold = Offset.VisibilityThreshold,
                ),
            )
        } else {
            offset.snapTo(Offset.Zero)
        }
    }

    fun settleBack() {
        scope.launch { settleHome() }
    }

    /**
     * The exit motion for a successful pull: the tag keeps going the way it was pulled and fades
     * out, instead of hanging at the release position for the whole pending window (PR #320 review,
     * `@rev` finding 5). With animations off it goes straight to that animation's end state -- off
     * the panel -- which is a loss of motion, never of function.
     */
    fun peelOff() {
        scope.launch {
            if (!animationsEnabled) {
                departure.snapTo(0f)
                return@launch
            }
            val released = offset.value
            val travelled = released.getDistance()
            val direction = if (travelled > 0f) released / travelled else Offset(1f, 0f)
            launch {
                offset.animateTo(
                    targetValue = released + direction * exitTravelPx,
                    animationSpec = tween(RBF_EXIT_DURATION_MS, easing = FastOutSlowInEasing),
                )
            }
            departure.animateTo(0f, tween(RBF_EXIT_DURATION_MS, easing = LinearEasing))
        }
    }

    // What happens when the gesture stops or starts being live while the tag is still composed.
    // Both directions matter, and neither used to be handled (PR #320 review, `@rev` findings 1 and
    // 2): the tag stays on the panel through the whole pending window, and comes back to it
    // whenever a start fails into `Error` or `toggleEngine`'s timeout backstop clears `pending`
    // with the recorder still idle.
    LaunchedEffect(gate, gestureLive) {
        if (gestureLive) {
            // The pull did not take. Give the drag route back and refit the tag, rather than
            // leaving a dead affordance lying where the finger dropped it.
            if (gate.rearm()) {
                offset.snapTo(Offset.Zero)
                departure.snapTo(1f)
                if (animationsEnabled) {
                    entry.snapTo(0f)
                    entry.animateTo(1f, tween(RBF_ENTRY_DURATION_MS, easing = FastOutSlowInEasing))
                } else {
                    entry.snapTo(1f)
                }
            }
        } else if (gate.standDown()) {
            // The detector has just been uninstalled mid-drag, so no onDragEnd/onDragCancel is
            // coming for the gesture in progress. Put the tag back by hand.
            settleHome()
        }
    }

    // Only claim touches while the gesture can actually do something. The tag sits inside the
    // dashboard's vertical scroll and detectDragGestures consumes the slop crossing as soon as it
    // wins the pointer, so an always-installed detector would swallow scrolls that start on the
    // tag even in the states where the tag refuses to move.
    val pullGesture = if (!gestureLive) {
        Modifier
    } else {
        Modifier.pointerInput(gate) {
            detectDragGestures(
                onDragStart = {
                    scope.launch {
                        offset.stop()
                        offset.snapTo(Offset(gate.offsetX, gate.offsetY))
                    }
                },
                onDrag = { change, delta ->
                    if (gate.drag(delta.x, delta.y)) {
                        change.consume()
                        scope.launch { offset.snapTo(Offset(gate.offsetX, gate.offsetY)) }
                    }
                },
                onDragEnd = {
                    // The gate runs onRemove itself on a PULL; all that is left here is the
                    // motion -- home if it was not pulled far enough, off the panel if it was.
                    when (gate.release()) {
                        RemoveBeforeFlightDragGate.Release.SPRING_BACK -> settleBack()
                        RemoveBeforeFlightDragGate.Release.PULL -> peelOff()
                        RemoveBeforeFlightDragGate.Release.INERT -> Unit
                    }
                },
                onDragCancel = {
                    if (gate.cancel() == RemoveBeforeFlightDragGate.Release.SPRING_BACK) {
                        settleBack()
                    }
                },
            )
        }
    }

    fun transform() = LiftTransform(
        translation = Offset(offset.value.x - (1f - entry.value) * entrySlidePx, offset.value.y),
        // A real tag hangs off its grommet, so it swings rather than sliding flat.
        rotationDegrees = (offset.value.x / thresholdPx).coerceIn(-1f, 1f) * RBF_MAX_SWING_DEGREES,
        alpha = entry.value * departure.value,
    )
    // Off its resting place, the tag is painted above everything in the window, tabs included.
    val away by remember { derivedStateOf { offset.value != Offset.Zero } }
    val (restingPlace, liftedDrawing) = liftAboveWindow(away, ::transform)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(restingPlace)
            .graphicsLayer {
                val now = transform()
                translationX = now.translation.x
                translationY = now.translation.y
                alpha = now.alpha
                rotationZ = now.rotationDegrees
                transformOrigin = TransformOrigin(0f, 0.5f)
            }
            .then(liftedDrawing)
            .then(pullGesture)
            .semantics(mergeDescendants = true) {
                val action = currentOnRemove
                if (action != null && removeEnabled && removeActionLabel != null) {
                    customActions = listOf(
                        CustomAccessibilityAction(removeActionLabel) {
                            action()
                            true
                        },
                    )
                }
            },
        shape = RoundedCornerShape(RADIUS_RIVET),
        color = SafetyRedTag,
        border = BorderStroke(1.dp, WarningRed),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Grommet circle
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(Color.White, CircleShape)
                    .border(1.5.dp, Color(0xFF7F1D1D), CircleShape),
            )
            Text(
                text = text.uppercase(),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.08.sp,
                color = Color.White,
            )
        }
    }
}

/**
 * Flight Data Recorder (FDR) Flight Tape / Buffer RAM progress ruler track
 * matching `docs/design/index.html`'s `.tape-ruler-track` and `.tape-fill`.
 */
@Composable
fun FlightTapeRulerTrack(
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    val clampedFraction = fraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(14.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF1E293B)),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val width = size.width
            val height = size.height
            val tickSpacing = 8.dp.toPx()
            val tickCount = (width / tickSpacing).toInt()

            // Draw ruler tick marks
            for (i in 0..tickCount) {
                val x = i * tickSpacing
                drawLine(
                    color = Color.White.copy(alpha = 0.12f),
                    start = Offset(x, 0f),
                    end = Offset(x, height),
                    strokeWidth = 1.dp.toPx(),
                )
            }

            // Draw orange tape fill
            if (clampedFraction > 0f) {
                val fillWidth = width * clampedFraction
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color(0xFFEA580C),
                            FlightOrange,
                            FlightOrangeLight,
                        ),
                        startX = 0f,
                        endX = fillWidth,
                    ),
                    topLeft = Offset.Zero,
                    size = Size(fillWidth, height),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                )

                // White leading needle mark
                val needleWidth = 3.dp.toPx()
                val needleX = (fillWidth - needleWidth).coerceAtLeast(0f)
                drawRect(
                    color = Color.White,
                    topLeft = Offset(needleX, 0f),
                    size = Size(needleWidth, height),
                )
            }
        }
    }
}

/**
 * Dashed divider matching `docs/design/index.html`'s `1px dashed rgba(255, 255, 255, 0.1)`.
 */
@Composable
fun DashedDivider(
    modifier: Modifier = Modifier,
    color: Color = Color.White.copy(alpha = 0.12f),
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp),
    ) {
        drawLine(
            color = color,
            start = Offset(0f, 0f),
            end = Offset(size.width, 0f),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()), 0f),
        )
    }
}

/**
 * The first avionics-themed dialog/modal primitive in this design system (issue #346: no such
 * primitive existed before this issue -- every full-screen overlay on this codebase up to now was
 * either an inline card in a `Column` or a stock `AlertDialog`/`Toast`). Built directly on
 * [androidx.compose.ui.window.Dialog] rather than Material 3's `AlertDialog`/`BasicAlertDialog`:
 * those size themselves to their text content, which does not fit a scrollable *list* (this
 * primitive's reason for existing -- issue #346's paginated error list), and their fixed
 * title/text/button slots do not leave room for [AvionicsCardHeaderBar]-style chrome.
 *
 * Renders an [AvionicsCard] inside the platform [Dialog] window, capped to 92% of the available
 * width and 80% of the available height so it never runs edge-to-edge or off the bottom of a
 * short/rotated screen -- [content] is responsible for making its own body scrollable if it can
 * exceed that height (issue #346's list does, via `LazyColumn`).
 *
 * [title] renders through the same [AvionicsCardHeaderBar] every other avionics card uses, so a
 * long pt-BR title wraps like any other card header, including at 200% text, rather
 * than needing its own overflow handling -- see [AvionicsCardHeaderBar]'s own doc for why that
 * matters at this screen's narrowest supported width.
 */
@Composable
fun AvionicsModal(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    titleColor: Color = TextMuted,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            AvionicsCard(
                modifier = modifier
                    .widthIn(max = maxWidth * 0.92f)
                    .heightIn(max = maxHeight * 0.8f),
                content = {
                    AvionicsCardHeaderBar(label = title, labelColor = titleColor)
                    content()
                },
            )
        }
    }
}

/** Small confirmations use the same chassis and scroll all content at large text. */
@Composable
fun AvionicsConfirmation(
    onDismissRequest: () -> Unit,
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    dismissLabel: String? = null,
    confirmColor: Color = FlightOrange,
    titleColor: Color = TextStencil,
) {
    AvionicsModal(onDismissRequest = onDismissRequest, title = title, titleColor = titleColor) {
        AvionicsConfirmationContent(message, confirmLabel, onConfirm, dismissLabel, onDismissRequest, confirmColor)
    }
}

/** The body of [AvionicsConfirmation], outside the platform window so tests can lay it out at any size. */
@Composable
internal fun AvionicsConfirmationContent(
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    dismissLabel: String?,
    onDismiss: () -> Unit,
    confirmColor: Color = FlightOrange,
) {
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(message, color = TextMuted, style = MaterialTheme.typography.bodyMedium)
        androidx.compose.material3.OutlinedButton(
            onClick = onConfirm, shape = RoundedCornerShape(RADIUS_SM),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(confirmLabel, color = confirmColor) }
        if (dismissLabel != null) {
            androidx.compose.material3.OutlinedButton(
                onClick = onDismiss, shape = RoundedCornerShape(RADIUS_SM),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(dismissLabel, color = TextMuted) }
        }
    }
}
