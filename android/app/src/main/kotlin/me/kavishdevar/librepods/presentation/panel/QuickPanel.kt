package me.kavishdevar.librepods.presentation.panel

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.activity.compose.setContent
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlin.math.roundToInt
import kotlin.math.tanh
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.LibrePodsApplication
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.presentation.components.BatteryRings
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.data.apple.BuddyState
import me.kavishdevar.librepods.core.devices.AirPodsModel
import me.kavishdevar.librepods.core.devices.AirPodsSpecs
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.BaseCapability
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.data.app.Design
import me.kavishdevar.librepods.data.app.DesignSystem
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.data.app.NightTheme
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.ListeningPreset
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.presentation.activities.MainActivity
import me.kavishdevar.librepods.presentation.components.apple.NoiseControlSettings
import me.kavishdevar.librepods.presentation.components.material.Button
import me.kavishdevar.librepods.presentation.components.material.FilledTonalButton
import me.kavishdevar.librepods.presentation.components.material.FilledTonalIconButton
import me.kavishdevar.librepods.presentation.components.material.FilterChip
import me.kavishdevar.librepods.presentation.components.material.jelly
import me.kavishdevar.librepods.presentation.design.LibrePodsTheme
import me.kavishdevar.librepods.presentation.design.LocalDesign

/**
 * The panel with the batteries and the modes, in a window of its own at the bottom of the screen.
 *
 * It is a plain dialog on purpose: Android moves the finished window in and out by itself, in one motion, and a
 * Quick Settings tile can show it straight from the shade. An activity would first grow out of the tile.
 * [open] starts what is opened from the panel, the panel closes then.
 */
class QuickPanelDialog(context: Context, private val open: (Intent) -> Unit) :
    ComponentDialog(context, R.style.Theme_LibrePods_QuickPanel) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val window = window ?: return
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        val appData = (context.applicationContext as LibrePodsApplication).appDataRepository
        setContentView(
            ComposeView(context).apply {
                setContent {
                    val settings by appData.settings.collectAsState()
                    val darkTheme = when (settings.nightMode) {
                        NightTheme.Dark -> true
                        NightTheme.Light -> false
                        NightTheme.System -> isSystemInDarkTheme()
                    }
                    LaunchedEffect(darkTheme) {
                        WindowCompat.getInsetsController(window, window.decorView).apply {
                            isAppearanceLightStatusBars = false // over the dimmed screen
                            isAppearanceLightNavigationBars = !darkTheme
                        }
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
                        val devices by AirPodsRuntimeHub.devices.collectAsState()
                        val device = remember(devices) { AirPodsRuntimeHub.primaryAppleDevice() }
                        PanelSheet(onDismiss = ::dismiss) {
                            PanelContent(device) { intent ->
                                try {
                                    open(intent)
                                    dismiss()
                                } catch (e: ActivityNotFoundException) {
                                    Log.w("QuickPanel", "Nothing opens $intent", e)
                                }
                            }
                        }
                    }
                }
            }
        )
    }
}

