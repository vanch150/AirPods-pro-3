package me.kavishdevar.librepods.presentation.screens.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.LibrePodsApplication
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.devices.AirPodsModel
import me.kavishdevar.librepods.core.devices.AirPodsSpecs
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.data.app.IslandSettings
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.MaterialCapsule
import me.kavishdevar.librepods.presentation.components.primitives.StyledList
import me.kavishdevar.librepods.presentation.components.primitives.StyledScaffold
import me.kavishdevar.librepods.presentation.components.primitives.styledListItem
import me.kavishdevar.librepods.presentation.components.primitives.styledToggle
import me.kavishdevar.librepods.presentation.overlays.CaseCardInfo
import me.kavishdevar.librepods.presentation.overlays.caseCardInfo
import me.kavishdevar.librepods.presentation.overlays.islandInfo
import me.kavishdevar.librepods.presentation.viewmodel.AppSettingsViewModel

/** What appears by itself: next to the camera and from below. Sizes and places are found out, not set. */
@Composable
fun PopupSettingsScreen(viewModel: AppSettingsViewModel, navigateBack: (() -> Unit)?) {
    val context = LocalContext.current
    val app = context.applicationContext as LibrePodsApplication
    val state by viewModel.uiState.collectAsState()
    val devices by viewModel.deviceSettings.collectAsState()
    val capsuleInstalled = remember { MaterialCapsule.isInstalled(context) }
    val scope = rememberCoroutineScope()

    val island = state.settings.islandSettings
    val capsule = capsuleInstalled && island.showInMaterialCapsule
    val ownIsland = !capsule && devices.any { it.showIslandPopup }
    val card = devices.any { it.showBottomSheetPopup }
    fun choose(inCapsule: Boolean, inIsland: Boolean) {
        viewModel.updateSettings { it.copy(islandSettings = it.islandSettings.copy(showInMaterialCapsule = inCapsule)) }
        viewModel.updateDeviceSettings { it.copy(showIslandPopup = inIsland) }
    }
    fun change(transform: (IslandSettings) -> IslandSettings) =
        viewModel.updateSettings { it.copy(islandSettings = transform(it.islandSettings)) }

    StyledScaffold(
        title = stringResource(R.string.overlay_settings),
        navigateBack = navigateBack
    ) { topPadding, bottomPadding ->
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.height(topPadding))
            StyledList(title = stringResource(R.string.popup_camera), description = stringResource(R.string.popup_camera_desc)) {
                styledListItem(
                    contentText = stringResource(R.string.island_popup),
                    supportingText = stringResource(R.string.island_popup_description),
                    selected = ownIsland,
                    onClick = { choose(inCapsule = false, inIsland = true) }
                )
                if (capsuleInstalled) {
                    styledListItem(
                        contentText = stringResource(R.string.material_capsule),
                        supportingText = stringResource(R.string.material_capsule_description),
                        selected = capsule,
                        onClick = { choose(inCapsule = true, inIsland = false) }
                    )
                }
                styledListItem(
                    contentText = stringResource(R.string.popup_nothing),
                    selected = !capsule && !ownIsland,
                    onClick = { choose(inCapsule = false, inIsland = false) }
                )
            }
            if (capsule || ownIsland) {
                StyledList {
                    if (ownIsland) {
                        styledToggle(
                            label = stringResource(R.string.island_open_large),
                            description = stringResource(R.string.island_open_large_desc),
                            checked = island.enableExpanded,
                            onCheckedChange = { on -> change { it.copy(enableExpanded = on) } }
                        )
                        styledToggle(
                            label = stringResource(R.string.island_modes),
                            checked = island.showListeningModeControl,
                            onCheckedChange = { on -> change { it.copy(showListeningModeControl = on) } }
                        )
                        styledToggle(
                            label = stringResource(R.string.island_keep),
                            description = stringResource(R.string.island_keep_desc),
                            checked = island.keepCompactVisible,
                            onCheckedChange = { on ->
                                change { it.copy(keepCompactVisible = on) }
                                if (!on) app.islandWindow.close()
                            }
                        )
                    }
                    styledListItem(
                        contentText = stringResource(R.string.popup_show),
                        onClick = {
                            if (capsule) MaterialCapsule.show(context, viewModel.currentBudsBattery() ?: 100)
                            else showIslandSample(context, app, island.enableExpanded, scope)
                        }
                    )
                }
            }

            StyledList(title = stringResource(R.string.popup_card), description = stringResource(R.string.popup_card_desc)) {
                styledToggle(
                    label = stringResource(R.string.proximity_card),
                    checked = card,
                    onCheckedChange = { on -> viewModel.updateDeviceSettings { it.copy(showBottomSheetPopup = on) } }
                )
                if (card) {
                    styledToggle(
                        label = stringResource(R.string.popup_card_both),
                        description = stringResource(R.string.popup_card_both_desc),
                        checked = state.settings.proximityCardSettings.requireBothBudsInCase,
                        onCheckedChange = { on ->
                            viewModel.updateSettings { it.copy(proximityCardSettings = it.proximityCardSettings.copy(requireBothBudsInCase = on)) }
                        }
                    )
                }
                styledListItem(contentText = stringResource(R.string.popup_show), onClick = { showCardSample(app) })
            }

            if ((ownIsland || card) && !state.accessibilityServiceAvailable) {
                StyledList(description = stringResource(R.string.popup_access_desc)) {
                    styledListItem(
                        contentText = stringResource(R.string.popup_access),
                        onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    )
                    if (!Settings.canDrawOverlays(context)) {
                        styledListItem(
                            contentText = stringResource(R.string.popup_overlay),
                            onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null))
                                )
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(bottomPadding))
        }
    }
}

private fun pair(): AppleDevice? = AirPodsRuntimeHub.primaryAppleDevice()

private fun showIslandSample(context: Context, app: LibrePodsApplication, expanded: Boolean, scope: CoroutineScope) {
    val device = pair() ?: return
    app.islandWindow.show(
        info = islandInfo(context, device),
        expanded = expanded,
        stays = false,
        onMode = { scope.launch { device.setControlCommand(ControlCommandIdentifier.LISTENING_MODE, it) } },
        onStrength = { scope.launch { device.setControlCommand(ControlCommandIdentifier.AUTO_ANC_STRENGTH, it) } }
    )
}

private fun showCardSample(app: LibrePodsApplication) {
    val device = pair()
    val spec = AirPodsSpecs.getSpec(AirPodsModel.AIRPODS_PRO_3)
    app.caseCardWindow.show(
        info = device?.let { caseCardInfo(app, it) } ?: CaseCardInfo(app.getString(R.string.find_unknown_airpods), spec.primaryImageRes, spec.caseImageRes, emptySet(), false),
        onConnect = { if (device != null && device.connectionState.value != ConnectionState.CONNECTED) AirPodsRuntimeHub.connectOrTakeover(app, device.macAddress) }
    )
}
