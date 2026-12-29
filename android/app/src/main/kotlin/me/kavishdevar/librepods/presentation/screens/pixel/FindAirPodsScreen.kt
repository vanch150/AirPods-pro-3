package me.kavishdevar.librepods.presentation.screens.pixel

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateUtils
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.AppleState
import me.kavishdevar.librepods.core.devices.ComponentStatus
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.core.devices.DeviceComponent
import me.kavishdevar.librepods.pixel.AirPodsLocation
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.FinderSide
import me.kavishdevar.librepods.pixel.LostAirPods
import me.kavishdevar.librepods.pixel.PixelConfig
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.pixel.QuietPlace
import me.kavishdevar.librepods.pixel.SavedAirPodsLocation
import me.kavishdevar.librepods.presentation.components.BatteryRings
import me.kavishdevar.librepods.presentation.components.map.MapCamera
import me.kavishdevar.librepods.presentation.components.map.MapPin
import me.kavishdevar.librepods.presentation.components.map.MapPoint
import me.kavishdevar.librepods.presentation.components.map.MAP_TILE
import me.kavishdevar.librepods.presentation.components.map.TileMap
import me.kavishdevar.librepods.presentation.components.material.Button
import me.kavishdevar.librepods.presentation.components.material.FilledTonalButton
import me.kavishdevar.librepods.presentation.components.material.jelly
import me.kavishdevar.librepods.presentation.components.primitives.FluidSelector
import me.kavishdevar.librepods.presentation.components.primitives.StyledConfirmationDialog
import me.kavishdevar.librepods.presentation.components.primitives.StyledList
import me.kavishdevar.librepods.presentation.components.primitives.StyledScaffold
import me.kavishdevar.librepods.presentation.components.primitives.styledListItem
import me.kavishdevar.librepods.presentation.components.primitives.styledToggle

/** A place on the map with everything that has to be said about it. */
private data class Place(val latitude: Double, val longitude: Double, val accuracy: Float, val time: Long) {
    val point = MapPoint.of(latitude, longitude)
    val circle = MapPoint.parts(accuracy, latitude)
}

private enum class Nearness { CONNECTED, HEARD, AWAY }

