package me.kavishdevar.librepods.presentation.components.primitives

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.presentation.icons.LocalIcons
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * A drop that slides from one place to another. The edge in front hurries and the one behind lags,
 * so it stretches on the way and gathers again when it arrives.
 */
@Stable
internal class FluidDrop(
    start: Float,
    end: Float,
    private val front: SpringSpec<Float> = spring(dampingRatio = 0.78f, stiffness = 800f, visibilityThreshold = 0.001f),
    private val back: SpringSpec<Float> = spring(dampingRatio = 0.8f, stiffness = 300f, visibilityThreshold = 0.001f)
) {
    private val startEdge = Animatable(start)
    private val endEdge = Animatable(end)

    val start: Float get() = startEdge.value
    val end: Float get() = endEdge.value
    val center: Float get() = (start + end) / 2f

    suspend fun moveTo(newStart: Float, newEnd: Float) = coroutineScope {
        val forward = newStart + newEnd >= start + end
        launch { startEdge.animateTo(newStart, if (forward) back else front) }
        launch { endEdge.animateTo(newEnd, if (forward) front else back) }
    }
}

/** The further it is pulled past the edge, the less it follows the finger. */
internal fun rubberBand(value: Float, min: Float, max: Float): Float = when {
    value < min -> min - (min - value) * 0.2f
    value > max -> max + (value - max) * 0.2f
    else -> value
}

/**
 * A drag that begins only with a clearly sideways movement. A thumb that scrolls the page goes in an arc, and what it
 * passes on its way must not change. [onStop] gets the whole distance and the speed.
 */
@Composable
private fun Modifier.sidewaysDrag(
    enabled: Boolean = true,
    onStart: (Offset) -> Unit,
    onDrag: (Float) -> Unit,
    onStop: (distance: Float, velocity: Float) -> Unit,
    onCancel: () -> Unit
): Modifier {
    val start by rememberUpdatedState(onStart)
    val move by rememberUpdatedState(onDrag)
    val stop by rememberUpdatedState(onStop)
    val cancel by rememberUpdatedState(onCancel)
    if (!enabled) return this
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val tracker = VelocityTracker().apply { addPointerInputChange(down) }
            val slop = viewConfiguration.touchSlop
            var distance: Float
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                if (change == null || !change.pressed || change.isConsumed) return@awaitEachGesture
                tracker.addPointerInputChange(change)
                val moved = change.position - down.position
                if (moved.getDistance() <= slop) continue
                if (abs(moved.x) < SIDEWAYS * abs(moved.y)) return@awaitEachGesture
                change.consume()
                distance = moved.x
                break
            }
            start(down.position)
            move(distance - slop * sign(distance))
            var finished = false
            try {
                finished = horizontalDrag(down.id) { change ->
                    tracker.addPointerInputChange(change)
                    val delta = change.positionChange().x
                    distance += delta
                    move(delta)
                    change.consume()
                }
                if (finished) stop(distance, tracker.calculateVelocity().x)
            } finally {
                if (!finished) cancel()
            }
        }
    }
}

/** How many times further sideways than up or down. */
private const val SIDEWAYS = 2f

/** What the user has just chosen, shown until the real value catches up, or given up after a while. */
@Composable
private fun <T : Any> rememberPendingChoice(actual: T): MutableState<T?> {
    val pending = remember { mutableStateOf<T?>(null) }
    LaunchedEffect(pending.value, actual) {
        if (pending.value == null) return@LaunchedEffect
        if (pending.value != actual) delay(1_500L)
        pending.value = null
    }
    return pending
}

/**
 * One choice out of a few. The highlight slides between the options, and it can also be dragged:
 * the choice is made when the finger lets go. [selectedIndex] below zero means nothing is selected.
 */
