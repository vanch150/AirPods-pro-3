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

package me.kavishdevar.librepods.services

import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.presentation.activities.QuickSettingsDialogActivity
import me.kavishdevar.librepods.services.qs.ReactiveAirPodsTileService
import me.kavishdevar.librepods.services.qs.launchActivityUnlocking

/**
 * Primary dynamic Quick Settings tile ("Режимы AirPods").
 * Reactively observes AirPods state while visible in the shade and adapts cleanly to 1x1 & 2x1.
 */
class AirPodsQSService : ReactiveAirPodsTileService() {

    override fun onClick() {
        super.onClick()
        val config = PixelPrefsRepository.getInstance(this).config.value
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        val connected = device?.connectionState?.value == ConnectionState.CONNECTED

        if (config.qsPanelTileOpensSheet || !connected) {
            launchQuickControlSheet()
        } else {
            AirPodsRuntimeHub.cycleListeningMode(this, device.macAddress)
        }
    }

    private fun launchQuickControlSheet() {
        val intent = Intent(this, QuickSettingsDialogActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        launchActivityUnlocking(1001, intent)
    }

    override fun updateTile() {
        val config = PixelPrefsRepository.getInstance(this).config.value
        val device = AirPodsRuntimeHub.primaryAppleDevice()

        when (device?.connectionState?.value) {
            ConnectionState.CONNECTED -> {
                val mode = AirPodsRuntimeHub.currentListeningMode(device)
                val modeLabel = if (mode == 1) {
                    getString(R.string.qs_mode_off_tile_label)
                } else {
                    AirPodsRuntimeHub.modeShortLabel(this, mode)
                }
                val batterySummary = if (config.qsShowBatteryInSubtitle) {
                    AirPodsRuntimeHub.formatCompactBattery(this, device.state.value.battery)
                } else ""
                val stateVal = if (mode == 1) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
                val subtitle = batterySummary.ifBlank { device.metadata.value.name.ifBlank { "AirPods" } }
                val iconRes = AirPodsRuntimeHub.modeIconRes(mode)
                commitTileIfChanged("p:$stateVal:$modeLabel:$subtitle:$iconRes") { tile ->
                    tile.state = stateVal
                    tile.label = modeLabel
                    tile.subtitle = subtitle
                    tile.icon = Icon.createWithResource(this, iconRes)
                    tile.contentDescription = "$modeLabel, $subtitle"
                    tile.stateDescription = modeLabel
                }
            }

            ConnectionState.AVAILABLE, ConnectionState.CONNECTING -> {
                val batterySummary = AirPodsRuntimeHub.formatCompactBattery(this, device.state.value.battery)
                val label = device.metadata.value.name.ifBlank { getString(R.string.qs_tile_panel_label) }
                val subtitle = batterySummary.ifBlank { getString(R.string.qs_status_nearby) }
                commitTileIfChanged("p:av:$label:$subtitle") { tile ->
                    tile.state = Tile.STATE_INACTIVE
                    tile.label = label
                    tile.subtitle = subtitle
                    tile.icon = Icon.createWithResource(this, R.drawable.ic_airpods)
                    tile.stateDescription = getString(R.string.qs_status_nearby)
                }
            }

            else -> {
                val label = getString(R.string.qs_tile_panel_label)
                val subtitle = getString(R.string.qs_status_disconnected)
                commitTileIfChanged("p:disc:$label:$subtitle") { tile ->
                    tile.state = Tile.STATE_INACTIVE
                    tile.label = label
                    tile.subtitle = subtitle
                    tile.icon = Icon.createWithResource(this, R.drawable.ic_airpods)
                    tile.stateDescription = subtitle
                }
            }
        }
    }
}
