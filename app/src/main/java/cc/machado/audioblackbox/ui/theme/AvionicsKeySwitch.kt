package cc.machado.audioblackbox.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Cockpit key with one visual and one toggle contract for the engine and retention setting. */
@Composable
fun AvionicsKeySwitch(
    checked: Boolean,
    enabled: Boolean,
    borderColor: Color,
    trackColor: Color,
    label: String,
    stateText: String,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    faceModifier: Modifier = Modifier,
    width: Dp = 68.dp,
    height: Dp = 48.dp,
    disabledAlpha: Float = 0.5f,
    rowLabel: (@Composable () -> Unit)? = null,
) {
    val toggle = Modifier
        .toggleable(value = checked, enabled = enabled, role = Role.Switch,
            onValueChange = { onToggle() })
        .semantics {
            contentDescription = label
            stateDescription = stateText
        }
    if (rowLabel == null) {
        KeySwitchFace(checked, borderColor, trackColor, enabled, disabledAlpha,
            modifier.then(faceModifier), toggle, width, height)
    } else {
        Row(
            modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).then(toggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) { rowLabel() }
            KeySwitchFace(checked, borderColor, trackColor, enabled, disabledAlpha,
                faceModifier, Modifier, width, height)
        }
    }
}

@Composable
private fun KeySwitchFace(
    checked: Boolean,
    borderColor: Color,
    trackColor: Color,
    enabled: Boolean,
    disabledAlpha: Float,
    modifier: Modifier,
    touchModifier: Modifier,
    width: Dp,
    height: Dp,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier = modifier
            .size(width = width, height = height)
            .alpha(if (enabled) 1f else disabledAlpha)
            .clip(shape)
            .background(trackColor)
            .border(2.dp, borderColor, shape)
            .then(touchModifier)
            .padding(horizontal = 5.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .size(width = 26.dp, height = 32.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(TextStencil)
                .drawBehind {
                    val shade = 5.dp.toPx()
                    drawRect(TextMuted, topLeft = Offset(0f, size.height - shade),
                        size = Size(size.width, shade))
                },
        )
    }
}