@Composable
fun FluidSelector(
    count: Int,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 62.dp,
    corner: Dp = height / 2,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    option: @Composable (index: Int) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    val pending = rememberPendingChoice(selectedIndex)
    val target = pending.value ?: selectedIndex
    // Measured in options: from 0 to count
    val drop = remember(count) {
        val at = selectedIndex.coerceAtLeast(0).toFloat()
        FluidDrop(at, at + 1f)
    }
    var dragged by remember { mutableStateOf(false) }
    var finger by remember { mutableFloatStateOf(0f) }
    var hovered by remember { mutableIntStateOf(-1) }
    var widthPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(drop, target, dragged) {
        if (!dragged && target >= 0) drop.moveTo(target.toFloat(), target + 1f)
    }

    fun indexAt(x: Float) = (x / widthPx * count - 0.5f).roundToInt().coerceIn(0, count - 1)

    fun choose(index: Int) {
        if (index == target) return
        pending.value = index
        onSelect(index)
    }

    fun follow() {
        if (widthPx <= 0f) return
        val at = rubberBand(finger / widthPx * count - 0.5f, 0f, count - 1f)
        scope.launch { drop.moveTo(at, at + 1f) }
        val index = indexAt(finger)
        if (index != hovered) {
            if (hovered >= 0) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            hovered = index
        }
    }

    val lift by animateFloatAsState(if (dragged || pressed) 1f else 0f, spring(0.6f, 500f), label = "lift")
    val visible by animateFloatAsState(if (target >= 0 || dragged) 1f else 0f, label = "visible")
    val active = MaterialTheme.colorScheme.primary
    val path = remember { Path() }

    @Composable
    fun Options(modifier: Modifier, color: Color, cell: Modifier.(Int) -> Modifier) {
        CompositionLocalProvider(LocalContentColor provides color) {
            Row(modifier) {
                repeat(count) { index ->
                    Box(Modifier.weight(1f).fillMaxHeight().cell(index), contentAlignment = Alignment.Center) { option(index) }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .graphicsLayer {
                // Pulled past the last option, the whole row gives in a little
                val pulled = maxOf(drop.end - count, -drop.start, 0f) * size.width / count * 0.7f
                scaleX = 1f + pulled / size.width
                scaleY = 1f - (pulled / size.height * 0.25f).coerceAtMost(0.12f)
                transformOrigin = TransformOrigin(if (drop.start < 0f) 1f else 0f, 0.5f)
            }
            .clip(RoundedCornerShape(corner))
            .background(trackColor)
            .selectableGroup()
            .sidewaysDrag(
                onStart = { position ->
                    dragged = true
                    hovered = -1
                    finger = position.x
                    follow()
                },
                onDrag = { delta ->
                    finger += delta
                    follow()
                },
                onStop = { _, velocity ->
                    dragged = false
                    if (widthPx > 0f) choose(indexAt(finger + velocity * 0.06f))
                },
                onCancel = { dragged = false }
            )
    ) {
        Options(Modifier.fillMaxWidth().fillMaxHeight(), MaterialTheme.colorScheme.onSurface) { index ->
            selectable(
                selected = index == target,
                interactionSource = interaction,
                indication = null,
                role = Role.RadioButton,
                onClick = {
                    if (index != target) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    choose(index)
                }
            )
        }
        // The same icons in the selected colour, seen only through the drop
        Options(
            Modifier
                .matchParentSize()
                .clearAndSetSemantics {}
                .drawWithContent {
                    if (visible <= 0f) return@drawWithContent
                    val cell = size.width / count
                    val stretch = (drop.end - drop.start - 1f).coerceIn(0f, 1f)
                    val inset = 4.dp.toPx() - 2.dp.toPx() * lift
                    val left = (drop.start * cell + inset).coerceAtLeast(2.dp.toPx())
                    val right = (drop.end * cell - inset).coerceAtMost(size.width - 2.dp.toPx())
                    val squeeze = inset + 5.dp.toPx() * stretch
                    path.rewind()
                    path.addRoundRect(
                        RoundRect(left, squeeze, right.coerceAtLeast(left), size.height - squeeze, CornerRadius((corner.toPx() - squeeze).coerceAtLeast(0f)))
                    )
                    drawPath(path, active, alpha = visible)
                    clipPath(path) { this@drawWithContent.drawContent() }
                },
            MaterialTheme.colorScheme.onPrimary
        ) { this }
    }
}

private const val SWITCH_WIDTH = 52f
private const val SWITCH_HEIGHT = 32f
private const val TRAVEL = SWITCH_WIDTH - SWITCH_HEIGHT
private const val THUMB_OFF = 16f
private const val THUMB_ON = 24f
private const val THUMB_PRESSED = 28f

/** A longer drag than this many widths of the switch does not count. */
private const val MAX_THROW = 1.3f

/** How far the thumb reaches out to the other side while it is held. */
private const val REACH = 0.3f

/**
 * Looks like the Material switch at rest, but the thumb is a drop. It reaches out under the finger, stays stuck to
 * its side while it is pulled and then jumps over, flattens against the end of the track and springs back.
 * The colour flows in behind it. [pressSource] is the row around the switch, so that a tap on it feels the same.
 */
@Composable
fun FluidSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showOffIcon: Boolean = false,
    pressSource: InteractionSource? = null
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState().value || pressSource?.collectIsPressedAsState()?.value == true
    val pending = rememberPendingChoice(checked)
    val shown = pending.value ?: checked

    // Where the two ends of the drop are centred: 0 is off, 1 is on
    val drop = remember {
        val at = if (checked) 1f else 0f
        FluidDrop(
            at, at,
            front = spring(dampingRatio = 0.5f, stiffness = 850f, visibilityThreshold = 0.001f),
            back = spring(dampingRatio = 0.58f, stiffness = 170f, visibilityThreshold = 0.001f)
        )
    }
    var dragged by remember { mutableStateOf(false) }
    var finger by remember { mutableFloatStateOf(0f) }
    var widthPx by remember { mutableFloatStateOf(0f) }

    val thumb by animateFloatAsState(
        targetValue = if (dragged || pressed) THUMB_PRESSED else if (shown) THUMB_ON else THUMB_OFF,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 500f),
        label = "thumb"
    )
    LaunchedEffect(shown, pressed, dragged) {
        if (dragged) return@LaunchedEffect
        val reach = if (pressed) REACH else 0f
        if (shown) drop.moveTo(1f - reach, 1f) else drop.moveTo(0f, reach)
    }

    fun choose(value: Boolean) {
        if (value == shown) return
        pending.value = value
        onCheckedChange(value)
    }

    fun follow() {
        val at = rubberBand(finger, 0f, 1f)
        // One end holds on to the nearer side, the other one goes with the finger
        val stuck = 0.35f
        scope.launch { if (finger < 0.5f) drop.moveTo(at * stuck, at) else drop.moveTo(at, 1f - (1f - at) * stuck) }
    }

    val colors = SwitchDefaults.colors()
    val offTrack = if (enabled) colors.uncheckedTrackColor else colors.disabledUncheckedTrackColor
    val onTrack = if (enabled) colors.checkedTrackColor else colors.disabledCheckedTrackColor
    val offBorder = if (enabled) colors.uncheckedBorderColor else colors.disabledUncheckedBorderColor
    val offThumb = if (enabled) colors.uncheckedThumbColor else colors.disabledUncheckedThumbColor
    val onThumb = if (enabled) colors.checkedThumbColor else colors.disabledCheckedThumbColor
    val check = rememberVectorPainter(LocalIcons.current.Check)
    val close = rememberVectorPainter(LocalIcons.current.Close)
    val track = remember { Path() }

    Canvas(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .toggleable(
                value = shown,
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = ::choose
            )
            .sidewaysDrag(
                enabled = enabled,
                onStart = {
                    dragged = true
                    finger = if (shown) 1f else 0f
                },
                onDrag = { delta ->
                    val travel = widthPx * TRAVEL / SWITCH_WIDTH
                    if (travel > 0f) {
                        val before = finger
                        finger += delta / travel
                        if ((before < 0.5f) != (finger < 0.5f)) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        follow()
                    }
                },
                onStop = { distance, _ ->
                    dragged = false
                    // A swipe across the screen, going back for example, is not meant for the switch
                    if (abs(distance) <= widthPx * MAX_THROW) choose(finger >= 0.5f)
                },
                onCancel = { dragged = false }
            )
            .size(SWITCH_WIDTH.dp, SWITCH_HEIGHT.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
    ) {
        val unit = size.width / SWITCH_WIDTH
        val low = minOf(drop.start, drop.end)
        val high = maxOf(drop.start, drop.end)
        fun centerOf(at: Float) = SWITCH_HEIGHT / 2f + TRAVEL * at.coerceIn(0f, 1f)

        // Past the end of the track the drop is pressed flat instead of leaving it
        val position = (low.coerceIn(0f, 1f) + high.coerceIn(0f, 1f)) / 2f
        val on = ((position - 0.2f) / 0.6f).coerceIn(0f, 1f)
        val inset = 4f - 2f * on // the outline is only there when it is off
        val left = (centerOf(low) - thumb / 2f + (high - 1f).coerceAtLeast(0f) * TRAVEL * 2f).coerceAtLeast(inset)
        val right = (centerOf(high) + thumb / 2f - (-low).coerceAtLeast(0f) * TRAVEL * 2f).coerceAtMost(SWITCH_WIDTH - inset)
        val width = (right - left).coerceAtLeast(thumb * 0.55f)
        // What it gains in length it loses in height, and the other way round
        val tall = (thumb * sqrt(thumb / width).coerceIn(0.62f, 1.22f)).coerceAtMost(SWITCH_HEIGHT - 2f * inset)

        val corner = CornerRadius(size.height / 2f)
        drawRoundRect(offTrack, cornerRadius = corner)
        val border = 2f * unit
        drawRoundRect(
            color = offBorder,
            topLeft = Offset(border / 2f, border / 2f),
            size = Size(size.width - border, size.height - border),
            cornerRadius = CornerRadius((size.height - border) / 2f),
            style = Stroke(border),
            alpha = 1f - on
        )
        if (on > 0f) {
            track.rewind()
            track.addRoundRect(RoundRect(0f, 0f, size.width, size.height, corner))
            clipPath(track) {
                val front = (right + 2f) + (SWITCH_WIDTH - right - 2f) * on
                drawRoundRect(
                    color = onTrack,
                    size = Size(front * unit, size.height),
                    cornerRadius = corner,
                    alpha = (on * 2f).coerceAtMost(1f)
                )
            }
        }

        drawRoundRect(
            color = lerp(offThumb, onThumb, on),
            topLeft = Offset(left * unit, (size.height - tall * unit) / 2f),
            size = Size(width * unit, tall * unit),
            cornerRadius = CornerRadius(minOf(width, tall) * unit / 2f)
        )

        val icon = 16f * unit
        val center = Offset((left + width / 2f) * unit, size.height / 2f)
        val checkShown = ((on - 0.4f) / 0.6f).coerceIn(0f, 1f)
        fun icon(painter: Painter, color: Color, shown: Float) {
            if (shown <= 0f) return
            scale(0.4f + 0.6f * shown, center) {
                translate(center.x - icon / 2f, center.y - icon / 2f) {
                    with(painter) { draw(Size(icon, icon), alpha = shown, colorFilter = ColorFilter.tint(color.copy(alpha = 1f))) }
                }
            }
        }
        icon(check, onTrack, checkShown)
        if (showOffIcon) icon(close, offTrack, 1f - (on / 0.6f).coerceAtMost(1f))
    }
}
