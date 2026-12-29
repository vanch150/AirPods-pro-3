package me.kavishdevar.librepods.presentation.screens.pixel

import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.presentation.components.material.Button
import androidx.compose.material3.ButtonDefaults
import me.kavishdevar.librepods.presentation.components.material.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.pixel.PanelTileAction
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.presentation.activities.QuickSettingsDialogActivity
import me.kavishdevar.librepods.presentation.components.primitives.StyledList
import me.kavishdevar.librepods.presentation.components.primitives.StyledListItemOrientation
import me.kavishdevar.librepods.presentation.components.primitives.StyledScaffold
import me.kavishdevar.librepods.presentation.components.primitives.StyledSlider
import me.kavishdevar.librepods.presentation.components.primitives.styledListItem
import me.kavishdevar.librepods.presentation.components.primitives.styledToggle
import me.kavishdevar.librepods.presentation.widgets.WidgetUpdater
import me.kavishdevar.librepods.services.AirPodsQSService
import me.kavishdevar.librepods.services.bluetooth.BluetoothPageInstaller
import me.kavishdevar.librepods.services.bluetooth.HeadTrackerLink
import me.kavishdevar.librepods.services.bluetooth.HelperLauncher
import me.kavishdevar.librepods.services.bluetooth.OwnAdb
import me.kavishdevar.librepods.services.qs.AirPodsBatteryTileService
import me.kavishdevar.librepods.services.qs.AirPodsConversationTileService
import me.kavishdevar.librepods.services.qs.AirPodsCycleModeTileService
import me.kavishdevar.librepods.services.qs.AirPodsEarDetectionTileService
import me.kavishdevar.librepods.services.qs.AirPodsFindTileService
import me.kavishdevar.librepods.services.qs.AirPodsHearingProtectionTileService
import me.kavishdevar.librepods.services.qs.AirPodsHeartRateTileService
import me.kavishdevar.librepods.services.qs.AirPodsPresetTileService
import me.kavishdevar.librepods.services.qs.AirPodsSwapModeTileService
import me.kavishdevar.librepods.services.qs.AirPodsTakeoverTileService

private data class TileDescriptor(
    val serviceClass: Class<*>,
    val iconRes: Int,
    val titleRes: Int,
    val descRes: Int
)

