package me.kavishdevar.librepods.presentation.overlays

import android.content.Context
import android.graphics.RectF
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.database.app.AppSettingsEntity
import me.kavishdevar.librepods.presentation.components.BatteryCircle
import me.kavishdevar.librepods.presentation.components.apple.NoiseControlSettings
import me.kavishdevar.librepods.presentation.components.material.jelly

enum class IslandState { HIDDEN, COMPACT, EXPANDED }

/** What the island tells. */
data class IslandInfo(
    val name: String,
    @DrawableRes val image: Int,
    /** Of the emptier bud, null while it is not known. */
    val battery: Int?,
    val listeningMode: Int = 3,
    val offAllowed: Boolean = false,
    val adaptiveStrength: Int = 50
)

/** Where the island is, in dp from the top of the screen. */
private data class IslandPlace(
    val shift: Dp,
    val top: Dp,
    val holeWidth: Dp,
    /** How much of the top of the open island is taken by the camera. */
    val holeBottom: Dp,
    val expandedWidth: Dp
)

/** A black pill that grows out of the camera when the AirPods connect, the way it does on an iPhone. */
class IslandWindow(context: Context, settings: AppSettingsEntity) : PopupWindow(context, settings) {
    private var info by mutableStateOf<IslandInfo?>(null)
    private var state by mutableStateOf(IslandState.HIDDEN)
    private var stays by mutableStateOf(false)
    private var place by mutableStateOf(IslandPlace(0.dp, 8.dp, 0.dp, 0.dp, 360.dp))
    private var settled = false
    private var openApp: () -> Unit = {}

    private val compactWidth get() = place.holeWidth + 128.dp
    private var onMode: (Int) -> Unit = {}
    private var onStrength: (Int) -> Unit = {}

    override val alwaysDark = true

    /** With [stays] it goes back to the pill after a while, otherwise away. */
    fun show(
        info: IslandInfo,
        expanded: Boolean,
        stays: Boolean,
        openApp: () -> Unit = {},
        onMode: (Int) -> Unit = {},
        onStrength: (Int) -> Unit = {}
    ) = onMain {
        this.info = info
        this.stays = stays
        this.openApp = openApp
        this.onMode = onMode
        this.onStrength = onStrength
        place = findPlace()
        if (add()) change(if (expanded) IslandState.EXPANDED else IslandState.COMPACT)
    }

    fun update(transform: (IslandInfo) -> IslandInfo) = onMain { info = info?.let(transform) }

    fun close() = onMain { change(IslandState.HIDDEN) }

    override fun onTimeout() = change(if (stays) IslandState.COMPACT else IslandState.HIDDEN)

    private fun change(target: IslandState) {
        if (!isVisible) return
        state = target
        // The window is as large as the larger of the two sizes while the island changes
        settled = false
        relayout()
        closeAfter(if (target == IslandState.EXPANDED || (target == IslandState.COMPACT && !stays)) SHOWN_MS else null)
    }

    private fun findPlace(): IslandPlace {
        val metrics = metrics
        val density = density
        val width = metrics.bounds.width()
        val hole = RectF()
        metrics.windowInsets.displayCutout?.cutoutPath?.computeBounds(hole, true)
        val expanded = minOf(width / density - 24f, 400f).dp
        // Only around a camera in the middle of the upper edge, otherwise below the status bar
        val central = !hole.isEmpty && hole.top < metrics.bounds.height() / 10 && abs(hole.centerX() - width / 2f) < width * 0.12f
        if (!central) {
            val bar = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            return IslandPlace(0.dp, (bar / density + 4f).dp, 0.dp, 0.dp, expanded)
        }
        val top = (hole.centerY() / density - COMPACT_HEIGHT.value / 2f).coerceAtLeast(4f)
        return IslandPlace(
            shift = ((hole.centerX() - width / 2f) / density).dp,
            top = top.dp,
            holeWidth = (hole.width() / density).dp,
            holeBottom = (hole.bottom / density - top).dp,
            expandedWidth = expanded
        )
    }

    override fun place(params: WindowManager.LayoutParams) {
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        params.width = (((if (state == IslandState.EXPANDED || !settled) place.expandedWidth else compactWidth) + MARGIN * 2).value * density).toInt()
        params.x = (place.shift.value * density).toInt()
        params.y = ((place.top - MARGIN).value * density).toInt()
    }