/**
 * Like the finder of an iPhone: the map with the AirPods and the phone on it, and a sheet with everything else.
 * Without the network of Apple the place of the AirPods is the one where this phone was with them last.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalPermissionsApi::class)
@Composable
fun FindAirPodsScreen(
    navigateBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val prefs = remember { PixelPrefsRepository.getInstance(context) }
    val config by prefs.config.collectAsState()
    val devices by AirPodsRuntimeHub.devices.collectAsState()
    val scope = rememberCoroutineScope()
    val unknownName = stringResource(R.string.find_unknown_airpods)

    // Every pair the phone knows, and those that are only a remembered place by now
    val known = devices.values.filterIsInstance<AppleDevice>().associateBy { it.macAddress.value }
    val macs = (known.keys + config.lastLocations.keys).toList()
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val mac = chosen?.takeIf { it in macs } ?: AirPodsRuntimeHub.primaryAppleDevice()?.macAddress?.value ?: macs.firstOrNull()
    val device = known[mac]
    val state = device?.state?.collectAsState()?.value
    val saved = config.lastLocations[mac]
    @Composable
    fun nameOf(address: String?): String = known[address]?.metadata?.collectAsState()?.value?.name?.ifBlank { null }
        ?: config.lastLocations[address]?.deviceName?.ifBlank { null } ?: unknownName

    val nearness = nearness(device, mac)
    var hasPermission by remember { mutableStateOf(AirPodsLocation.hasPermission(context)) }
    var hasBackground by remember { mutableStateOf(hasBackgroundLocation(context)) }
    val permissions = rememberMultiplePermissionsState(
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    ) { grants ->
        hasPermission = grants.values.any { it }
        if (hasPermission) prefs.update { it.copy(saveLocationOnDisconnect = true) }
    }

    LifecycleStartEffect(Unit) {
        hasPermission = AirPodsLocation.hasPermission(context)
        hasBackground = hasBackgroundLocation(context)
        AirPodsRuntimeHub.setRadarBoost(true)
        onStopOrDispose {
            AirPodsRuntimeHub.setRadarBoost(false)
            AirPodsRuntimeHub.stopFinderChime()
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val phone by produceState<Place?>(null, hasPermission) {
        if (!hasPermission) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // At first whatever is known, so that the map does not wait for a satellite
            AirPodsLocation.bestAvailable(context, timeoutMs = 0L)?.let { value = Place(it.latitude, it.longitude, it.accuracy, it.time) }
            while (true) {
                AirPodsLocation.bestAvailable(context, preferCurrent = true)?.let { value = Place(it.latitude, it.longitude, it.accuracy, it.time) }
                delay(PHONE_PLACE_MS)
            }
        }
    }
    // While they are here, they are where the phone is
    val airPods = if (nearness == Nearness.AWAY) saved?.let { Place(it.latitude, it.longitude, it.accuracyMeters, it.timestampMs) } else phone

    val sheet = rememberBottomSheetScaffoldState()
    var radarOpen by rememberSaveable { mutableStateOf(false) }
    val backdrop = rememberLayerBackdrop()
    val inEar = state?.componentState.orEmpty().filter { it.status == ComponentStatus.IN_EAR }.map { it.component }
    val askInEar = remember { mutableStateOf(false) }
    val askDelete = remember { mutableStateOf(false) }

    StyledScaffold(
        visible = false,
        title = stringResource(R.string.find_airpods),
        navigateBack = navigateBack
    ) { topPadding, bottomPadding ->
        BoxWithConstraints(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            val peek = minOf(SHEET_PEEK + bottomPadding, maxHeight * 0.6f)
            // Below the back button, together with the handle of the sheet
            val sheetMax = maxHeight - topPadding - 116.dp
            BottomSheetScaffold(
                scaffoldState = sheet,
                sheetPeekHeight = peek,
                sheetMaxWidth = Dp.Unspecified,
                sheetShape = RoundedCornerShape(topStart = SHEET_CORNER, topEnd = SHEET_CORNER),
                sheetContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                sheetContent = {
                    Column(
                        modifier = Modifier
                            .heightIn(max = sheetMax)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (macs.size > 1) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                macs.take(3).forEach { address ->
                                    PairChip(nameOf(address), address == mac, Modifier.weight(1f, fill = false)) { chosen = address }
                                }
                            }
                        }
                        Header(nameOf(mac), nearness, airPods, hasPermission)
                        if (nearness == Nearness.CONNECTED) {
                            BatteryRings(state?.battery.orEmpty())
                        } else if (!saved?.batterySummary.isNullOrBlank()) {
                            Text(
                                text = stringResource(R.string.find_battery_then, saved.batterySummary),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        val playing by AirPodsRuntimeHub.isChimePlaying.collectAsState()
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Action(
                                icon = R.drawable.ic_w_sound,
                                title = stringResource(if (playing) R.string.find_stop_sound else R.string.find_action_sound),
                                active = playing,
                                modifier = Modifier.weight(1f)
                            ) {
                                when {
                                    playing -> AirPodsRuntimeHub.stopFinderChime()
                                    nearness != Nearness.CONNECTED -> AirPodsRuntimeHub.connectOrTakeover(context, device?.macAddress)
                                    inEar.isNotEmpty() -> askInEar.value = true
                                    else -> AirPodsRuntimeHub.startFinderChime(context)
                                }
                            }
                            Action(
                                icon = R.drawable.ic_qs_find_radar,
                                title = stringResource(R.string.find_action_near),
                                active = radarOpen,
                                modifier = Modifier.weight(1f)
                            ) {
                                radarOpen = !radarOpen
                                if (radarOpen) scope.launch { sheet.bottomSheetState.expand() }
                            }
                            Action(
                                icon = R.drawable.ic_find_route,
                                title = stringResource(R.string.find_route),
                                enabled = nearness == Nearness.AWAY && saved != null,
                                modifier = Modifier.weight(1f)
                            ) { saved?.let { openRoute(context, it) } }
                        }

                        SoundNote(nearness, playing, inEar)
                        AnimatedVisibility(visible = radarOpen) {
                            FinderRadar(hapticsEnabled = config.radarHapticsEnabled, deviceName = nameOf(mac))
                        }

                        Alerts(config, prefs, nearness, hasPermission, phone) { permissions.launchMultiplePermissionRequest() }
                        if ((config.saveLocationOnDisconnect || config.leftBehindAlert) && hasPermission && !hasBackground) {
                            BackgroundHint(context)
                        }
                        FinderSettings(
                            config = config,
                            prefs = prefs,
                            hasPermission = hasPermission,
                            canSave = phone != null && mac != null,
                            canDelete = saved != null,
                            askPermission = { permissions.launchMultiplePermissionRequest() },
                            onSave = {
                                val here = phone
                                if (here != null && mac != null) {
                                    prefs.saveLocation(
                                        SavedAirPodsLocation(
                                            macAddress = mac,
                                            deviceName = known[mac]?.metadata?.value?.name?.ifBlank { null } ?: saved?.deviceName ?: unknownName,
                                            latitude = here.latitude,
                                            longitude = here.longitude,
                                            accuracyMeters = here.accuracy,
                                            timestampMs = System.currentTimeMillis(),
                                            batterySummary = state?.let { AirPodsRuntimeHub.formatCompactBattery(context, it.battery) }.orEmpty()
                                        )
                                    )
                                    Toast.makeText(context, R.string.find_location_saved_toast, Toast.LENGTH_SHORT).show()
                                }
                            },
                            onDelete = { askDelete.value = true }
                        )
                        Spacer(Modifier.height(bottomPadding))
                    }
                }
            ) {
                FinderMap(
                    enabled = config.mapEnabled,
                    airPods = airPods,
                    phone = phone,
                    together = nearness != Nearness.AWAY,
                    modifier = Modifier.fillMaxWidth().height(maxHeight - peek + SHEET_CORNER)
                )
            }
            if (navigateBack != null) {
                MapButton(
                    onClick = navigateBack,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = topPadding + 8.dp)
                ) { Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = stringResource(R.string.back)) }
            }
        }
    }

    StyledConfirmationDialog(
        showDialog = askInEar,
        title = stringResource(R.string.find_in_ear_dialog_title),
        message = stringResource(
            when {
                DeviceComponent.LEFT in inEar && DeviceComponent.RIGHT in inEar -> R.string.find_in_ear_dialog_both
                DeviceComponent.LEFT in inEar -> R.string.find_in_ear_dialog_left
                else -> R.string.find_in_ear_dialog_right
            }
        ),
        confirmText = stringResource(R.string.find_in_ear_confirm_play),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            askInEar.value = false
            AirPodsRuntimeHub.startFinderChime(context, allowInEar = true)
        },
        onDismiss = { askInEar.value = false },
        backdrop = backdrop
    )
    StyledConfirmationDialog(
        showDialog = askDelete,
        title = stringResource(R.string.find_delete_place),
        message = stringResource(R.string.find_delete_place_text),
        confirmText = stringResource(R.string.delete_action),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            askDelete.value = false
            mac?.let { prefs.clearLocation(it) }
        },
        onDismiss = { askDelete.value = false },
        backdrop = backdrop
    )
}

private val SHEET_PEEK = 330.dp
private val SHEET_CORNER = 28.dp
private const val PHONE_PLACE_MS = 15_000L
private const val HEARD_MS = 30_000L

@Composable
private fun nearness(device: AppleDevice?, mac: String?): Nearness {
    if (device?.connectionState?.collectAsState()?.value == ConnectionState.CONNECTED) return Nearness.CONNECTED
    val sightings by AirPodsRuntimeHub.bleSightings.collectAsState()
    val heard = sightings[mac?.let { runCatching { MacAddress(it) }.getOrNull() }]?.lastSeenElapsedMs
    val fresh by produceState(false, heard) {
        val left = if (heard == null) 0L else heard + HEARD_MS - SystemClock.elapsedRealtime()
        value = left > 0
        if (left > 0) {
            delay(left)
            value = false
        }
    }
    return if (fresh) Nearness.HEARD else Nearness.AWAY
}

private fun hasBackgroundLocation(context: Context) =
    context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

private fun openRoute(context: Context, place: SavedAirPodsLocation) {
    try {
        context.startActivity(LostAirPods.routeIntent(place.latitude, place.longitude))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.find_no_maps_app, Toast.LENGTH_SHORT).show()
    }
}

/** The street of [place] in words, null while it is looked for and when it is not known. */
@Composable
private fun addressOf(place: Place?): String? {
    val context = LocalContext.current
    // A few steps do not change the street: the address is asked for again only some 100 m further
    val key = place?.let { Pair((it.latitude * 1000).toInt(), (it.longitude * 1000).toInt()) }
    return produceState<String?>(null, key) {
        value = place?.let { AirPodsLocation.address(context, it.latitude, it.longitude) }
    }.value
}

