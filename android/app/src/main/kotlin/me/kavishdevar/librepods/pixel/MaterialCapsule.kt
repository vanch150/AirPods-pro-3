package me.kavishdevar.librepods.pixel

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatteryStatus

/**
 * Shows the AirPods event in the third-party "Material Capsule" app (com.pryshedko.mtisland).
 *
 * The capsule listens for one broadcast with one integer, the battery percentage. The capsule's own
 * AirPods switch has to be on; the broadcast is silently ignored otherwise.
 */
object MaterialCapsule {
    const val PACKAGE = "com.pryshedko.mtisland"
    const val ACTION = "com.pryshedko.mtisland.materialpods"
    const val EXTRA_BATTERY = "materialpods.battery"

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getApplicationInfo(PACKAGE, 0).enabled
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * Lowest level of the two buds reported since [sinceMs], null while neither has reported one.
     * Prefers connected buds over stale cached levels from buds marked [BatteryStatus.DISCONNECTED].
     */
    fun budsBattery(batteries: Collection<Battery>, sinceMs: Long = 0L): Int? {
        val candidates = batteries
            .filter { it.timestamp >= sinceMs }
            .filter { it.component == BatteryComponent.LEFT || it.component == BatteryComponent.RIGHT }
            .filter { it.level in 1..100 }
        val active = candidates.filter { it.status != BatteryStatus.DISCONNECTED }
        return (if (active.isNotEmpty()) active else candidates)
            .minOfOrNull { it.level }
    }

    fun show(context: Context, batteryLevel: Int) {
        context.sendBroadcast(
            Intent(ACTION)
                .setPackage(PACKAGE)
                .putExtra(EXTRA_BATTERY, batteryLevel)
        )
    }
}