@Composable
fun QuickSettingsConfigScreen(
    navigateBack: (() -> Unit)?
) {
    val context = LocalContext.current
    val pixelPrefs = remember { PixelPrefsRepository.getInstance(context) }
    val config by pixelPrefs.config.collectAsState()
    val access by HelperLauncher.access.collectAsState()
    val helperReady by HeadTrackerLink.isReady.collectAsState(initial = false)
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    val tileCatalog = remember {
        listOf(
            TileDescriptor(
                serviceClass = AirPodsQSService::class.java,
                iconRes = R.drawable.ic_qs_anc,
                titleRes = R.string.qs_tile_panel_label,
                descRes = R.string.qs_catalog_panel_desc
            ),
            TileDescriptor(
                serviceClass = AirPodsCycleModeTileService::class.java,
                iconRes = R.drawable.ic_qs_adaptive,
                titleRes = R.string.qs_tile_cycle_label,
                descRes = R.string.qs_catalog_cycle_desc
            ),
            TileDescriptor(
                serviceClass = AirPodsTakeoverTileService::class.java,
                iconRes = R.drawable.ic_qs_takeover,
                titleRes = R.string.qs_tile_takeover_label,
                descRes = R.string.qs_catalog_takeover_desc
            ),
            TileDescriptor(
                serviceClass = AirPodsBatteryTileService::class.java,
                iconRes = R.drawable.ic_airpods,
                titleRes = R.string.qs_tile_battery_label,
                descRes = R.string.qs_catalog_battery_desc
            ),
            TileDescriptor(
                serviceClass = AirPodsConversationTileService::class.java,
                iconRes = R.drawable.ic_qs_conversation,
                titleRes = R.string.qs_tile_conversation_label,
                descRes = R.string.qs_catalog_conversation_desc
            ),
            TileDescriptor(
                serviceClass = AirPodsHearingProtectionTileService::class.java,
                iconRes = R.drawable.ic_qs_hearing_protection,
                titleRes = R.string.qs_tile_hearing_protection_label,
                descRes = R.string.qs_catalog_protection_desc
            ),
            TileDescriptor(
                serviceClass = AirPodsFindTileService::class.java,
                iconRes = R.drawable.ic_qs_find_radar,
                titleRes = R.string.qs_tile_find_label,
                descRes = R.string.qs_catalog_find_desc
            ),
            TileDescriptor(
                serviceClass = AirPodsSwapModeTileService::class.java,
                iconRes = R.drawable.ic_qs_transparency,
                titleRes = R.string.qs_tile_swap_label,
                descRes = R.string.qs_catalog_swap_desc
            ),
            TileDescriptor(
                serviceClass = AirPodsPresetTileService::class.java,
                iconRes = R.drawable.ic_preset_focus,
                titleRes = R.string.qs_tile_preset_label,
                descRes = R.string.qs_catalog_preset_desc
            ),
            TileDescriptor(
                serviceClass = AirPodsEarDetectionTileService::class.java,
                iconRes = R.drawable.ic_w_ear,
                titleRes = R.string.qs_tile_ear_label,
                descRes = R.string.qs_catalog_ear_desc
            ),
            TileDescriptor(
                serviceClass = AirPodsHeartRateTileService::class.java,
                iconRes = R.drawable.ic_w_heart,
                titleRes = R.string.qs_tile_heart_label,
                descRes = R.string.qs_catalog_heart_desc
            )
        )
    }

    StyledScaffold(
        title = stringResource(R.string.qs_settings_title),
        navigateBack = navigateBack
    ) { topPadding, bottomPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(topPadding))

            // Quick Preview button for the MD3 Quick Control Sheet
            Button(
                onClick = {
                    context.startActivity(
                        Intent(context, QuickSettingsDialogActivity::class.java)
                    )
                },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.qs_preview_sheet_button))
            }

            StyledList(
                title = stringResource(R.string.qs_tile_action_title),
                description = stringResource(R.string.qs_tile_hold_hint)
            ) {
                listOf(
                    Triple(PanelTileAction.CYCLE, R.string.qs_tile_action_cycle, R.string.qs_tile_action_cycle_desc),
                    Triple(PanelTileAction.SWAP, R.string.qs_tile_action_swap, R.string.qs_tile_action_swap_desc),
                    Triple(PanelTileAction.PANEL, R.string.qs_tile_action_panel, R.string.qs_tile_action_panel_desc)
                ).forEach { (action, title, description) ->
                    styledListItem(
                        contentText = stringResource(title),
                        supportingText = stringResource(description),
                        orientation = StyledListItemOrientation.Vertical,
                        selected = config.effectivePanelTileAction == action,
                        onClick = { pixelPrefs.update { it.copy(panelTileAction = action) } }
                    )
                }
            }

            StyledList(title = stringResource(R.string.qs_sheet_section)) {
                styledToggle(
                    label = stringResource(R.string.qs_sheet_presets),
                    description = stringResource(R.string.qs_sheet_presets_desc),
                    checked = config.panelPresets,
                    onCheckedChange = { enabled -> pixelPrefs.update { it.copy(panelPresets = enabled) } }
                )
                styledToggle(
                    label = stringResource(R.string.qs_sheet_toggles),
                    description = stringResource(R.string.qs_sheet_toggles_desc),
                    checked = config.panelToggles,
                    onCheckedChange = { enabled -> pixelPrefs.update { it.copy(panelToggles = enabled) } }
                )
            }

            // Behavior & Shade Notification Settings
            StyledList(
                title = stringResource(R.string.qs_behavior_section)
            ) {
                styledToggle(
                    label = stringResource(R.string.qs_show_battery_subtitle),
                    description = stringResource(R.string.qs_show_battery_subtitle_desc),
                    checked = config.qsShowBatteryInSubtitle,
                    onCheckedChange = { enabled ->
                        pixelPrefs.update { it.copy(qsShowBatteryInSubtitle = enabled) }
                    }
                )

                styledToggle(
                    label = stringResource(R.string.qs_shade_notification_toggle),
                    description = stringResource(R.string.qs_shade_notification_desc),
                    checked = config.notificationPanel,
                    onCheckedChange = { enabled -> pixelPrefs.update { it.copy(notificationPanel = enabled) } }
                )

                styledToggle(
                    label = stringResource(R.string.low_battery_alert_toggle),
                    description = stringResource(R.string.low_battery_alert_toggle_desc),
                    checked = config.lowBatteryAlertEnabled,
                    onCheckedChange = { enabled ->
                        pixelPrefs.update { it.copy(lowBatteryAlertEnabled = enabled) }
                    }
                )
            }

            if (config.lowBatteryAlertEnabled) {
                var thresholdSlider by remember(config.lowBatteryThreshold) {
                    mutableFloatStateOf(config.lowBatteryThreshold.toFloat())
                }
                var userEditedThreshold by remember { mutableStateOf(false) }
                LaunchedEffect(thresholdSlider, userEditedThreshold) {
                    if (!userEditedThreshold) return@LaunchedEffect
                    delay(200L)
                    pixelPrefs.update { cfg -> cfg.copy(lowBatteryThreshold = thresholdSlider.roundToInt()) }
                    userEditedThreshold = false
                }
                StyledSlider(
                    label = stringResource(R.string.low_battery_threshold_label),
                    value = thresholdSlider,
                    onValueChange = {
                        thresholdSlider = it
                        userEditedThreshold = true
                    },
                    valueRange = 10f..30f,
                    description = "${thresholdSlider.roundToInt()}%",
                    independent = true
                )
            }

            // 1-Tap Dynamic Tile Catalog (StatusBarManager.requestAddTileService)
            StyledList(
                title = stringResource(R.string.qs_catalog_title),
                description = stringResource(R.string.qs_catalog_subtitle)
            ) {
                tileCatalog.forEach { item ->
                    val label = stringResource(item.titleRes)
                    styledListItem(
                        contentText = label,
                        supportingText = stringResource(item.descRes),
                        orientation = StyledListItemOrientation.Vertical,
                        leadingContent = {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    painter = painterResource(item.iconRes),
                                    contentDescription = label,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        },
                        trailingContent = {
                            FilledTonalButton(
                                onClick = {
                                    requestPinTile(context, item.serviceClass, label, item.iconRes)
                                },
                                shapes = ButtonDefaults.shapes()
                            ) {
                                Text(stringResource(R.string.qs_add_tile_button))
                            }
                        },
                        onClick = {
                            requestPinTile(context, item.serviceClass, label, item.iconRes)
                        }
                    )
                }
            }

            StyledList(
                title = stringResource(R.string.bt_page_title),
                description = stringResource(R.string.bt_page_desc)
            ) {
                val shizuku = access == HelperLauncher.Access.GRANTED
                styledToggle(
                    label = stringResource(R.string.bt_page_auto),
                    description = stringResource(
                        when {
                            !config.helperAutoStart -> R.string.bt_page_auto_desc
                            helperReady -> R.string.bt_page_auto_on
                            shizuku -> R.string.bt_page_auto_starting
                            config.ownAdb -> R.string.bt_page_auto_wifi
                            else -> R.string.bt_page_auto_not_allowed
                        }
                    ),
                    checked = config.helperAutoStart,
                    onCheckedChange = { on ->
                        when {
                            !on -> HelperLauncher.turnOff(context)
                            shizuku || config.ownAdb -> pixelPrefs.update { it.copy(helperAutoStart = true) }
                            access == HelperLauncher.Access.NOT_ASKED -> HelperLauncher.ask { allowed ->
                                if (allowed) pixelPrefs.update { it.copy(helperAutoStart = true) }
                                else Toast.makeText(context, R.string.bt_page_auto_refused, Toast.LENGTH_LONG).show()
                            }
                            else -> Toast.makeText(context, R.string.bt_page_auto_not_allowed, Toast.LENGTH_LONG).show()
                        }
                    }
                )

                styledListItem(
                    contentText = stringResource(R.string.bt_page_allow),
                    supportingText = stringResource(
                        when {
                            asking -> R.string.bt_page_allow_asking
                            config.ownAdb -> R.string.bt_page_allow_done
                            else -> R.string.bt_page_allow_desc
                        }
                    ),
                    orientation = StyledListItemOrientation.Vertical,
                    onClick = {
                        if (!asking) scope.launch {
                            asking = true
                            val text = when (OwnAdb.allow(context.applicationContext)) {
                                OwnAdb.Answer.ALLOWED -> R.string.bt_page_allow_done
                                OwnAdb.Answer.REFUSED -> R.string.bt_page_auto_refused
                                OwnAdb.Answer.PORT_CLOSED -> if (config.ownAdb) R.string.bt_page_allow_done else R.string.bt_page_allow_closed
                            }
                            asking = false
                            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                        }
                    }
                )

                styledListItem(
                    contentText = stringResource(R.string.bt_page_copy),
                    supportingText = stringResource(R.string.bt_page_copy_desc),
                    orientation = StyledListItemOrientation.Vertical,
                    onClick = { copyBluetoothPageCommand(context) }
                )
            }

            Spacer(modifier = Modifier.height(bottomPadding))
        }
    }
}

