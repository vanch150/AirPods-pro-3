package me.kavishdevar.librepods.presentation.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatteryStatus

/** The same rings as on the widgets: each bud and the case. */
@Composable
fun BatteryRings(batteries: Set<Battery>, modifier: Modifier = Modifier) {
    fun level(component: BatteryComponent) = batteries.find { it.component == component && it.level in 1..100 }
    fun live(component: BatteryComponent) = level(component)?.takeIf { it.status != BatteryStatus.DISCONNECTED }
    val rings = listOf(
        Triple(R.drawable.ic_airpods, R.string.find_unknown_airpods, live(BatteryComponent.HEADSET)),
        Triple(R.drawable.airpods_pro_left_notification, R.string.left, live(BatteryComponent.LEFT)),
        Triple(R.drawable.airpods_pro_right_notification, R.string.right, live(BatteryComponent.RIGHT)),
        // The case is silent while it is closed or away, its last level is still worth showing
        Triple(R.drawable.airpods_pro_case_notification, R.string.case_alt, level(BatteryComponent.CASE))
    ).filter { it.third != null }
    if (rings.isEmpty()) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(24.dp))
            .padding(vertical = 8.dp)
    ) {
        rings.forEach { (iconRes, labelRes, battery) ->
            battery?.let { BatteryRing(iconRes, stringResource(labelRes), it, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun BatteryRing(@DrawableRes iconRes: Int, label: String, battery: Battery, modifier: Modifier = Modifier) {
    val charging = battery.status == BatteryStatus.CHARGING || battery.status == BatteryStatus.OPTIMIZED_CHARGING
    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = "$label, ${battery.level}%" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
    ) {
        BatteryCircle(battery.level, Modifier.size(42.dp), charging) {
            Icon(painter = painterResource(iconRes), contentDescription = null, modifier = Modifier.size(20.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "${battery.level}%", style = MaterialTheme.typography.titleSmall)
            if (charging) {
                Icon(painter = painterResource(R.drawable.ic_w_bolt), contentDescription = null, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
fun BatteryCircle(percent: Int, modifier: Modifier = Modifier, charging: Boolean = false, content: @Composable () -> Unit) {
    val level by animateFloatAsState(percent / 100f, spring(stiffness = Spring.StiffnessLow), label = "level")
    val color = if (percent <= 20 && !charging) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val stroke = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
            val inset = stroke.width / 2f
            val arc = Size(size.width - stroke.width, size.height - stroke.width)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = stroke)
            drawArc(color, -90f, 360f * level, false, Offset(inset, inset), arc, style = stroke)
        }
        content()
    }
}
