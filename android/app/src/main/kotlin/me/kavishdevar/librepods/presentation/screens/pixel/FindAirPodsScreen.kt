package me.kavishdevar.librepods.presentation.screens.pixel

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.devices.ComponentStatus
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.core.devices.DeviceComponent
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.pixel.SavedAirPodsLocation
import me.kavishdevar.librepods.presentation.components.primitives.StyledConfirmationDialog
import me.kavishdevar.librepods.presentation.components.primitives.StyledList
import me.kavishdevar.librepods.presentation.components.primitives.StyledScaffold
import me.kavishdevar.librepods.presentation.components.primitives.styledToggle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@SuppressLint("MissingPermission")
@Composable
fun FindAirPodsScreen(
    navigateBack: (() -> Unit)?
) {
    val context = LocalContext.current
    val pixelPrefs = remember { PixelPrefsRepository.getInstance(context) }
    val config by pixelPrefs.config.collectAsState()
    val devices by AirPodsRuntimeHub.devices.collectAsState()
    val isChimePlaying by AirPodsRuntimeHub.isChimePlaying.collectAsState()

    val primaryDevice = remember(devices) { AirPodsRuntimeHub.primaryAppleDevice() }
    val isConnected = primaryDevice?.connectionState?.collectAsState()?.value == ConnectionState.CONNECTED
    val deviceState = primaryDevice?.state?.collectAsState()?.value
    val leftInEar = deviceState?.componentState?.any {
        it.component == DeviceComponent.LEFT && it.status == ComponentStatus.IN_EAR
    } == true
    val rightInEar = deviceState?.componentState?.any {
        it.component == DeviceComponent.RIGHT && it.status == ComponentStatus.IN_EAR
    } == true
    val anyBudInEar = leftInEar || rightInEar

    val showInEarConfirm = remember { mutableStateOf(false) }
    val backdrop = rememberLayerBackdrop()
    var isVolumeMuted by remember { mutableStateOf(AirPodsRuntimeHub.isMediaVolumeMuted(context)) }

    val unknownAirPodsName = stringResource(R.string.find_unknown_airpods)
    var hasLocPerm by remember {
        mutableStateOf(
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }

    val locationPermissions = rememberMultiplePermissionsState(
        listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    ) { grants ->
        val granted = grants.values.any { it }
        hasLocPerm = granted
        if (granted) {
            pixelPrefs.update { it.copy(saveLocationOnDisconnect = true) }
        }
    }

    // Activate high-frequency BLE radar boost strictly while this screen is open
    DisposableEffect(Unit) {
        AirPodsRuntimeHub.setRadarBoost(true)
        onDispose {
            AirPodsRuntimeHub.setRadarBoost(false)
            AirPodsRuntimeHub.stopFinderChime()
        }
    }

    // Stop finder chime immediately if earbuds disconnect or are placed into ears while playing
    LaunchedEffect(isConnected) {
        if (!isConnected && isChimePlaying) {
            AirPodsRuntimeHub.stopFinderChime()
        }
    }
    var prevAnyBudInEar by remember { mutableStateOf(anyBudInEar) }
    LaunchedEffect(anyBudInEar) {
        if (!prevAnyBudInEar && anyBudInEar && isChimePlaying) {
            AirPodsRuntimeHub.stopFinderChime()
        }
        prevAnyBudInEar = anyBudInEar
    }

    // Track background location permission dynamically on resume
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasBgLocation by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasLocPerm = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                hasBgLocation = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                    context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
                isVolumeMuted = AirPodsRuntimeHub.isMediaVolumeMuted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val scrollState = rememberScrollState()

    StyledScaffold(
        title = stringResource(R.string.find_airpods),
        navigateBack = navigateBack
    ) { topPadding, bottomPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(topPadding))

            // BLE Radar Hero Card — scoped so high-frequency BLE ticks only recompose this subtree
            RadarSection(
                hapticsEnabled = config.radarHapticsEnabled,
                deviceName = primaryDevice?.metadata?.collectAsState()?.value?.name
                    ?.ifBlank { unknownAirPodsName }
                    ?: unknownAirPodsName
            )

            // Sound chime & Takeover actions
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ),
                shape = RoundedCornerShape(24.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.find_sound_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isConnected) {
                            stringResource(R.string.find_sound_connected_desc)
                        } else {
                            stringResource(R.string.find_sound_disconnected_desc)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isChimePlaying) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.find_chime_playing_notice),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    } else if (isConnected && anyBudInEar) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.find_in_ear_notice),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                    if (isConnected && isVolumeMuted) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.find_volume_muted_warning),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                isVolumeMuted = AirPodsRuntimeHub.isMediaVolumeMuted(context)
                                if (isChimePlaying) {
                                    AirPodsRuntimeHub.stopFinderChime()
                                } else if (anyBudInEar) {
                                    showInEarConfirm.value = true
                                } else {
                                    AirPodsRuntimeHub.startFinderChime(context)
                                }
                            },
                            enabled = isConnected || isChimePlaying,
                            colors = if (isChimePlaying) {
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                )
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (isChimePlaying) {
                                    stringResource(R.string.find_stop_sound)
                                } else {
                                    stringResource(R.string.find_play_sound)
                                }
                            )
                        }
                        if (!isConnected) {
                            FilledTonalButton(
                                onClick = { AirPodsRuntimeHub.connectOrTakeover(context, primaryDevice?.macAddress) }
                            ) {
                                Text(stringResource(R.string.connect))
                            }
                        }
                    }
                }
            }

            // Radar & Last Seen settings
            StyledList(
                title = stringResource(R.string.find_settings_section)
            ) {
                styledToggle(
                    label = stringResource(R.string.find_radar_haptics),
                    description = stringResource(R.string.find_radar_haptics_desc),
                    checked = config.radarHapticsEnabled,
                    onCheckedChange = { enabled ->
                        pixelPrefs.update { it.copy(radarHapticsEnabled = enabled) }
                    }
                )

                styledToggle(
                    label = stringResource(R.string.find_save_location_toggle),
                    description = stringResource(R.string.find_save_location_desc),
                    checked = config.saveLocationOnDisconnect,
                    onCheckedChange = { enabled ->
                        if (enabled) {
                            val hasLoc = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                                context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                            if (hasLoc) {
                                pixelPrefs.update { it.copy(saveLocationOnDisconnect = true) }
                            } else {
                                locationPermissions.launchMultiplePermissionRequest()
                            }
                        } else {
                            pixelPrefs.update { it.copy(saveLocationOnDisconnect = false) }
                        }
                    }
                )
            }

            // Hint card when disconnect location is enabled without "Allow all the time"
            if (config.saveLocationOnDisconnect && !hasBgLocation) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    ),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.find_bg_location_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = stringResource(R.string.find_bg_location_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        FilledTonalButton(
                            onClick = {
                                val settingsIntent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)
                                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                                context.startActivity(settingsIntent)
                            }
                        ) {
                            Text(stringResource(R.string.open_app_settings))
                        }
                    }
                }
            }

            // Last Seen GPS Locations Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ),
                shape = RoundedCornerShape(24.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.find_last_location_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (hasLocPerm) {
                            OutlinedButton(
                                onClick = {
                                    saveCurrentManualLocation(
                                        context,
                                        pixelPrefs,
                                        primaryDevice?.metadata?.value?.name?.ifBlank { unknownAirPodsName } ?: unknownAirPodsName,
                                        primaryDevice?.macAddress?.value ?: "manual"
                                    )
                                }
                            ) {
                                Text(stringResource(R.string.find_save_now), maxLines = 1)
                            }
                        }
                    }

                    val locations = config.lastLocations.values.sortedByDescending { it.timestampMs }
                    if (locations.isEmpty()) {
                        Text(
                            text = stringResource(R.string.find_no_saved_location),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        locations.forEach { saved ->
                            SavedLocationItem(
                                location = saved,
                                onOpenMap = { openLocationInMaps(context, saved) },
                                onDelete = { pixelPrefs.clearLocation(saved.macAddress) }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(bottomPadding))
        }
    }

    val inEarMessage = when {
        leftInEar && rightInEar -> stringResource(R.string.find_in_ear_dialog_both)
        leftInEar -> stringResource(R.string.find_in_ear_dialog_left)
        else -> stringResource(R.string.find_in_ear_dialog_right)
    }

    StyledConfirmationDialog(
        showDialog = showInEarConfirm,
        title = stringResource(R.string.find_in_ear_dialog_title),
        message = inEarMessage,
        confirmText = stringResource(R.string.find_in_ear_confirm_play),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            showInEarConfirm.value = false
            AirPodsRuntimeHub.startFinderChime(context)
        },
        onDismiss = { showInEarConfirm.value = false },
        backdrop = backdrop
    )
}

