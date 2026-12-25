package me.kavishdevar.librepods.presentation.activities

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import me.kavishdevar.librepods.LibrePodsApplication
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.devices.AirPodsModel
import me.kavishdevar.librepods.core.devices.AirPodsSpecs
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatteryStatus
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.data.app.Design
import me.kavishdevar.librepods.data.app.DesignSystem
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.data.app.NightTheme
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.ListeningPreset
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.presentation.components.apple.NoiseControlSettings
import me.kavishdevar.librepods.presentation.design.LibrePodsTheme
import me.kavishdevar.librepods.presentation.design.LocalDesign
import me.kavishdevar.librepods.services.LibrePodsService
import kotlin.math.roundToInt

class QuickSettingsDialogActivity : ComponentActivity() {

    private var isServiceBound = false
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {}
        override fun onServiceDisconnected(name: ComponentName?) {}
    }

    override fun onStart() {
        super.onStart()
        val hasBtConnect = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (hasBtConnect && !isServiceBound) {
            val serviceIntent = Intent(this, LibrePodsService::class.java)
            try {
                startForegroundService(serviceIntent)
            } catch (_: Exception) {
                // Bind below will still attach if FGS start isn't needed
            }
            isServiceBound = bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    override fun onStop() {
        if (isServiceBound) {
            try {
                unbindService(serviceConnection)
            } catch (_: Exception) {}
            isServiceBound = false
        }
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appDataRepository = (application as LibrePodsApplication).appDataRepository

        setContent {
            val settings by appDataRepository.settings.collectAsState()
            val darkTheme = when (settings.nightMode) {
                NightTheme.Dark -> true
                NightTheme.Light -> false
                NightTheme.System -> isSystemInDarkTheme()
            }

            val view = LocalView.current
            LaunchedEffect(darkTheme) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }

            LibrePodsTheme(
                design = Design(
                    system = settings.designSystem,
                    iconStyle = settings.iconStyle,
                    colorStyle = settings.colorStyle,
                    paletteStyle = settings.paletteStyle,
                    overrideMaterialColor = settings.overrideMaterialColor,
                    contrastLevel = settings.contrastLevel,
                    amoledMode = settings.amoledMode
                ),
                accessibilitySettings = settings.accessibilitySettings,
                fontSettings = settings.fontSettings,
                darkTheme = darkTheme
            ) {
                QuickControlSheetHost(
                    onDismiss = { finish() },
                    onOpenApp = { route ->
                        val intent = Intent(this, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            if (route != null) putExtra(LibrePodsIntents.Extras.OPEN_ROUTE, route)
                        }
                        startActivity(intent)
                        finish()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickControlSheetHost(
    onDismiss: () -> Unit,
    onOpenApp: (String?) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val devices by AirPodsRuntimeHub.devices.collectAsState()
    val pixelConfig by PixelPrefsRepository.getInstance(context).config.collectAsState()

    val device: AppleDevice? = remember(devices) {
        AirPodsRuntimeHub.primaryAppleDevice()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        QuickControlSheetContent(
            device = device,
            activePresetId = pixelConfig.activePresetId,
            onOpenApp = onOpenApp
        )
    }
}

@Composable
private fun QuickControlSheetContent(
    device: AppleDevice?,
    activePresetId: String?,
    onOpenApp: (String?) -> Unit
) {
    val context = LocalContext.current
    val connectionState = device?.connectionState?.collectAsState()?.value ?: ConnectionState.DISCONNECTED
    val state = device?.state?.collectAsState()?.value
    val metadata = device?.metadata?.collectAsState()?.value
    val spec = AirPodsSpecs.getSpec(metadata?.model ?: AirPodsModel.AIRPODS_PRO_3)

    val isConnected = connectionState == ConnectionState.CONNECTED
    val currentMode = state?.controlStates?.get(ControlCommandIdentifier.LISTENING_MODE)?.getOrNull(0)?.toInt() ?: 3
    val allowOff = state?.controlStates?.get(ControlCommandIdentifier.ALLOW_OFF_OPTION)?.getOrNull(0)?.toInt() == 1
    val adaptiveRaw = state?.controlStates?.get(ControlCommandIdentifier.AUTO_ANC_STRENGTH)?.getOrNull(0)?.toInt() ?: 50
    val conversationOn = state?.controlStates?.get(ControlCommandIdentifier.CONVERSATION_DETECT_CONFIG)?.getOrNull(0) == 0x01.toByte()
    val hearingProtectionOn = state?.controlStates?.get(ControlCommandIdentifier.PPE_TOGGLE_CONFIG)?.getOrNull(0)?.toInt() == 1

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(spec.primaryImageRes),
                        contentDescription = null,
                        modifier = Modifier.size(36.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column {
                    Text(
                        text = metadata?.name?.ifBlank { stringResource(R.string.find_unknown_airpods) } ?: stringResource(R.string.find_unknown_airpods),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when (connectionState) {
                            ConnectionState.CONNECTED -> stringResource(R.string.island_connected_text)
                            ConnectionState.CONNECTING -> stringResource(R.string.connecting)
                            ConnectionState.AVAILABLE -> stringResource(R.string.qs_status_nearby)
                            else -> stringResource(R.string.qs_status_disconnected)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalIconButton(
                    onClick = { onOpenApp(LibrePodsIntents.Routes.FIND_AIRPODS) },
                    shapes = IconButtonDefaults.shapes()
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_qs_find_radar),
                        contentDescription = stringResource(R.string.find_airpods),
                        modifier = Modifier.size(20.dp)
                    )
                }
                FilledTonalIconButton(
                    onClick = { onOpenApp(null) },
                    shapes = IconButtonDefaults.shapes()
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = stringResource(R.string.settings),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Battery pills (filter to valid live 1..100 readings)
        val validBatteries = state?.battery.orEmpty().filter {
            it.level in 1..100 && it.status != BatteryStatus.DISCONNECTED
        }
        if (validBatteries.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val left = validBatteries.find { it.component == BatteryComponent.LEFT }
                val right = validBatteries.find { it.component == BatteryComponent.RIGHT }
                val caseBat = validBatteries.find { it.component == BatteryComponent.CASE }

                left?.let {
                    BatteryPillCard(
                        label = stringResource(R.string.left),
                        battery = it,
                        modifier = Modifier.weight(1f)
                    )
                }
                right?.let {
                    BatteryPillCard(
                        label = stringResource(R.string.right),
                        battery = it,
                        modifier = Modifier.weight(1f)
                    )
                }
                caseBat?.let {
                    BatteryPillCard(
                        label = stringResource(R.string.case_alt),
                        battery = it,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (isConnected && device != null) {
            // Expressive listening mode segmented controls
            val isAppleDesign = LocalDesign.current.system == DesignSystem.Apple
            NoiseControlSettings(
                modifier = Modifier.fillMaxWidth().then(if (isAppleDesign) Modifier.height(104.dp) else Modifier),
                showOffListeningMode = allowOff,
                noiseControlModeValue = currentMode,
                onNoiseControlModeChanged = { mode ->
                    AirPodsRuntimeHub.setListeningMode(context, mode, device.macAddress)
                },
                adaptiveStrength = adaptiveRaw,
                onAdaptiveStrengthChanged = { strength ->
                    AirPodsRuntimeHub.setAdaptiveStrength(context, strength, device.macAddress)
                },
                showLabels = true
            )

            // Adaptive Audio Strength quick slider (Material mode only; Apple mode includes inline slider)
            val isMaterialDesign = LocalDesign.current.system == DesignSystem.Material
            AnimatedVisibility(visible = isMaterialDesign && currentMode == 4) {
                var uiSlider by remember(adaptiveRaw) { mutableFloatStateOf((100 - adaptiveRaw).toFloat()) }
                var userModified by remember { mutableStateOf(false) }
                LaunchedEffect(uiSlider, userModified) {
                    if (!userModified) return@LaunchedEffect
                    delay(120L)
                    AirPodsRuntimeHub.setAdaptiveStrength(
                        context,
                        (100 - uiSlider.roundToInt()).coerceIn(0, 100),
                        device.macAddress
                    )
                    userModified = false
                }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.adaptive_less_noise),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(R.string.adaptive_more_noise),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Slider(
                            value = uiSlider,
                            onValueChange = {
                                uiSlider = it
                                userModified = true
                            },
                            valueRange = 0f..100f
                        )
                    }
                }
            }

            // Quick toggles row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilterChip(
                    selected = conversationOn,
                    onClick = { AirPodsRuntimeHub.toggleConversationAwareness(context, device.macAddress) },
                    label = {
                        Text(
                            text = stringResource(R.string.qs_tile_conversation_label),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_qs_conversation),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.weight(1f)
                )

                FilterChip(
                    selected = hearingProtectionOn,
                    onClick = { AirPodsRuntimeHub.toggleHearingProtection(context, device.macAddress) },
                    label = {
                        Text(
                            text = stringResource(R.string.qs_tile_hearing_protection_label),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_qs_hearing_protection),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            // Smart Presets quick row
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.presets_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ListeningPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = activePresetId == preset.id,
                            onClick = { AirPodsRuntimeHub.applyPreset(context, preset, device.macAddress) },
                            label = { Text(stringResource(preset.titleRes)) }
                        )
                    }
                }
            }
        } else {
            // Not connected -> instant Takeover / Connect CTA
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.qs_sheet_disconnected_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { AirPodsRuntimeHub.connectOrTakeover(context, device?.macAddress) },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_qs_takeover),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.qs_takeover_button))
                        }
                        FilledTonalButton(
                            onClick = { onOpenApp(LibrePodsIntents.Routes.FIND_AIRPODS) },
                            shapes = ButtonDefaults.shapes()
                        ) {
                            Text(stringResource(R.string.qs_tile_find_label))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BatteryPillCard(
    label: String,
    battery: Battery,
    modifier: Modifier = Modifier
) {
    val level = battery.level.coerceIn(0, 100)
    val charging = battery.status == BatteryStatus.CHARGING || battery.status == BatteryStatus.OPTIMIZED_CHARGING
    val progressColor = when {
        charging -> MaterialTheme.colorScheme.tertiary
        level <= 20 -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (charging) "$level%⚡" else "$level%",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (charging) {
                LinearWavyProgressIndicator(
                    progress = { level / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp),
                    color = progressColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            } else {
                LinearProgressIndicator(
                    progress = { level / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = progressColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }
        }
    }
}