    @Composable
    override fun Content() {
        val shown = info ?: return
        val transition = updateTransition(state, label = "island")
        val modes = settings.islandSettings.showListeningModeControl
        val expandedHeight = place.holeBottom + 88.dp + if (modes) 74.dp else 0.dp
        val width by transition.animateDp({ GROW }, label = "width") {
            when (it) {
                IslandState.HIDDEN -> place.holeWidth.coerceAtLeast(COMPACT_HEIGHT)
                IslandState.COMPACT -> compactWidth
                IslandState.EXPANDED -> place.expandedWidth
            }
        }
        val height by transition.animateDp({ GROW }, label = "height") { if (it == IslandState.EXPANDED) expandedHeight else COMPACT_HEIGHT }
        val corner by transition.animateDp({ GROW }, label = "corner") { if (it == IslandState.EXPANDED) 36.dp else COMPACT_HEIGHT / 2 }
        val alpha by transition.animateFloat({ tween(120) }, label = "alpha") { if (it == IslandState.HIDDEN) 0f else 1f }
        val compactAlpha by transition.animateFloat({ tween(140) }, label = "compact") { if (it == IslandState.COMPACT) 1f else 0f }
        val expandedAlpha by transition.animateFloat({ tween(180) }, label = "expanded") { if (it == IslandState.EXPANDED) 1f else 0f }

        val still = transition.currentState == transition.targetState && !transition.isRunning
        LaunchedEffect(still, state) {
            settled = still
            if (!still) return@LaunchedEffect
            if (state == IslandState.HIDDEN) remove() else relayout()
        }
        val large = !still || state == IslandState.EXPANDED
        // Room for the spring that goes a little further than its end
        Box(
            modifier = Modifier.size(
                width = (if (large) place.expandedWidth else compactWidth) + MARGIN * 2,
                height = (if (large) expandedHeight else COMPACT_HEIGHT) + MARGIN * 2
            ),
            contentAlignment = Alignment.TopCenter
        ) {
            Box(
                modifier = Modifier
                    .padding(top = MARGIN)
                    .width(width)
                    .height(height)
                    .alpha(alpha)
                    .jelly()
                    .clip(RoundedCornerShape(corner))
                    .background(Color.Black)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { change, amount ->
                            change.consume()
                            if (amount > 2f) change(IslandState.EXPANDED)
                            else if (amount < -2f) change(if (stays) IslandState.COMPACT else IslandState.HIDDEN)
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures {
                            if (state == IslandState.EXPANDED) {
                                change(if (stays) IslandState.COMPACT else IslandState.HIDDEN)
                                openApp()
                            } else change(IslandState.EXPANDED)
                        }
                    },
                contentAlignment = Alignment.TopCenter
            ) {
                if (compactAlpha > 0f) Compact(shown, Modifier.requiredWidth(compactWidth).height(COMPACT_HEIGHT).alpha(compactAlpha))
                if (expandedAlpha > 0f) {
                    Expanded(shown, modes, Modifier.requiredWidth(place.expandedWidth).padding(top = place.holeBottom).alpha(expandedAlpha))
                }
            }
        }
    }

    @Composable
    private fun Compact(info: IslandInfo, modifier: Modifier) {
        Row(modifier.padding(horizontal = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Icon(
                painter = painterResource(R.drawable.ic_airpods),
                contentDescription = info.name,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            if (info.battery != null) {
                Text(
                    text = "${info.battery}%",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (info.battery <= LOW) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
            }
        }
    }

    @Composable
    private fun Expanded(info: IslandInfo, modes: Boolean, modifier: Modifier) {
        Column(modifier.padding(horizontal = 18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().height(76.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(painterResource(info.image), contentDescription = null, modifier = Modifier.size(60.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = info.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.island_connected_text),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.65f),
                        maxLines = 1
                    )
                }
                if (info.battery != null) {
                    BatteryCircle(info.battery, Modifier.size(52.dp)) {
                        Text(text = "${info.battery}", style = MaterialTheme.typography.titleSmall, color = Color.White, maxLines = 1)
                    }
                }
            }
            if (modes) {
                NoiseControlSettings(
                    showOffListeningMode = info.offAllowed,
                    noiseControlModeValue = info.listeningMode,
                    onNoiseControlModeChanged = {
                        update { info -> info.copy(listeningMode = it) }
                        closeAfter(SHOWN_MS)
                        onMode(it)
                    },
                    adaptiveStrength = info.adaptiveStrength,
                    onAdaptiveStrengthChanged = onStrength,
                    showLabels = false,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            }
        }
    }

    private companion object {
        const val SHOWN_MS = 4_500L
        const val LOW = 20
        val COMPACT_HEIGHT = 34.dp
        val MARGIN = 10.dp
        val GROW = spring<Dp>(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)
    }
}