private val RADAR_RING_FACTORS = floatArrayOf(0.35f, 0.68f, 1f)

@Composable
private fun RadarSection(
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

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        shape = RoundedCornerShape(28.dp)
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
                        Text(
                            text = "${activeRssi.roundToInt()} ${stringResource(R.string.dbm_unit)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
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

@Composable
private fun SavedLocationItem(
    location: SavedAirPodsLocation,
    onOpenMap: () -> Unit,
    onDelete: () -> Unit
) {
    val locale = LocalLocale.current.platformLocale
    val pattern = remember(locale) { DateFormat.getBestDateTimePattern(locale, "dMMM Hm") }
    val formatter = remember(pattern) { DateTimeFormatter.ofPattern(pattern) }
    val dateStr = formatter.format(
        Instant.ofEpochMilli(location.timestampMs).atZone(ZoneId.systemDefault())
    )

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = location.deviceName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = dateStr,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Text(
                text = stringResource(
                    R.string.find_coords_format,
                    String.format(Locale.US, "%.5f", location.latitude),
                    String.format(Locale.US, "%.5f", location.longitude),
                    location.accuracyMeters.roundToInt().coerceAtLeast(1)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (location.batterySummary.isNotBlank()) {
                Text(
                    text = location.batterySummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onOpenMap,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.find_open_in_maps))
                }
                OutlinedButton(onClick = onDelete) {
                    Text(stringResource(R.string.delete_action))
                }
            }
        }
    }
}

