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

package me.kavishdevar.librepods.presentation.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import me.kavishdevar.librepods.LibrePodsApplication
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.services.LibrePodsService

class NoiseControlWidget : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateAll(context, appWidgetManager, appWidgetIds)
    }

    companion object {
        fun updateAll(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray
        ) {
            if (appWidgetIds.isEmpty()) return
            val widgetConfigs = (context.applicationContext as? LibrePodsApplication)
                ?.widgetConfigRepository?.widgetConfigs?.value.orEmpty()

            for (appWidgetId in appWidgetIds) {
                val configuredMac = widgetConfigs.find { it.appWidgetId == appWidgetId }?.macAddress
                val device = AirPodsRuntimeHub.primaryAppleDevice(configuredMac)
                val isConnected = device?.connectionState?.value == ConnectionState.CONNECTED
                val currentMode = if (isConnected) AirPodsRuntimeHub.currentListeningMode(device) else -1
                val allowOff = if (isConnected) AirPodsRuntimeHub.isOffModeAllowed(device) else true

                val views = RemoteViews(context.packageName, R.layout.listening_mode_widget)

                views.setViewVisibility(
                    R.id.widget_off_button,
                    if (allowOff) View.VISIBLE else View.GONE
                )

                views.setInt(
                    R.id.widget_off_button,
                    "setBackgroundResource",
                    if (currentMode == 1) R.drawable.shape_widget_button_start_checked else R.drawable.shape_widget_button_start
                )
                views.setInt(
                    R.id.widget_transparency_button,
                    "setBackgroundResource",
                    when {
                        !allowOff && currentMode == 3 -> R.drawable.shape_widget_button_start_checked
                        !allowOff -> R.drawable.shape_widget_button_start
                        currentMode == 3 -> R.drawable.shape_widget_button_middle_checked
                        else -> R.drawable.shape_widget_button_middle
                    }
                )
                views.setInt(
                    R.id.widget_adaptive_button,
                    "setBackgroundResource",
                    if (currentMode == 4) R.drawable.shape_widget_button_middle_checked else R.drawable.shape_widget_button_middle
                )
                views.setInt(
                    R.id.widget_anc_button,
                    "setBackgroundResource",
                    if (currentMode == 2) R.drawable.shape_widget_button_end_checked else R.drawable.shape_widget_button_end
                )

                fun modePendingIntent(modeValue: Int, slot: Int): PendingIntent {
                    val intent = Intent(context, LibrePodsService::class.java).apply {
                        action = LibrePodsIntents.ACTION_SET_ANC_MODE
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        putExtra(LibrePodsIntents.Extras.ANC_MODE, modeValue)
                    }
                    return PendingIntent.getForegroundService(
                        context,
                        appWidgetId * 10 + slot,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                }

                views.setOnClickPendingIntent(R.id.widget_off_button, modePendingIntent(1, 1))
                views.setOnClickPendingIntent(R.id.widget_transparency_button, modePendingIntent(3, 2))
                views.setOnClickPendingIntent(R.id.widget_adaptive_button, modePendingIntent(4, 3))
                views.setOnClickPendingIntent(R.id.widget_anc_button, modePendingIntent(2, 4))

                appWidgetManager.updateAppWidget(appWidgetId, views)
            }
        }
    }
}
