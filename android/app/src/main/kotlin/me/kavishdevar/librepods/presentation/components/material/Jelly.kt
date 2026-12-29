package me.kavishdevar.librepods.presentation.components.material

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.positionChangedIgnoreConsumed
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Makes a button feel like jelly: it swells under the finger, stretches after it when pulled aside,
 * and wobbles back when released. Taps work as usual; a long pull counts as playing, not as a tap.
 */
fun Modifier.jelly(enabled: Boolean = true): Modifier = if (enabled) this then JellyElement else this

private data object JellyElement : ModifierNodeElement<JellyNode>() {
    override fun create() = JellyNode()
    override fun update(node: JellyNode) = Unit
    override fun InspectorInfo.inspectableProperties() {
        name = "jelly"
    }
}

private class JellyNode : DelegatingNode(), LayoutModifierNode {
    private val pull = Animatable(Offset.Zero, Offset.VectorConverter, Offset(0.5f, 0.5f))
    private val press = Animatable(0f)

    init {
        delegate(SuspendingPointerInputModifierNode { follow() })
    }

    private suspend fun PointerInputScope.follow() {
        val limit = 20.dp.toPx()
        val playDistance = 30.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            coroutineScope.launch { press.animateTo(1f, spring(0.55f, 900f)) }
            var playing = false
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    val distance = change.position - down.position
                    // From here on neither a tap nor scrolling can come out of it
                    if (abs(distance.x) > playDistance && abs(distance.x) > abs(distance.y)) playing = true
                    if (playing) change.consume()
                    if (!change.pressed) break
                    if (!playing) {
                        val after = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
                        // A list or a slider took the finger over
                        if (after.isConsumed && after.positionChangedIgnoreConsumed()) break
                    }
                    val target = Offset(soften(distance.x, limit), soften(distance.y, limit * 0.6f))
                    coroutineScope.launch { pull.animateTo(target, spring(0.75f, 1_400f)) }
                }
            } finally {
                coroutineScope.launch { press.animateTo(0f, spring(0.4f, 500f)) }
                coroutineScope.launch { pull.animateTo(Offset.Zero, spring(0.28f, 380f)) }
            }
        }
    }

    /** Follows the finger at first and gives in less and less. */
    private fun soften(distance: Float, limit: Float) = limit * tanh(distance / (limit * 2.2f))

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) { deform() }
        }
    }

    private fun GraphicsLayerScope.deform() {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return
        val (x, y) = pull.value
        // The far edge stays where it is, the near one follows the finger, and what is gained in length is lost in height
        val stretchX = 1f + abs(x) / width
        val stretchY = 1f + abs(y) / height
        val narrow = min(width, height)
        val squeezeX = 1f / sqrt(1f + abs(x) / narrow * 0.6f)
        val squeezeY = 1f / sqrt(1f + abs(y) / narrow * 0.6f)
        val swell = 1f + min(0.05f, 5.dp.toPx() / width) * press.value
        scaleX = stretchX * squeezeY * swell
        scaleY = stretchY * squeezeX * swell
        translationX = x * 0.6f
        translationY = y * 0.6f
    }
}
