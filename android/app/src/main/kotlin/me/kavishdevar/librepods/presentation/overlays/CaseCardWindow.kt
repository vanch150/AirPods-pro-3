package me.kavishdevar.librepods.presentation.overlays

import android.content.Context
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.database.app.AppSettingsEntity
import me.kavishdevar.librepods.presentation.components.BatteryRings
import me.kavishdevar.librepods.presentation.components.material.Button
import me.kavishdevar.librepods.presentation.components.material.FilledTonalButton

data class CaseCardInfo(
    val name: String,
    @DrawableRes val budsImage: Int,
    @DrawableRes val caseImage: Int?,
    val batteries: Set<Battery>,
    val connected: Boolean
)

/** The card that comes up from below when the case is opened next to the phone. */
class CaseCardWindow(context: Context, settings: AppSettingsEntity) : PopupWindow(context, settings) {
    private var info by mutableStateOf<CaseCardInfo?>(null)
    private var open by mutableStateOf(false)
    private var width by mutableStateOf(360.dp)
    private var bottom by mutableStateOf(24.dp)
    private var onConnect: () -> Unit = {}

    fun show(info: CaseCardInfo, onConnect: () -> Unit = {}) = onMain {
        this.info = info
        this.onConnect = onConnect
        val metrics = metrics
        width = minOf(metrics.bounds.width() / density - 16f, 460f).dp
        val bar = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
        bottom = (bar / density).dp + 8.dp
        if (add()) {
            open = true
            closeAfter(SHOWN_MS)
        }
    }

    fun update(transform: (CaseCardInfo) -> CaseCardInfo) = onMain { info = info?.let(transform) }

    fun close() = onMain { open = false }

    override fun onTimeout() = close()

    override fun place(params: WindowManager.LayoutParams) {
        params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        // Without a number Android makes such a window no wider than a dialog
        params.width = (width.value * density).roundToInt()
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_DIM_BEHIND
        params.dimAmount = 0.45f
    }

    @Composable
    override fun Content() {
        val shown = info ?: return
        val visible = remember { MutableTransitionState(false) }
        LaunchedEffect(open) { visible.targetState = open }
        LaunchedEffect(visible.isIdle, visible.currentState) {
            if (visible.isIdle && !visible.currentState && !open) remove()
        }
        AnimatedVisibility(
            visibleState = visible,
            enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset(1, 1))) { it },
            exit = slideOutVertically(tween(220)) { it }
        ) { Card(shown) }
    }

    @Composable
    private fun Card(info: CaseCardInfo) {
        val scope = rememberCoroutineScope()
        val pulled = remember { Animatable(0f) }
        Surface(
            shape = RoundedCornerShape(36.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .offset { IntOffset(0, pulled.value.roundToInt()) }
                .padding(bottom = bottom)
                .width(width)
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { amount ->
                        closeAfter(SHOWN_MS)
                        scope.launch { pulled.snapTo((pulled.value + amount).coerceAtLeast(0f)) }
                    },
                    onDragStopped = { velocity ->
                        if (pulled.value > 90.dp.value * density || velocity > 1_200f) close() else pulled.animateTo(0f, spring(dampingRatio = 0.7f))
                    }
                )
        ) {
            Column(
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = info.name,
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(if (info.connected) R.string.find_state_connected else R.string.find_state_heard),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOfNotNull(info.budsImage, info.caseImage).forEach {
                        Image(painterResource(it), contentDescription = null, modifier = Modifier.size(IMAGE))
                    }
                }
                BatteryRings(info.batteries)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(onClick = ::close, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.popup_done)) }
                    if (!info.connected) {
                        Button(onClick = { onConnect() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.connect)) }
                    }
                }
            }
        }
    }

    private companion object {
        const val SHOWN_MS = 12_000L
        val IMAGE: Dp = 120.dp
    }
}