@SuppressLint("MissingPermission")
private fun saveCurrentManualLocation(
    context: android.content.Context,
    prefs: PixelPrefsRepository,
    deviceName: String,
    macKey: String
) {
    try {
        val hasFine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        val providers = listOfNotNull(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) LocationManager.FUSED_PROVIDER else null,
            if (hasFine) LocationManager.GPS_PROVIDER else null,
            LocationManager.NETWORK_PROVIDER
        )
        val loc = providers.mapNotNull { provider ->
            try {
                if (lm.isProviderEnabled(provider)) lm.getLastKnownLocation(provider) else null
            } catch (_: Exception) { null }
        }.maxByOrNull { it.time }

        if (loc != null) {
            prefs.saveLocation(
                SavedAirPodsLocation(
                    macAddress = macKey,
                    deviceName = deviceName,
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    accuracyMeters = loc.accuracy,
                    timestampMs = System.currentTimeMillis()
                )
            )
            Toast.makeText(context, context.getString(R.string.find_location_saved_toast), Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, context.getString(R.string.find_location_unavailable_toast), Toast.LENGTH_SHORT).show()
        }
    } catch (_: Exception) {
        Toast.makeText(context, context.getString(R.string.find_location_unavailable_toast), Toast.LENGTH_SHORT).show()
    }
}

private fun openLocationInMaps(context: android.content.Context, location: SavedAirPodsLocation) {
    val label = Uri.encode(location.deviceName)
    val uri = Uri.parse("geo:${location.latitude},${location.longitude}?q=${location.latitude},${location.longitude}($label)")
    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, context.getString(R.string.find_no_maps_app), Toast.LENGTH_SHORT).show()
    }
}
