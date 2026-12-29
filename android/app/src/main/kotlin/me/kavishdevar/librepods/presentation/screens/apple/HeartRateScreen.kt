package me.kavishdevar.librepods.presentation.screens.apple

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import me.kavishdevar.librepods.presentation.components.material.FilledTonalIconToggleButton
import me.kavishdevar.librepods.presentation.components.material.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import kotlinx.coroutines.delay
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.data.apple.BuddyState
import me.kavishdevar.librepods.core.data.heartrate.HeartRateSample
import me.kavishdevar.librepods.core.devices.AppleSettings
import me.kavishdevar.librepods.data.app.DesignSystem
import me.kavishdevar.librepods.presentation.components.primitives.StyledIconButton
import me.kavishdevar.librepods.presentation.components.primitives.StyledListItem
import me.kavishdevar.librepods.presentation.components.primitives.StyledListItemOrientation
import me.kavishdevar.librepods.presentation.components.primitives.StyledScaffold
import me.kavishdevar.librepods.presentation.components.primitives.StyledSlider
import me.kavishdevar.librepods.presentation.components.primitives.StyledToggle
import me.kavishdevar.librepods.presentation.design.LocalDesign
import me.kavishdevar.librepods.presentation.icons.LocalIcons
import me.kavishdevar.librepods.presentation.viewmodel.AppleUiState
import me.kavishdevar.librepods.presentation.viewmodel.AppleViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

private enum class HrRangeOption(val labelRes: Int, val durationMs: Long) {
    FIFTEEN_MIN(R.string.hr_range_15m, 15.minutes.inWholeMilliseconds),
    ONE_HOUR(R.string.hr_range_1h, 1.hours.inWholeMilliseconds),
    ONE_DAY(R.string.hr_range_24h, 24.hours.inWholeMilliseconds),
    SEVEN_DAYS(R.string.hr_range_7d, 7.days.inWholeMilliseconds)
}

@Composable
fun HeartRateRoute(
    viewModel: AppleViewModel,
    navigateBack: (() -> Unit)?
) {
    val uiState by viewModel.uiState.collectAsState()

    HeartRateScreen(
        uiState = uiState,
        navigateBack = navigateBack,
        startHr = viewModel::startHr,
        stopHr = viewModel::stopHr,
        setHrRange = viewModel::setHrRange,
        updateSettings = viewModel::updateSettings
    )
}

