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
import android.os.BatteryManager
import android.view.View
import android.widget.RemoteViews
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatteryStatus
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.presentation.activities.QuickSettingsDialogActivity

class BatteryWidget : AppWidgetProvider() {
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
            val widgetMobileBatteryEnabled = context.getSharedPreferences(
                "settings",
                Context.MODE_PRIVATE
            ).getBoolean("show_phone_battery_in_widget", false)

            val device = AirPodsRuntimeHub.primaryAppleDevice()
            val batteries = device?.state?.value?.battery.orEmpty()
                .filter { it.level in 1..100 && it.status != BatteryStatus.DISCONNECTED }

            val leftBattery = batteries.find { it.component == BatteryComponent.LEFT }
            val rightBattery = batteries.find { it.component == BatteryComponent.RIGHT }
            val caseBattery = batteries.find { it.component == BatteryComponent.CASE }

            val openSheetIntent = PendingIntent.getActivity(
                context,
                2001,
                Intent(context, QuickSettingsDialogActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val views = RemoteViews(context.packageName, R.layout.battery_widget).apply {
                setOnClickPendingIntent(R.id.battery_widget, openSheetIntent)

                setTextViewText(R.id.left_battery_widget, leftBattery?.takeIf { it.level > 0 }?.let { "${it.level}%" } ?: "—")
                setProgressBar(R.id.left_battery_progress, 100, leftBattery?.level?.coerceIn(0, 100) ?: 0, false)
                setViewVisibility(
                    R.id.left_charging_icon,
                    if (leftBattery?.status == BatteryStatus.CHARGING || leftBattery?.status == BatteryStatus.OPTIMIZED_CHARGING) View.VISIBLE else View.GONE
                )

                setTextViewText(R.id.right_battery_widget, rightBattery?.takeIf { it.level > 0 }?.let { "${it.level}%" } ?: "—")
                setProgressBar(R.id.right_battery_progress, 100, rightBattery?.level?.coerceIn(0, 100) ?: 0, false)
                setViewVisibility(
                    R.id.right_charging_icon,
                    if (rightBattery?.status == BatteryStatus.CHARGING || rightBattery?.status == BatteryStatus.OPTIMIZED_CHARGING) View.VISIBLE else View.GONE
                )

                setTextViewText(R.id.case_battery_widget, caseBattery?.takeIf { it.level > 0 }?.let { "${it.level}%" } ?: "—")
                setProgressBar(R.id.case_battery_progress, 100, caseBattery?.level?.coerceIn(0, 100) ?: 0, false)
                setViewVisibility(
                    R.id.case_charging_icon,
                    if (caseBattery?.status == BatteryStatus.CHARGING || caseBattery?.status == BatteryStatus.OPTIMIZED_CHARGING) View.VISIBLE else View.GONE
                )

                setViewVisibility(
                    R.id.phone_battery_widget_container,
                    if (widgetMobileBatteryEnabled) View.VISIBLE else View.GONE
                )
                if (widgetMobileBatteryEnabled) {
                    val batteryManager = context.getSystemService(BatteryManager::class.java)
                    val batteryLevel = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
                    val charging = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS) == BatteryManager.BATTERY_STATUS_CHARGING
                    setTextViewText(R.id.phone_battery_widget, "$batteryLevel%")
                    setViewVisibility(R.id.phone_charging_icon, if (charging) View.VISIBLE else View.GONE)
                    setProgressBar(R.id.phone_battery_progress, 100, batteryLevel, false)
                }
            }

            appWidgetManager.updateAppWidget(appWidgetIds, views)
        }
    }
}
