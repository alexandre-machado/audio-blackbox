package cc.machado.audioblackbox.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced

/** Where a lifted element is drawn: its resting place plus this. Rotation is around its left-centre. */
internal class LiftTransform(val translation: Offset, val rotationDegrees: Float, val alpha: Float)

/**
 * Draws one lifted element above the whole window.
 *
 * `zIndex` only orders siblings, and a scroll viewport clips whatever leaves it, so an element that
 * lives inside a screen can never be painted over the pinned buttons or the tab bar from there.
 * Only the painting moves up here: layout, touch and accessibility stay with the element itself.
 */
internal class LiftOverlayState {
    var coordinates: LayoutCoordinates? = null
    var lifted by mutableStateOf<Lifted?>(null)

    /** Coordinates are not observable, so a lifted element that is moved by its parent says so here. */
    var moves by mutableIntStateOf(0)

    class Lifted(
        val layer: GraphicsLayer,
        val coordinates: () -> LayoutCoordinates?,
        val transform: () -> LiftTransform,
    )
}

internal val LocalLiftOverlay = staticCompositionLocalOf<LiftOverlayState?> { null }

/** Hosts [content] with a drawing layer on top of it for whatever uses [liftAboveWindow] inside. */
@Composable
internal fun LiftOverlayHost(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val state = remember { LiftOverlayState() }
    CompositionLocalProvider(LocalLiftOverlay provides state) {
        Box(modifier = modifier, propagateMinConstraints = true) {
            content()
            // No pointer input and no semantics, so it never takes a touch or a focus stop.
            Spacer(
                Modifier
                    .matchParentSize()
                    .onPlaced { state.coordinates = it }
                    .drawBehind {
                        val lifted = state.lifted ?: return@drawBehind
                        state.moves // Redraw when the resting place moves under a finger held still.
                        val host = state.coordinates?.takeIf { it.isAttached } ?: return@drawBehind
                        val source = lifted.coordinates()?.takeIf { it.isAttached } ?: return@drawBehind
                        val transform = lifted.transform()
                        val origin = host.localPositionOf(source, Offset.Zero) + transform.translation
                        lifted.layer.alpha = transform.alpha
                        withTransform({
                            translate(origin.x, origin.y)
                            rotate(transform.rotationDegrees, Offset(0f, source.size.height / 2f))
                        }) { drawLayer(lifted.layer) }
                    },
            )
        }
    }
}

/**
 * While [lifted], paints this element in the window's [LiftOverlayHost] instead of in place. Without
 * a host (previews, isolated tests) it is painted in place, as if this modifier were not there.
 *
 * Returns the two halves the caller must put around its own `graphicsLayer`: the first outside it,
 * to know the resting place, and the second inside it, to hand over the untransformed drawing.
 */
@Composable
internal fun liftAboveWindow(lifted: Boolean, transform: () -> LiftTransform): Pair<Modifier, Modifier> {
    val host = LocalLiftOverlay.current ?: return Modifier to Modifier
    val layer = rememberGraphicsLayer()
    val source = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val currentTransform by rememberUpdatedState(transform)
    DisposableEffect(host, layer, lifted) {
        val entry = LiftOverlayState.Lifted(layer, { source[0] }, { currentTransform() })
        if (lifted) host.lifted = entry
        onDispose { if (host.lifted === entry) host.lifted = null }
    }
    // Both modifiers stay in the chain at rest too: a chain that changed shape as the drag started
    // could restart the pointer input that is tracking it.
    val restingPlace = remember(host, layer) {
        Modifier.onGloballyPositioned {
            source[0] = it
            if (host.lifted?.layer === layer) host.moves++
        }
    }
    return restingPlace to
        Modifier.drawWithContent {
            // Follows the host's own state, so the element is always painted exactly once.
            if (host.lifted?.layer === layer) {
                layer.record { this@drawWithContent.drawContent() }
            } else {
                drawContent()
            }
        }
}