@Composable
fun HeartRateScreen(
    uiState: AppleUiState,
    navigateBack: (() -> Unit)?,
    startHr: () -> Unit,
    stopHr: () -> Unit,
    setHrRange: (ClosedRange<Long>) -> Unit,
    updateSettings: (transform: (AppleSettings) -> AppleSettings) -> Unit,
) {
    val design = LocalDesign.current
    val state = uiState.state
    val settings = uiState.settings
    val scrollState = rememberScrollState()

    val context = LocalContext.current
    val healthConnect = remember { HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE }

    var selectedRange by remember { mutableStateOf(HrRangeOption.ONE_HOUR) }

    LaunchedEffect(selectedRange, state.currentHeartRate?.timestamp) {
        val now = System.currentTimeMillis() + 60_000L
        val start = System.currentTimeMillis() - selectedRange.durationMs
        setHrRange(start..now)
    }

    StyledScaffold(
        title = stringResource(R.string.heart_rate),
        navigateBack = navigateBack,
        actionButtons = listOf(
            { hazeInput ->
                val icon = when (state.hrmState) {
                    BuddyState.INACTIVE -> LocalIcons.current.Play
                    BuddyState.WAITING -> LocalIcons.current.Circle
                    BuddyState.ACTIVE -> LocalIcons.current.Pause
                }
                if (design.system == DesignSystem.Material) {
                    FilledTonalIconToggleButton(
                        checked = state.hrmState != BuddyState.INACTIVE,
                        onCheckedChange = { if (state.hrmState == BuddyState.INACTIVE) startHr() else stopHr() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(IconButtonDefaults.mediumContainerSize(IconButtonDefaults.IconButtonWidthOption.Uniform)),
                        shape = IconButtonDefaults.mediumRoundShape,
                    ) {
                        AnimatedContent(icon, label = "hr_toggle_icon") {
                            Icon(
                                imageVector = it,
                                contentDescription = stringResource(R.string.heart_rate_monitoring),
                                modifier = Modifier.size(IconButtonDefaults.mediumIconSize),
                            )
                        }
                    }
                } else {
                    StyledIconButton(
                        onClick = { if (state.hrmState == BuddyState.INACTIVE) startHr() else stopHr() },
                        hazeInput = hazeInput,
                    ) {
                        AnimatedContent(icon, label = "hr_toggle_icon_apple") {
                            Icon(
                                imageVector = it,
                                contentDescription = stringResource(R.string.heart_rate_monitoring),
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }
                }
            }
        )
    ) { topPadding, bottomPadding ->
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(topPadding))

            val healthPermissions = rememberPermissionState(HealthPermission.getWritePermission(HeartRateRecord::class))

            val defaultSpatialSpecFloat = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
            val fastSpatialSpecFloat = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
            val fastSpatialSpecIntOffset = MaterialTheme.motionScheme.fastSpatialSpec<IntOffset>()

            AnimatedContent(
                targetState = state.hrmState,
                transitionSpec = { fadeIn(defaultSpatialSpecFloat) togetherWith fadeOut(defaultSpatialSpecFloat) },
                label = "hrm_state"
            ) { buddyState ->
                when (buddyState) {
                    BuddyState.INACTIVE -> {}
                    BuddyState.WAITING -> {
                        Text(
                            text = stringResource(R.string.waiting_ellipsis),
                            style = MaterialTheme.typography.labelSmallEmphasized,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center
                        )
                    }

                    BuddyState.ACTIVE -> {
                        val currentHr = state.currentHeartRate
                        StyledListItem(
                            onClick = null,
                            content = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (currentHr != null) {
                                        currentHr.bpm.toString().forEachIndexed { index, digit ->
                                            AnimatedContent(
                                                targetState = digit,
                                                transitionSpec = {
                                                    (
                                                        slideInVertically(
                                                            animationSpec = fastSpatialSpecIntOffset,
                                                            initialOffsetY = { it }
                                                        ) + fadeIn(fastSpatialSpecFloat)
                                                    ) togetherWith (
                                                        slideOutVertically(
                                                            animationSpec = fastSpatialSpecIntOffset,
                                                            targetOffsetY = { -it }
                                                        ) + fadeOut(fastSpatialSpecFloat)
                                                    )
                                                },
                                                label = "bpm_digit_$index"
                                            ) { value ->
                                                Text(
                                                    text = value.toString(),
                                                    style = MaterialTheme.typography.headlineMediumEmphasized
                                                )
                                            }
                                        }

                                        Text(
                                            text = " ${stringResource(R.string.bpm_unit)}",
                                            style = MaterialTheme.typography.headlineMediumEmphasized
                                        )
                                    } else {
                                        Text(
                                            text = "—",
                                            style = MaterialTheme.typography.headlineMediumEmphasized
                                        )
                                    }
                                }
                            },
                            supportingContent = {
                                if (currentHr != null) {
                                    val locale = LocalLocale.current.platformLocale
                                    val timePattern = remember(locale) { DateFormat.getBestDateTimePattern(locale, "jms") }
                                    val formatter = remember(timePattern) { DateTimeFormatter.ofPattern(timePattern) }
                                    val timeString = formatter.format(
                                        Instant.ofEpochMilli(
                                            currentHr.timestamp.toEpochMilliseconds()
                                        ).atZone(ZoneId.systemDefault())
                                    )
                                    Text(
                                        text = timeString,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                } else {
                                    Text(
                                        text = stringResource(R.string.waiting_ellipsis),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            },
                            leadingContent = {
                                val softBurstShape = MaterialShapes.SoftBurst.normalized().toShape()
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .background(
                                            MaterialTheme.colorScheme.primaryContainer,
                                            softBurstShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = LocalIcons.current.VitalSigns,
                                        contentDescription = stringResource(R.string.heart_rate),
                                        modifier = Modifier.size(24.dp),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            },
                            orientation = StyledListItemOrientation.Vertical
                        )
                    }
                }
            }

            HeartRateHistoryCard(
                samples = uiState.heartRateSamples,
                selectedRange = selectedRange,
                onRangeSelected = { selectedRange = it },
                alertThreshold = settings.hrmAlertThreshold
            )

            if (healthConnect) {
                val granted = healthPermissions.status.isGranted
                StyledListItem(
                    contentText = stringResource(if (granted) R.string.health_connect_on else R.string.permission_healthconnect),
                    onClick = {
                        if (granted) context.startActivity(HealthConnectClient.getHealthConnectManageDataIntent(context))
                        else healthPermissions.launchPermissionRequest()
                    },
                    supportingText = stringResource(if (granted) R.string.health_connect_on_desc else R.string.permission_description_healthconnect),
                    leadingContent = {
                        val softBurstShape = MaterialShapes.SoftBurst.normalized().toShape()
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerLow,
                                    softBurstShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = LocalIcons.current.VitalSigns,
                                contentDescription = stringResource(R.string.heart_rate),
                                modifier = Modifier.size(24.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    },
                    orientation = StyledListItemOrientation.Vertical
                )
            }

            StyledToggle(
                label = stringResource(R.string.heart_rate_alert),
                description = stringResource(R.string.hrm_alert_description),
                checked = settings.hrmAlertEnabled,
                onCheckedChange = { enabled ->
                    updateSettings { it.copy(hrmAlertEnabled = enabled) }
                    if (enabled && state.hrmState == BuddyState.INACTIVE) {
                        startHr()
                    }
                },
            )

            AnimatedVisibility(
                visible = settings.hrmAlertEnabled && state.hrmState == BuddyState.INACTIVE
            ) {
                Text(
                    text = stringResource(R.string.heart_rate_alerts_disabled_warning),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            var sliderValue by remember(settings.hrmAlertThreshold) {
                mutableFloatStateOf(settings.hrmAlertThreshold.toFloat())
            }
            var userAdjustedThreshold by remember { mutableStateOf(false) }

            LaunchedEffect(sliderValue, userAdjustedThreshold) {
                if (!userAdjustedThreshold) return@LaunchedEffect
                delay(250.milliseconds)
                updateSettings { it.copy(hrmAlertThreshold = sliderValue.roundToInt()) }
                userAdjustedThreshold = false
            }

            StyledSlider(
                label = stringResource(R.string.heart_rate_alert_threshold),
                value = sliderValue,
                onValueChange = {
                    sliderValue = it
                    userAdjustedThreshold = true
                },
                valueRange = 120f..200f,
                description = "${sliderValue.roundToInt()} ${stringResource(R.string.bpm_unit)}",
                independent = true
            )

            Text(
                text = stringResource(R.string.hrm_alert_warning),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            Spacer(modifier = Modifier.height(bottomPadding))
        }
    }
}

@Composable
private fun HeartRateHistoryCard(
    samples: List<HeartRateSample>,
    selectedRange: HrRangeOption,
    onRangeSelected: (HrRangeOption) -> Unit,
    alertThreshold: Int
) {
    val bpmUnit = stringResource(R.string.bpm_unit)
    val locale = LocalLocale.current.platformLocale
    val timePattern = remember(locale) { DateFormat.getBestDateTimePattern(locale, "Hm") }
    val timeFormatter = remember(timePattern) { DateTimeFormatter.ofPattern(timePattern) }

    var inspectedIndex by remember(samples) { mutableIntStateOf(-1) }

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
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.hr_history_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                val inspected = samples.getOrNull(inspectedIndex)
                if (inspected != null) {
                    val t = timeFormatter.format(
                        Instant.ofEpochMilli(inspected.timestamp.toEpochMilliseconds())
                            .atZone(ZoneId.systemDefault())
                    )
                    Text(
                        text = "${inspected.bpm} $bpmUnit · $t",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HrRangeOption.entries.forEach { option ->
                    FilterChip(
                        selected = selectedRange == option,
                        onClick = { onRangeSelected(option) },
                        label = {
                            Text(
                                text = stringResource(option.labelRes),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (samples.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.no_heart_rate_data),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                val stats = remember(samples) {
                    var mn = Int.MAX_VALUE
                    var mx = Int.MIN_VALUE
                    var sum = 0L
                    for (s in samples) {
                        if (s.bpm < mn) mn = s.bpm
                        if (s.bpm > mx) mx = s.bpm
                        sum += s.bpm
                    }
                    Triple(mn, (sum.toDouble() / samples.size).roundToInt(), mx)
                }
                val (minBpm, avgBpm, maxBpm) = stats

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HrStatPill(
                        label = stringResource(R.string.hr_stat_min),
                        value = "$minBpm",
                        unit = bpmUnit,
                        modifier = Modifier.weight(1f)
                    )
                    HrStatPill(
                        label = stringResource(R.string.hr_stat_avg),
                        value = "$avgBpm",
                        unit = bpmUnit,
                        modifier = Modifier.weight(1f)
                    )
                    HrStatPill(
                        label = stringResource(R.string.hr_stat_max),
                        value = "$maxBpm",
                        unit = bpmUnit,
                        modifier = Modifier.weight(1f)
                    )
                }

                val lineColor = MaterialTheme.colorScheme.primary
                val fillTopColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                val fillBottomColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.0f)
                val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f)
                val thresholdColor = MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
                val dotSurface = MaterialTheme.colorScheme.surfaceContainerHigh

                val yMin = (minOf(minBpm, 55) - 5).coerceAtLeast(30).toFloat()
                val yMax = (maxOf(maxBpm, alertThreshold, 110) + 8).toFloat()
                val ySpan = (yMax - yMin).coerceAtLeast(20f)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .pointerInput(samples) {
                            detectTapGestures { offset ->
                                if (samples.size > 1 && size.width > 0) {
                                    val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    inspectedIndex = (ratio * (samples.size - 1)).roundToInt()
                                } else if (samples.size == 1) {
                                    inspectedIndex = 0
                                }
                            }
                        }
                        .pointerInput(samples) {
                            detectHorizontalDragGestures(
                                onDragEnd = { inspectedIndex = -1 },
                                onDragCancel = { inspectedIndex = -1 }
                            ) { change, _ ->
                                change.consume()
                                if (samples.size > 1 && size.width > 0) {
                                    val ratio = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    inspectedIndex = (ratio * (samples.size - 1)).roundToInt()
                                }
                            }
                        }
                        .drawWithCache {
                            val w = size.width
                            val h = size.height
                            val padTop = 10.dp.toPx()
                            val padBottom = 10.dp.toPx()
                            val chartH = (h - padTop - padBottom).coerceAtLeast(1f)

                            fun yFor(bpm: Float): Float {
                                val norm = ((bpm - yMin) / ySpan).coerceIn(0f, 1f)
                                return padTop + chartH * (1f - norm)
                            }

                            val threshY = yFor(alertThreshold.toFloat())
                            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            val gridStrokePx = 1.dp.toPx()
                            val threshStrokePx = 1.2.dp.toPx()
                            val lineStroke = Stroke(
                                width = 2.6.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                            val fillBrush = Brush.verticalGradient(
                                colors = listOf(fillTopColor, fillBottomColor),
                                startY = padTop,
                                endY = padTop + chartH
                            )

                            val pts = samples.mapIndexed { idx, s ->
                                val x = if (samples.size == 1) w / 2f else w * (idx.toFloat() / (samples.size - 1))
                                Offset(x, yFor(s.bpm.toFloat()))
                            }

                            val strokePath = if (pts.size > 1) {
                                Path().apply {
                                    moveTo(pts.first().x, pts.first().y)
                                    for (i in 1 until pts.size) {
                                        val prev = pts[i - 1]
                                        val curr = pts[i]
                                        val midX = (prev.x + curr.x) / 2f
                                        cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                                    }
                                }
                            } else null

                            val fillPath = strokePath?.let { sp ->
                                Path().apply {
                                    addPath(sp)
                                    lineTo(pts.last().x, padTop + chartH)
                                    lineTo(pts.first().x, padTop + chartH)
                                    close()
                                }
                            }

                            onDrawBehind {
                                for (i in 0..3) {
                                    val gy = padTop + chartH * (i / 3f)
                                    drawLine(
                                        color = gridColor,
                                        start = Offset(0f, gy),
                                        end = Offset(w, gy),
                                        strokeWidth = gridStrokePx
                                    )
                                }

                                drawLine(
                                    color = thresholdColor,
                                    start = Offset(0f, threshY),
                                    end = Offset(w, threshY),
                                    strokeWidth = threshStrokePx,
                                    pathEffect = dashEffect
                                )

                                if (pts.size == 1) {
                                    drawCircle(color = lineColor, radius = 6.dp.toPx(), center = pts[0])
                                } else if (strokePath != null && fillPath != null) {
                                    drawPath(path = fillPath, brush = fillBrush)
                                    drawPath(path = strokePath, color = lineColor, style = lineStroke)
                                }

                                val activePt = pts.getOrNull(inspectedIndex)
                                if (activePt != null) {
                                    drawLine(
                                        color = lineColor.copy(alpha = 0.4f),
                                        start = Offset(activePt.x, padTop),
                                        end = Offset(activePt.x, padTop + chartH),
                                        strokeWidth = 1.5.dp.toPx()
                                    )
                                    drawCircle(color = lineColor, radius = 7.dp.toPx(), center = activePt)
                                    drawCircle(color = dotSurface, radius = 3.5.dp.toPx(), center = activePt)
                                }
                            }
                        }
                )
            }
        }
    }
}

@Composable
private fun HrStatPill(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(
                MaterialTheme.colorScheme.surfaceContainerLow,
                RoundedCornerShape(16.dp)
            )
            .padding(vertical = 10.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = unit,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
