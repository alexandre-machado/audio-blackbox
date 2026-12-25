package cc.machado.audioblackbox.ui.dashboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ParentDataModifierNode
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp

/**
 * A column that gives every child the height it needs and shares what is left of the incoming
 * minimum height by [spare], also between ([gapWeight]) and around ([edgeWeight]) them. With no height to spare it is a plain column, taller than the minimum
 * if the children need it, so a scrolling parent can scroll it.
 *
 * Children without a weight are measured first at their own height. The others are asked for their
 * minimum once, then measured once with their share. The result depends only on the
 * constraints and the content: nothing is remembered between passes, so leaving a screen and coming
 * back gives the same heights. `Modifier.weight` is not enough here because weights ignore how much
 * each child needs, which would cut the longest text on short phones.
 */
@Composable
internal fun SpareHeightColumn(
    gap: Dp,
    modifier: Modifier = Modifier,
    gapWeight: Float = 0f,
    edgeWeight: Float = 0f,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier, SpareHeightPolicy(gap, gapWeight, edgeWeight))
}

/** How much of the spare height this child of [SpareHeightColumn] takes, and its minimum if given. */
@Stable
internal fun Modifier.spare(weight: Float, min: Dp = Dp.Unspecified): Modifier = this then SpareElement(weight, min)

private data class SpareElement(val weight: Float, val min: Dp) : ModifierNodeElement<SpareNode>() {
    override fun create() = SpareNode(weight, min)
    override fun update(node: SpareNode) {
        node.weight = weight
        node.min = min
    }
}

private class SpareNode(var weight: Float, var min: Dp) : Modifier.Node(), ParentDataModifierNode {
    override fun Density.modifyParentData(parentData: Any?) = SpareData(weight, min)
}

private data class SpareData(val weight: Float, val min: Dp)

private data class SpareHeightPolicy(
    val gap: Dp,
    val gapWeight: Float,
    val edgeWeight: Float,
) : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val width = constraints.maxWidth
        val gapPx = gap.roundToPx()
        val gaps = (measurables.size - 1).coerceAtLeast(0)
        val weights = measurables.map { (it.parentData as? SpareData)?.weight ?: 0f }
        val own = measurables.mapIndexed { i, m ->
            if (weights[i] > 0f) null else m.measure(Constraints(minWidth = width, maxWidth = width))
        }
        val needed = measurables.mapIndexed { i, m -> own[i]?.height ?: need(m, width) }
        val spare = constraints.minHeight - needed.sum() - gapPx * gaps
        val shares = shareSpare(spare, weights + List(gaps) { gapWeight } + edgeWeight + edgeWeight)
        val top = shares[shares.lastIndex - 1]
        val placeables = measurables.mapIndexed { i, m ->
            own[i] ?: m.measure(Constraints.fixed(width, needed[i] + shares[i]))
        }
        val height = placeables.sumOf { it.height } + gapPx * gaps + shares.drop(measurables.size).sum()
        return layout(width, height.coerceAtLeast(constraints.minHeight)) {
            var y = top
            placeables.forEachIndexed { i, p ->
                p.placeRelative(0, y)
                if (i < gaps) y += p.height + gapPx + shares[measurables.size + i]
            }
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) =
        measurables.sumOf { need(it, width) } + gap.roundToPx() * (measurables.size - 1).coerceAtLeast(0)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) =
        minIntrinsicHeight(measurables, width)

    private fun Density.need(m: IntrinsicMeasurable, width: Int): Int {
        val min = (m.parentData as? SpareData)?.min ?: Dp.Unspecified
        return if (min == Dp.Unspecified) m.minIntrinsicHeight(width) else min.roundToPx()
    }
}

/** Splits [spare] pixels by [weights], handing the rounding remainder out so the sum is exact. */
internal fun shareSpare(spare: Int, weights: List<Float>): List<Int> {
    val total = weights.sum()
    if (spare <= 0 || total <= 0f) return weights.map { 0 }
    var weightSoFar = 0f
    var given = 0
    return weights.map { w ->
        weightSoFar += w
        val upTo = if (weightSoFar >= total) spare else (spare * (weightSoFar / total)).toInt()
        (upTo - given).also { given = upTo }
    }
}