/** Goes down with the finger and closes from there; pulled up, it stretches a little and springs back. */
@Composable
private fun PanelSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var pull by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableIntStateOf(0) }
    val connection = remember(density) {
        val fling = with(density) { 700.dp.toPx() }
        object : NestedScrollConnection {
            var settling: Job? = null

            private fun pullBy(delta: Float) {
                settling?.cancel()
                pull += delta
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // On the way back to its place the panel goes first, then its content scrolls
                val back = when {
                    source != NestedScrollSource.UserInput -> 0f
                    pull > 0f && available.y < 0f -> maxOf(available.y, -pull)
                    pull < 0f && available.y > 0f -> minOf(available.y, -pull)
                    else -> 0f
                }
                if (back != 0f) pullBy(back)
                return Offset(0f, back)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
                pullBy(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull == 0f) return Velocity.Zero
                if (pull > 0f && (available.y > fling || pull > height * 0.3f)) {
                    onDismiss()
                } else {
                    settling = scope.launch {
                        animate(pull, 0f, available.y, spring(dampingRatio = 0.75f, stiffness = 420f)) { value, _ -> pull = value }
                    }
                }
                return available
            }
        }
    }
    val color = MaterialTheme.colorScheme.surfaceContainer
    val title = stringResource(R.string.shortcut_quick_panel)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            .statusBarsPadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .onSizeChanged { height = it.height }
                .graphicsLayer {
                    val limit = 36.dp.toPx()
                    translationY = if (pull >= 0f) pull else limit * tanh(pull / (limit * 4f))
                }
                .drawBehind {
                    // Goes on below the screen, so that no gap opens when the panel is pulled up
                    drawRoundRect(color, size = size.copy(height = size.height + 80.dp.toPx()), cornerRadius = CornerRadius(32.dp.toPx()))
                }
                .pointerInput(Unit) { detectTapGestures { } }
                .semantics {
                    paneTitle = title
                    dismiss { onDismiss(); true }
                }
                .nestedScroll(connection)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 12.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(vertical = 10.dp)
                    .size(32.dp, 4.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant, CircleShape)
            )
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) { content() }
        }
    }
}

@Composable
private fun ColumnScope.PanelContent(device: AppleDevice?, open: (Intent) -> Unit) {
    val context = LocalContext.current
    val config by remember { PixelPrefsRepository.getInstance(context) }.config.collectAsState()
    val connectionState = device?.connectionState?.collectAsState()?.value ?: ConnectionState.DISCONNECTED
    val state = device?.state?.collectAsState()?.value
    val metadata = device?.metadata?.collectAsState()?.value
    val spec = AirPodsSpecs.getSpec(metadata?.model ?: AirPodsModel.AIRPODS_PRO_3)

    val isConnected = connectionState == ConnectionState.CONNECTED
    val currentMode = state?.controlStates?.get(ControlCommandIdentifier.LISTENING_MODE)?.getOrNull(0)?.toInt() ?: 3
    val allowOff = state?.controlStates?.get(ControlCommandIdentifier.ALLOW_OFF_OPTION)?.getOrNull(0)?.toInt() == 1
    val adaptiveRaw = state?.controlStates?.get(ControlCommandIdentifier.AUTO_ANC_STRENGTH)?.getOrNull(0)?.toInt() ?: 50
    val conversationOn = state?.controlStates?.get(ControlCommandIdentifier.CONVERSATION_DETECT_CONFIG)?.getOrNull(0) == 0x01.toByte()

    val bluetoothOn = rememberBluetoothOn()
    PanelHeader(
        imageRes = spec.primaryImageRes,
        name = metadata?.name?.ifBlank { null } ?: stringResource(R.string.find_unknown_airpods),
        status = when {
            isConnected -> stringResource(R.string.island_connected_text)
            !bluetoothOn -> stringResource(R.string.qs_sheet_bluetooth_off)
            connectionState == ConnectionState.CONNECTING -> stringResource(R.string.connecting)
            connectionState == ConnectionState.AVAILABLE -> stringResource(R.string.qs_status_nearby)
            else -> stringResource(R.string.qs_status_disconnected)
        },
        onSettings = { open(appIntent(context)) }
    )
    Spacer(modifier = Modifier.height(12.dp))

    if (isConnected && device != null) {
        BatteryRings(state?.battery.orEmpty())

        // Above the modes, so that they stay under the finger when the slider comes and goes.
        // The Apple design has its own slider inside the selector.
        val isMaterialDesign = LocalDesign.current.system == DesignSystem.Material
        AnimatedVisibility(visible = isMaterialDesign && currentMode == 4) {
            AdaptiveSlider(adaptiveRaw) { strength ->
                AirPodsRuntimeHub.setAdaptiveStrength(context, strength, device.macAddress)
            }
        }
        Spacer(modifier = Modifier.height(10.dp))

        NoiseControlSettings(
            modifier = Modifier.fillMaxWidth().then(if (isMaterialDesign) Modifier else Modifier.height(104.dp)),
            showOffListeningMode = allowOff,
            noiseControlModeValue = currentMode,
            onNoiseControlModeChanged = { mode ->
                AirPodsRuntimeHub.setListeningMode(context, mode, device.macAddress)
            },
            adaptiveStrength = adaptiveRaw,
            onAdaptiveStrengthChanged = { strength ->
                AirPodsRuntimeHub.setAdaptiveStrength(context, strength, device.macAddress)
            },
            showLabels = false,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )

        if (config.panelPresets) {
            val activePreset = ListeningPreset.active(currentMode, adaptiveRaw, conversationOn, config.activePresetId)
            Spacer(modifier = Modifier.height(12.dp))
            PanelSection(stringResource(R.string.w_title_presets)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ListeningPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = activePreset == preset,
                            onClick = { AirPodsRuntimeHub.applyPreset(context, preset, device.macAddress) },
                            label = { Text(stringResource(preset.shortTitleRes)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(preset.iconRes),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        )
                    }
                }
            }
        }

        if (config.panelToggles) {
            Spacer(modifier = Modifier.height(12.dp))
            PanelToggles(device, spec.baseCapabilities, state?.hrmState, state?.currentHeartRate?.bpm)
        }
    } else if (!bluetoothOn) {
        Button(
            onClick = { open(bluetoothIntent(context)) },
            modifier = Modifier.fillMaxWidth().height(56.dp)
        ) {
            Text(stringResource(R.string.qs_sheet_bluetooth_turn_on))
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { AirPodsRuntimeHub.connectOrTakeover(context, device?.macAddress) },
                enabled = connectionState != ConnectionState.CONNECTING,
                modifier = Modifier.weight(1f).height(56.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_qs_takeover),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.connect))
            }
            FilledTonalButton(
                onClick = { open(appIntent(context, LibrePodsIntents.Routes.FIND_AIRPODS)) },
                modifier = Modifier.weight(1f).height(56.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_qs_find_radar),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.w_find))
            }
        }
    }
}

