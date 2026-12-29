package me.kavishdevar.librepods.pixel

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.Location
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.ComponentStatus
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.core.devices.DeviceComponentState
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.presentation.activities.MainActivity
import me.kavishdevar.librepods.services.LibrePodsService

/**
 * Reminds about AirPods that were left lying somewhere, and tells when missing ones are near again.
 * All of it happens on the phone: it knows only where it was itself when the connection ended.
 */
class LostAirPods(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = PixelPrefsRepository.getInstance(context)
    private val watches = ConcurrentHashMap<MacAddress, Job>()

    /** The connection of [device] has just ended. */
    fun onLost(device: AppleDevice) {
        watches.remove(device.macAddress)?.cancel()
        if (!prefs.config.value.leftBehindAlert || !AirPodsLocation.hasPermission(context)) return
        if (wereInCase(device.state.value.componentState)) return
        watches[device.macAddress] = scope.launch {
            var awake: PowerManager.WakeLock? = null
            val place = AirPodsLocation.bestAvailable(context) ?: return@launch
            if (prefs.config.value.quietPlaces.any { it.isNear(place.latitude, place.longitude) }) return@launch
            try {
                for (pause in CHECKS_MIN) {
                    awake?.let { if (it.isHeld) it.release() }
                    awake = wakeAfter(pause.minutes)
                    if (!AirPodsRuntimeHub.isBluetoothOn(context) || device.connectionState.value == ConnectionState.CONNECTED) return@launch
                    if (seenJustNow(device.macAddress)) continue
                    val here = AirPodsLocation.bestAvailable(context, preferCurrent = true) ?: continue
                    if (System.currentTimeMillis() - here.time > AirPodsLocation.FRESH_MS) continue
                    if (isLeftBehind(here.distanceTo(place), here.accuracy, place.accuracy)) {
                        remind(device, place)
                        return@launch
                    }
                }
            } finally {
                awake?.let { if (it.isHeld) it.release() }
            }
        }
    }

    /** A plain delay stands still while the phone sleeps in a pocket. The lock returned keeps it awake for one look. */
    private suspend fun wakeAfter(pause: Duration): PowerManager.WakeLock = suspendCancellableCoroutine { waiting ->
        val alarms = context.getSystemService(AlarmManager::class.java)
        val lock = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pixelpods:left-behind")
        val listener = AlarmManager.OnAlarmListener {
            lock.acquire(LOOK_MS)
            waiting.resume(lock) { _, unused, _ -> unused.release() }
        }
        alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + pause.inWholeMilliseconds, TAG, listener, null)
        waiting.invokeOnCancellation { alarms.cancel(listener) }
    }

    /** [mac] is connected or was heard over Bluetooth. */
    fun onNear(mac: MacAddress) {
        if (!prefs.config.value.foundAlert) return
        prefs.update { it.copy(foundAlert = false) }
        Log.i(TAG, "Missing AirPods are near again")
        val name = nameOf(mac)
        notify(
            FOUND_ID,
            builder(context.getString(R.string.found_title, name), context.getString(R.string.found_text))
        )
    }

    fun onConnected(mac: MacAddress) {
        watches.remove(mac)?.cancel()
        context.getSystemService(NotificationManager::class.java)?.cancel(LEFT_ID)
        onNear(mac)
    }

    fun forget(mac: MacAddress) {
        watches.remove(mac)?.cancel()
    }

    private fun seenJustNow(mac: MacAddress): Boolean = AirPodsRuntimeHub.bleSightings.value[mac]
        ?.let { SystemClock.elapsedRealtime() - it.lastSeenElapsedMs < NEAR_MS } == true

    private suspend fun remind(device: AppleDevice, place: Location) {
        Log.i(TAG, "The phone went away from the AirPods")
        val address = AirPodsLocation.address(context, place.latitude, place.longitude)
        val text = if (address != null) context.getString(R.string.left_behind_text, address) else context.getString(R.string.left_behind_text_unknown)
        val route = PendingIntent.getActivity(
            context, LEFT_ID, routeIntent(place.latitude, place.longitude), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val quiet = PendingIntent.getForegroundService(
            context, LEFT_ID,
            Intent(context, LibrePodsService::class.java).setAction(LibrePodsIntents.ACTION_QUIET_PLACE)
                .putExtra(LibrePodsIntents.Extras.LATITUDE, place.latitude).putExtra(LibrePodsIntents.Extras.LONGITUDE, place.longitude),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        notify(
            LEFT_ID,
            builder(context.getString(R.string.left_behind_title, nameOf(device.macAddress)), text)
                .addAction(R.drawable.ic_find_route, context.getString(R.string.find_route), route)
                .addAction(R.drawable.ic_airpods, context.getString(R.string.left_behind_not_here), quiet)
        )
    }

    /** The user does not want to be reminded at this place, at home for example. */
    fun keepQuietAt(latitude: Double, longitude: Double) {
        prefs.update { it.copy(quietPlaces = it.quietPlaces + QuietPlace(latitude, longitude)) }
        context.getSystemService(NotificationManager::class.java)?.cancel(LEFT_ID)
    }

    private fun nameOf(mac: MacAddress): String =
        (AirPodsRuntimeHub.devices.value[mac] as? AppleDevice)?.metadata?.value?.name?.ifBlank { null } ?: context.getString(R.string.find_unknown_airpods)

    private fun builder(title: String, text: String) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_airpods)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .setContentIntent(
            PendingIntent.getActivity(
                context, FOUND_ID,
                Intent(context, MainActivity::class.java).putExtra(LibrePodsIntents.Extras.OPEN_ROUTE, LibrePodsIntents.Routes.FIND_AIRPODS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )

    private fun notify(id: Int, builder: NotificationCompat.Builder) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.find_airpods), NotificationManager.IMPORTANCE_HIGH)
        )
        manager.notify(id, builder.build())
    }

    companion object {
        private const val TAG = "LostAirPods"
        private const val CHANNEL = "find_airpods"
        private const val LEFT_ID = 7101
        private const val FOUND_ID = 7102
        private const val NEAR_MS = 60_000L
        private const val LOOK_MS = 30_000L

        /** Pauses between the looks, an hour altogether. Frequent at first: that is when one walks away. */
        private val CHECKS_MIN = listOf(2, 2, 3, 3, 5, 5, 10, 15, 15)

        /** Closer than this it may be the next room, or an error of the positions. */
        private const val AWAY_M = 120f

        fun isLeftBehind(distance: Float, accuracyHere: Float, accuracyThere: Float): Boolean =
            distance > maxOf(AWAY_M, accuracyHere + accuracyThere)

        /** In the case they are most likely in a pocket, and the phone cannot hear a closed case. */
        fun wereInCase(buds: Collection<DeviceComponentState>): Boolean =
            buds.isNotEmpty() && buds.all { it.status == ComponentStatus.IN_CASE }

        fun routeIntent(latitude: Double, longitude: Double): Intent =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&travelmode=walking&destination=$latitude,$longitude"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