private fun copyBluetoothPageCommand(context: Context) {
    val copied = try {
        val clip = ClipData.newPlainText("adb", BluetoothPageInstaller.command(context))
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip) != null
    } catch (e: IOException) {
        Log.w("QuickSettingsConfig", "Unable to write the script", e)
        false
    }
    if (!copied) Toast.makeText(context, R.string.bt_page_copy_failed, Toast.LENGTH_SHORT).show()
}

private fun requestPinTile(
    context: Context,
    tileServiceClass: Class<*>,
    label: String,
    iconRes: Int
) {
    try {
        val statusBarManager = context.getSystemService(StatusBarManager::class.java) ?: return
        val component = ComponentName(context, tileServiceClass)
        val icon = Icon.createWithResource(context, iconRes)
        statusBarManager.requestAddTileService(
            component,
            label,
            icon,
            context.mainExecutor
        ) { result ->
            val msgRes = when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> R.string.qs_tile_added_toast
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> R.string.qs_tile_already_added_toast
                else -> null
            }
            if (msgRes != null) {
                Toast.makeText(context, context.getString(msgRes, label), Toast.LENGTH_SHORT).show()
            }
        }
    } catch (e: Exception) {
        Toast.makeText(context, e.localizedMessage ?: context.getString(R.string.generic_error), Toast.LENGTH_SHORT).show()
    }
}
