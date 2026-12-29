package me.kavishdevar.librepods.presentation.screens.pixel

import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub

private val RADAR_RING_FACTORS = floatArrayOf(0.35f, 0.68f, 1f)

@Composable
internal fun FinderRadar(
    hapticsEnabled: Boolean,
    deviceName: String
) {
    val context = LocalContext.current
    val bleSightings by AirPodsRuntimeHub.bleSightings.collectAsState()
    val genericSightings by AirPodsRuntimeHub.genericBleSightings.collectAsState()

    val bestResolved = remember(bleSightings) { bleSightings.values.maxByOrNull { it.smoothedRssi } }
    val bestGeneric = remember(bestResolved, genericSightings) {
        if (bestResolved == null) genericSightings.values.maxByOrNull { it.smoothedRssi } else null
    }

    val activeRssi: Float? = bestResolved?.smoothedRssi ?: bestGeneric?.smoothedRssi
    val isCaseBeacon: Boolean = bestResolved?.isCase ?: bestGeneric?.isCase ?: false
    val isResolvedMatch: Boolean = bestResolved != null

    val proximityScore = remember(activeRssi) {
        if (activeRssi == null) 0f
        else ((activeRssi + 96f) / 56f).coerceIn(0f, 1f)
    }
    val latestScore by rememberUpdatedState(proximityScore)

    // Precision-finding haptic cadence: smooth pulses without cancelling on every BLE packet
    LaunchedEffect(hapticsEnabled, activeRssi != null) {
        if (!hapticsEnabled || activeRssi == null) return@LaunchedEffect
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        } ?: return@LaunchedEffect

        while (isActive) {
            val score = latestScore
            // Calm, gentle radar tick so vibration guides without being harsh or tiring
            val intervalMs = (2000L - (score * 1150L).toLong()).coerceIn(850L, 2000L)
            val amplitude = (22 + (score * 50).roundToInt()).coerceIn(22, 72)
            try {
                vibrator.vibrate(VibrationEffect.createOneShot(10L, amplitude))
            } catch (_: Exception) {}
            delay(intervalMs)
        }
    }

    RadarCard(
        proximityScore = proximityScore,
        activeRssi = activeRssi,
        isCaseBeacon = isCaseBeacon,
        isResolvedMatch = isResolvedMatch,
        deviceName = deviceName
    )
}

@Composable
private fun RadarCard(
    proximityScore: Float,
    activeRssi: Float?,
    isCaseBeacon: Boolean,
    isResolvedMatch: Boolean,
    deviceName: String
) {
    val animatedScore by animateFloatAsState(
        targetValue = proximityScore,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 220f),
        label = "proximity_score"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "radar_pulse")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radar_ring_pulse"
    )

    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val ringColor = remember(onSurfaceVariant) { onSurfaceVariant.copy(alpha = 0.14f) }
    val heatColors = remember(primary, tertiary) {
        listOf(
            primary.copy(alpha = 0.38f),
            tertiary.copy(alpha = 0.14f),
            primary.copy(alpha = 0.0f)
        )
    }

    val proximityLabel = when {
        activeRssi == null -> stringResource(R.string.find_radar_scanning)
        proximityScore >= 0.82f -> stringResource(R.string.find_proximity_here)
        proximityScore >= 0.58f -> stringResource(R.string.find_proximity_near)
        proximityScore >= 0.32f -> stringResource(R.string.find_proximity_warm)
        else -> stringResource(R.string.find_proximity_far)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier.size(220.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val maxR = size.minDimension * 0.48f
                    val ringStroke = Stroke(width = 1.4.dp.toPx())
                    val sweepStroke = Stroke(width = 2.5.dp.toPx())

                    // Static concentric distance rings
                    for (factor in RADAR_RING_FACTORS) {
                        drawCircle(
                            color = ringColor,
                            radius = maxR * factor,
                            center = Offset(cx, cy),
                            style = ringStroke
                        )
                    }

                    // Animated expanding radar sweep
                    val sweepRadius = maxR * pulse
                    drawCircle(
                        color = primary.copy(alpha = (1f - pulse) * 0.42f),
                        radius = sweepRadius,
                        center = Offset(cx, cy),
                        style = sweepStroke
                    )

                    // Signal warmth radial fill proportional to proximity
                    if (activeRssi != null) {
                        val heatR = (maxR * (0.28f + 0.70f * animatedScore)).coerceAtMost(maxR)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = heatColors,
                                center = Offset(cx, cy),
                                radius = heatR
                            ),
                            radius = heatR,
                            center = Offset(cx, cy)
                        )
                    }
                }

                // Center pill showing % or radar icon
                Column(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(
                            if (activeRssi != null) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerHighest
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    if (activeRssi != null) {
                        Text(
                            text = "${(animatedScore * 100).roundToInt()}%",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_qs_find_radar),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }
            }

            Text(
                text = proximityLabel,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            val sourceCaption = when {
                activeRssi == null -> stringResource(R.string.find_radar_hint)
                isResolvedMatch && isCaseBeacon -> stringResource(R.string.find_source_case, deviceName)
                isResolvedMatch -> stringResource(R.string.find_source_buds, deviceName)
                isCaseBeacon -> stringResource(R.string.find_source_nearby_case)
                else -> stringResource(R.string.find_source_nearby_apple)
            }

            Text(
                text = sourceCaption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}