@Composable
private fun PanelHeader(@DrawableRes imageRes: Int, name: String, status: String, onSettings: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, MaterialShapes.Cookie9Sided.toShape()),
            contentAlignment = Alignment.Center
        ) {
            Image(painter = painterResource(imageRes), contentDescription = null, modifier = Modifier.size(34.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMediumEmphasized,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        FilledTonalIconButton(onClick = onSettings) {
            Icon(
                imageVector = Icons.Outlined.Settings,
                contentDescription = stringResource(R.string.settings),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** From the quietest on the left to the most transparent on the right. */
@Composable
private fun AdaptiveSlider(strength: Int, onChange: (Int) -> Unit) {
    var value by remember(strength) { mutableFloatStateOf((100 - strength).toFloat()) }
    var changed by remember { mutableStateOf(false) }
    LaunchedEffect(value, changed) {
        if (!changed) return@LaunchedEffect
        delay(120L)
        onChange((100 - value.roundToInt()).coerceIn(0, 100))
        changed = false
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_noise_cancellation),
            contentDescription = stringResource(R.string.adaptive_less_noise),
            modifier = Modifier.size(28.dp)
        )
        Slider(
            value = value,
            onValueChange = {
                value = it
                changed = true
            },
            valueRange = 0f..100f,
            modifier = Modifier.weight(1f)
        )
        Icon(
            painter = painterResource(R.drawable.ic_transparency),
            contentDescription = stringResource(R.string.adaptive_more_noise),
            modifier = Modifier.size(28.dp)
        )
    }
}

@Composable
private fun rememberBluetoothOn(): Boolean {
    val context = LocalContext.current
    var isOn by remember { mutableStateOf(AirPodsRuntimeHub.isBluetoothOn(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                isOn = AirPodsRuntimeHub.isBluetoothOn(context)
            }
        }
        context.registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), Context.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return isOn
}

/** Android asks the user itself. Without the permission only the settings can turn Bluetooth on. */
private fun bluetoothIntent(context: Context): Intent {
    val allowed = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    return Intent(if (allowed) BluetoothAdapter.ACTION_REQUEST_ENABLE else Settings.ACTION_BLUETOOTH_SETTINGS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

private fun appIntent(context: Context, route: String? = null) = Intent(context, MainActivity::class.java).apply {
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    if (route != null) putExtra(LibrePodsIntents.Extras.OPEN_ROUTE, route)
}

@Composable
private fun PanelSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        content()
    }
}

@Composable
private fun PanelToggles(
    device: AppleDevice,
    capabilities: Set<BaseCapability>,
    hrmState: BuddyState?,
    bpm: Int?
) {
    val context = LocalContext.current
    val settings by device.settings.collectAsState()
    val soundPlaying by AirPodsRuntimeHub.isChimePlaying.collectAsState()
    val on = stringResource(R.string.on)
    val off = stringResource(R.string.off)
    val mac = device.macAddress

    val tiles = buildList<@Composable (Modifier) -> Unit> {
        if (BaseCapability.CONVERSATION_AWARENESS in capabilities) add { modifier ->
            val active = AirPodsRuntimeHub.isConversationAwarenessEnabled(device)
            PanelToggle(R.drawable.ic_qs_conversation, stringResource(R.string.qs_tile_conversation_label), if (active) on else off, active, modifier) {
                AirPodsRuntimeHub.toggleConversationAwareness(context, mac)
            }
        }
        add { modifier ->
            val active = settings.earDetectionEnabled
            PanelToggle(R.drawable.ic_w_ear, stringResource(R.string.w_ear_short), if (active) on else off, active, modifier) {
                AirPodsRuntimeHub.toggleEarDetection(context, mac)
            }
        }
        if (BaseCapability.PPE in capabilities) add { modifier ->
            val active = AirPodsRuntimeHub.isHearingProtectionEnabled(device)
            PanelToggle(R.drawable.ic_qs_hearing_protection, stringResource(R.string.w_protection_short), if (active) stringResource(R.string.qs_tile_protection_on) else off, active, modifier) {
                AirPodsRuntimeHub.toggleHearingProtection(context, mac)
            }
        }
        if (BaseCapability.ADAPTIVE_VOLUME in capabilities) add { modifier ->
            val active = AirPodsRuntimeHub.isAdaptiveVolumeEnabled(device)
            PanelToggle(R.drawable.ic_w_volume, stringResource(R.string.w_volume_short), if (active) on else off, active, modifier) {
                AirPodsRuntimeHub.toggleAdaptiveVolume(context, mac)
            }
        }
        if (BaseCapability.HRM in capabilities) add { modifier ->
            val active = hrmState != null && hrmState != BuddyState.INACTIVE
            val status = when {
                active && bpm != null && bpm > 0 -> stringResource(R.string.qs_tile_heart_value, bpm)
                active -> stringResource(R.string.qs_tile_heart_waiting)
                else -> stringResource(R.string.qs_tile_heart_start)
            }
            PanelToggle(R.drawable.ic_w_heart, stringResource(R.string.w_title_heart), status, active, modifier) {
                AirPodsRuntimeHub.toggleHeartRate(context, mac)
            }
        }
        add { modifier ->
            PanelToggle(
                if (soundPlaying) R.drawable.ic_w_stop else R.drawable.ic_w_sound,
                stringResource(R.string.w_find_sound),
                stringResource(if (soundPlaying) R.string.find_stop_sound else R.string.w_find),
                soundPlaying,
                modifier
            ) { AirPodsRuntimeHub.toggleFindSound(context, mac) }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { tile -> tile(Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Looks and works like a Quick Settings tile. */
@Composable
private fun PanelToggle(
    iconRes: Int,
    label: String,
    status: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val container = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest
    val content = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(if (active) 20.dp else 28.dp),
        color = container,
        contentColor = content,
        modifier = modifier
            .jelly()
            .height(60.dp)
            .semantics { stateDescription = status }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(painter = painterResource(iconRes), contentDescription = null, modifier = Modifier.size(22.dp))
            Column {
                Text(text = label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = content.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