@Composable
private fun Header(name: String, nearness: Nearness, place: Place?, hasPermission: Boolean) {
    val address = addressOf(place)
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(DateUtils.MINUTE_IN_MILLIS)
            value = System.currentTimeMillis()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = name,
            style = MaterialTheme.typography.headlineSmallEmphasized,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = when {
                nearness == Nearness.AWAY && place == null -> stringResource(R.string.find_place_unknown)
                address != null -> address
                nearness == Nearness.CONNECTED -> stringResource(R.string.find_state_connected)
                nearness == Nearness.HEARD -> stringResource(R.string.find_state_heard)
                else -> stringResource(R.string.find_place_on_map)
            },
            style = MaterialTheme.typography.bodyLarge
        )
        Text(
            text = when {
                nearness == Nearness.CONNECTED -> stringResource(R.string.find_with_you)
                nearness == Nearness.HEARD -> stringResource(R.string.find_heard)
                place == null -> stringResource(if (hasPermission) R.string.find_no_saved_location else R.string.find_no_permission)
                now - place.time < DateUtils.MINUTE_IN_MILLIS -> stringResource(R.string.find_seen_now)
                else -> stringResource(
                    R.string.find_seen_ago,
                    DateUtils.getRelativeTimeSpanString(place.time, maxOf(now, place.time), DateUtils.MINUTE_IN_MILLIS)
                )
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (nearness == Nearness.AWAY) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun PairChip(name: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest, label = "pair"
    )
    Text(
        text = name,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .jelly()
            .clip(CircleShape)
            .background(color)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    )
}

@Composable
private fun Action(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val container by animateColorAsState(
        if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer, label = "action"
    )
    val content = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer
    Column(
        modifier = modifier
            .jelly(enabled)
            .clip(RoundedCornerShape(24.dp))
            .background(if (enabled) container else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val tint = if (enabled) content else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
        Text(text = title, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Which bud should sound, and why the sound may not be heard. */
@Composable
private fun SoundNote(nearness: Nearness, playing: Boolean, inEar: List<DeviceComponent>) {
    val side by AirPodsRuntimeHub.chimeSide.collectAsState()
    if (nearness != Nearness.CONNECTED) {
        Text(
            text = stringResource(R.string.find_sound_disconnected_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val sides = listOf(FinderSide.LEFT to R.string.left, FinderSide.BOTH to R.string.find_both, FinderSide.RIGHT to R.string.right)
        FluidSelector(
            count = sides.size,
            selectedIndex = sides.indexOfFirst { it.first == side },
            onSelect = { AirPodsRuntimeHub.setChimeSide(sides[it].first) },
            height = 48.dp,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        ) { Text(stringResource(sides[it].second), style = MaterialTheme.typography.labelLarge, maxLines = 1) }
        val note = if (playing) R.string.find_chime_playing_notice else if (inEar.isNotEmpty()) R.string.find_in_ear_notice else null
        if (note != null) {
            Text(
                text = stringResource(note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Alerts(
    config: PixelConfig,
    prefs: PixelPrefsRepository,
    nearness: Nearness,
    hasPermission: Boolean,
    phone: Place?,
    askPermission: () -> Unit
) {
    StyledList(title = stringResource(R.string.find_alerts_section)) {
        styledToggle(
            label = stringResource(R.string.find_alert_found),
            description = stringResource(if (nearness == Nearness.AWAY) R.string.find_alert_found_desc else R.string.find_alert_found_here),
            checked = config.foundAlert,
            enabled = nearness == Nearness.AWAY || config.foundAlert,
            onCheckedChange = { on -> prefs.update { it.copy(foundAlert = on) } }
        )
        styledToggle(
            label = stringResource(R.string.find_alert_left),
            description = stringResource(R.string.find_alert_left_desc),
            checked = config.leftBehindAlert,
            onCheckedChange = { on ->
                if (on && !hasPermission) askPermission()
                prefs.update { it.copy(leftBehindAlert = on) }
            }
        )
        if (config.leftBehindAlert) {
            val here = phone?.let { place -> config.quietPlaces.firstOrNull { it.isNear(place.latitude, place.longitude) } }
            styledListItem(
                contentText = stringResource(if (here == null) R.string.find_quiet_add else R.string.find_quiet_remove),
                supportingText = stringResource(R.string.find_quiet_desc, config.quietPlaces.size),
                onClick = if (phone == null) null else {
                    {
                        prefs.update {
                            it.copy(quietPlaces = if (here != null) it.quietPlaces - here else it.quietPlaces + QuietPlace(phone.latitude, phone.longitude))
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun FinderSettings(
    config: PixelConfig,
    prefs: PixelPrefsRepository,
    hasPermission: Boolean,
    canSave: Boolean,
    canDelete: Boolean,
    askPermission: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit
) {
    StyledList(title = stringResource(R.string.find_settings_section)) {
        styledToggle(
            label = stringResource(R.string.find_save_location_toggle),
            description = stringResource(R.string.find_save_location_desc),
            checked = config.saveLocationOnDisconnect && hasPermission,
            onCheckedChange = { on -> if (on && !hasPermission) askPermission() else prefs.update { it.copy(saveLocationOnDisconnect = on) } }
        )
        styledToggle(
            label = stringResource(R.string.find_map_toggle),
            description = stringResource(R.string.find_map_desc),
            checked = config.mapEnabled,
            onCheckedChange = { on -> prefs.update { it.copy(mapEnabled = on) } }
        )
        styledToggle(
            label = stringResource(R.string.find_loud),
            description = stringResource(R.string.find_loud_desc),
            checked = config.loudFindSound,
            onCheckedChange = { on -> prefs.update { it.copy(loudFindSound = on) } }
        )
        styledToggle(
            label = stringResource(R.string.find_radar_haptics),
            description = stringResource(R.string.find_radar_haptics_desc),
            checked = config.radarHapticsEnabled,
            onCheckedChange = { on -> prefs.update { it.copy(radarHapticsEnabled = on) } }
        )
        if (canSave) styledListItem(contentText = stringResource(R.string.find_save_now), onClick = onSave)
        if (canDelete) styledListItem(contentText = stringResource(R.string.find_delete_place), onClick = onDelete)
    }
}

@Composable
private fun BackgroundHint(context: Context) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.find_bg_location_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.find_bg_location_desc), style = MaterialTheme.typography.bodySmall)
            FilledTonalButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                )
            }) { Text(stringResource(R.string.open_app_settings)) }
        }
    }
}

@Composable
private fun MapButton(onClick: () -> Unit, modifier: Modifier = Modifier, icon: @Composable () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = modifier.size(48.dp).jelly()) { icon() }
}

@Composable
private fun FinderMap(enabled: Boolean, airPods: Place?, phone: Place?, together: Boolean, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val camera = remember { MapCamera((airPods ?: phone)?.point ?: MapPoint(0.5, 0.35), if (airPods ?: phone != null) MapCamera.STREET_ZOOM else MapCamera.MIN_ZOOM) }
    var movedByHand by remember { mutableStateOf(false) }
    var placed by remember { mutableStateOf(airPods != null || phone != null) }
    var offline by remember { mutableStateOf(false) }
    val tilePx = with(LocalDensity.current) { MAP_TILE.toPx() }

    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        suspend fun showAll() {
            val a = airPods?.point
            val b = phone?.point
            val (target, zoom) = when {
                a != null && b != null && !together ->
                    MapPoint((a.x + b.x) / 2, (a.y + b.y) / 2) to MapCamera.zoomFor(a, b, width, height, tilePx)
                else -> (a ?: b ?: return) to MapCamera.STREET_ZOOM
            }
            // At first straight to the place, without flying over half of the world
            if (placed) camera.moveTo(target, zoom) else camera.jumpTo(target, zoom)
            placed = true
        }
        LaunchedEffect(airPods?.point, phone?.point, together) { if (!movedByHand) showAll() }

        if (enabled) {
            val primary = MaterialTheme.colorScheme.primary
            val pins = listOfNotNull(
                phone?.let { MapPin(it.point, it.circle, PHONE_BLUE) { PhoneDot() } },
                airPods?.let { MapPin(it.point, if (together) 0.0 else it.circle, primary) { AirPodsPin() } }
            )
            TileMap(
                camera = camera,
                pins = pins,
                modifier = Modifier.fillMaxSize(),
                onMoved = { movedByHand = true },
                onOffline = { offline = it }
            )
            val uri = Uri.parse("https://www.openstreetmap.org/copyright")
            val context = LocalContext.current
            Text(
                text = stringResource(R.string.find_map_source),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = SHEET_CORNER + 6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.8f))
                    .clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) } }
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
            if (airPods != null || phone != null) {
                MapButton(
                    onClick = {
                        movedByHand = false
                        scope.launch { showAll() }
                    },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = SHEET_CORNER + 10.dp)
                ) { Icon(painterResource(R.drawable.ic_find_me), contentDescription = stringResource(R.string.find_center_map)) }
            }
        }
        if (!enabled || offline) {
            Text(
                text = stringResource(if (enabled) R.string.find_map_offline else R.string.find_map_off),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 48.dp).padding(top = 120.dp)
            )
        }
    }
}

private val PHONE_BLUE = Color(0xFF3B82F6)

@Composable
private fun PhoneDot() {
    Box(Modifier.size(22.dp).background(Color.White, CircleShape).padding(3.dp).background(PHONE_BLUE, CircleShape))
}

@Composable
private fun AirPodsPin() {
    Box(
        modifier = Modifier
            .size(52.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .border(3.dp, MaterialTheme.colorScheme.surface, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_airpods),
            contentDescription = stringResource(R.string.find_unknown_airpods),
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(28.dp)
        )
    }
}
