/*
    LibrePods - AirPods liberated from Apple’s ecosystem
    Copyright (C) 2025 LibrePods contributors

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.
*/

package me.kavishdevar.librepods.presentation.screens.settings

import android.content.Intent
import android.os.Process
import android.widget.Toast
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.pixel.MaterialCapsule
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.presentation.components.common.AppInfoCard
import me.kavishdevar.librepods.presentation.components.common.DeviceInfoCard
import me.kavishdevar.librepods.presentation.components.primitives.StyledConfirmationDialog
import me.kavishdevar.librepods.presentation.components.primitives.StyledList
import me.kavishdevar.librepods.presentation.components.primitives.StyledListItem
import me.kavishdevar.librepods.presentation.components.primitives.StyledListItemOrientation
import me.kavishdevar.librepods.presentation.components.primitives.StyledScaffold
import me.kavishdevar.librepods.presentation.components.primitives.styledListItem
import me.kavishdevar.librepods.presentation.components.primitives.styledToggle
import me.kavishdevar.librepods.presentation.viewmodel.AppSettingsViewModel
import me.kavishdevar.librepods.utils.XposedState
import kotlin.system.exitProcess

@Composable
fun AppSettingsScreen(
    viewModel: AppSettingsViewModel = viewModel(),
    navigateBack: (() -> Unit)?,
    navigateToQuickSettings: () -> Unit,
    navigateToFindAirPods: () -> Unit,
    navigateToAutomations: () -> Unit,
    navigateToOpenSourceLicenses: () -> Unit,
    navigateToReleaseNotesScreen: () -> Unit,
    navigateToBleSettingsScreen: () -> Unit,
    navigateToAppAppearanceScreen: () -> Unit,
    navigateToAppAccessibilityScreen: () -> Unit,
    navigateToIslandSettingsScreen: () -> Unit,
    navigateToProxCardSizeAndPosition: () -> Unit,
    navigateToProxCardCustomize: () -> Unit
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val state by viewModel.uiState.collectAsState()
    val backdrop = rememberLayerBackdrop()

    val capsuleInstalled = remember { MaterialCapsule.isInstalled(context) }
    val capsuleActive = capsuleInstalled && state.settings.islandSettings.showInMaterialCapsule

    val deviceSettings by viewModel.deviceSettings.collectAsState()

    StyledScaffold(
        title = stringResource(R.string.settings),
        navigateBack = navigateBack
    ) { topPadding, bottomPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(topPadding))
            Spacer(modifier = Modifier.height(12.dp))

            StyledList(title = stringResource(R.string.interface_section_title)) {
                styledListItem(
                    contentText = stringResource(R.string.appearance),
                    supportingText = stringResource(R.string.appearance_subtitle),
                    orientation = StyledListItemOrientation.Vertical,
                    onClick = navigateToAppAppearanceScreen
                )

                styledListItem(
                    contentText = stringResource(R.string.accessibility),
                    supportingText = stringResource(R.string.app_accessibility_subtitle),
                    orientation = StyledListItemOrientation.Vertical,
                    onClick = navigateToAppAccessibilityScreen
                )

                styledListItem(
                    contentText = stringResource(R.string.island_settings),
                    supportingText = stringResource(R.string.island_settings_subtitle),
                    orientation = StyledListItemOrientation.Vertical,
                    onClick = navigateToIslandSettingsScreen
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            StyledList(title = stringResource(R.string.overlay_settings)) {
                if (capsuleInstalled) {
                    styledToggle(
                        label = stringResource(R.string.material_capsule),
                        description = stringResource(R.string.material_capsule_description),
                        checked = capsuleActive,
                        onCheckedChange = { checked ->
                            viewModel.updateSettings {
                                it.copy(islandSettings = it.islandSettings.copy(showInMaterialCapsule = checked))
                            }
                            // Shows at once whether the capsule app accepts the event
                            if (checked) MaterialCapsule.show(context, viewModel.currentBudsBattery() ?: 100)
                        }
                    )
                }
                if (deviceSettings.isNotEmpty()) {
                    styledToggle(
                        label = stringResource(R.string.island_popup),
                        description = stringResource(
                            if (capsuleActive) R.string.island_popup_replaced_by_capsule else R.string.island_popup_description
                        ),
                        checked = !capsuleActive && deviceSettings.any { it.showIslandPopup },
                        enabled = !capsuleActive,
                        onCheckedChange = { checked -> viewModel.updateDeviceSettings { it.copy(showIslandPopup = checked) } }
                    )
                    styledToggle(
                        label = stringResource(R.string.proximity_card),
                        description = stringResource(R.string.proximity_card_description),
                        checked = deviceSettings.any { it.showBottomSheetPopup },
                        onCheckedChange = { checked -> viewModel.updateDeviceSettings { it.copy(showBottomSheetPopup = checked) } }
                    )
                }
                styledListItem(
                    contentText = stringResource(R.string.proximity_card_size_and_position),
                    onClick = navigateToProxCardSizeAndPosition
                )
                styledListItem(
                    contentText = stringResource(R.string.proximity_card_customize),
                    onClick = navigateToProxCardCustomize
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            StyledList(title = stringResource(R.string.interaction)) {
                styledToggle(
                    label = stringResource(R.string.swipe_anywhere_to_go_back),
                    description = stringResource(R.string.swipe_anywhere_to_go_back_desc),
                    checked = state.settings.swipeAnywhereForBack,
                    onCheckedChange = { checked ->
                        viewModel.updateSettings {
                            it.copy(swipeAnywhereForBack = checked)
                        }
                    },
                )

                styledToggle(
                    label = stringResource(R.string.use_highest_refresh_rate),
                    description = stringResource(R.string.use_highest_refresh_rate_desc),
                    checked = state.settings.useHighestRefreshRate,
                    onCheckedChange = { checked ->
                        viewModel.updateSettings {
                            it.copy(useHighestRefreshRate = checked)
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            StyledList(
                title = stringResource(R.string.advanced_options),
                description = stringResource(R.string.do_not_change)
            ) {
                if (XposedState.isAvailable && XposedState.bluetoothScopeEnabled) {
                    val restartBluetoothText =
                        stringResource(R.string.found_offset_restart_bluetooth)
                    styledToggle(
                        label = stringResource(R.string.act_as_an_apple_device) + " (${
                            stringResource(R.string.requires_xposed)
                        })",
                        description = stringResource(R.string.act_as_an_apple_device_description),
                        checked = state.vendorIdHook,
                        onCheckedChange = { checked ->
                            Toast.makeText(context, restartBluetoothText, Toast.LENGTH_SHORT).show()
                            viewModel.setVendorIdHook(checked)
                        }
                    )
                }

                styledToggle(
                    label = stringResource(R.string.enable_debug_mode),
                    description = stringResource(R.string.debug_mode_description),
                    checked = state.settings.debugMode,
                    onCheckedChange = { checked ->
                        viewModel.updateSettings {
                            it.copy(debugMode = checked)
                        }
                    }
                )

                styledListItem(
                    contentText = stringResource(R.string.ble_settings),
                    orientation = StyledListItemOrientation.Vertical,
                    onClick = navigateToBleSettingsScreen
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            DeviceInfoCard()

            Spacer(modifier = Modifier.height(16.dp))

            AppInfoCard(navigateToReleaseNotesScreen)

            Spacer(modifier = Modifier.height(16.dp))

            val errorOpeningGitHubLink = stringResource(R.string.error_opening_github_link)
            StyledList(title = stringResource(R.string.upstream_section_title)) {
                styledListItem(
                    contentText = stringResource(R.string.upstream_repo_title),
                    supportingText = stringResource(R.string.upstream_repo_desc),
                    orientation = StyledListItemOrientation.Vertical,
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, "https://github.com/librepods-org/librepods".toUri())
                            )
                        } catch (_: Exception) {
                            Toast.makeText(context, errorOpeningGitHubLink, Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                styledListItem(
                    contentText = stringResource(R.string.open_source_licenses),
                    onClick = navigateToOpenSourceLicenses,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            StyledListItem(
                contentText = stringResource(R.string.reset_app_settings),
                onClick = viewModel::showResetDialog,
            )

            Spacer(modifier = Modifier.height(bottomPadding))
        }
    }

    val showResetDialog = remember(state.showResetDialog) { mutableStateOf(state.showResetDialog) }

    StyledConfirmationDialog(
        showDialog = showResetDialog,
        title = stringResource(R.string.reset_app_settings),
        message = stringResource(R.string.reset_app_settings_description),
        confirmText = stringResource(R.string.reset),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            PixelPrefsRepository.getInstance(context).reset()
            viewModel.resetAppSettings {
                Process.killProcess(Process.myPid())
                exitProcess(0)
            }
        },
        onDismiss = viewModel::resetDialogDismissed,
        backdrop = backdrop
    )
}
