package me.kavishdevar.librepods.pixel

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

@SuppressLint("MissingPermission")
object AirPodsLocation {
    private const val TAG = "AirPodsLocation"
    const val FRESH_MS = 180_000L

    private fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun hasPermission(context: Context): Boolean =
        granted(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
            granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun enabledProviders(context: Context, lm: LocationManager): List<String> = listOfNotNull(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) LocationManager.FUSED_PROVIDER else null,
        if (granted(context, Manifest.permission.ACCESS_FINE_LOCATION)) LocationManager.GPS_PROVIDER else null,
        LocationManager.NETWORK_PROVIDER
    ).filter {
        try { lm.isProviderEnabled(it) } catch (_: Exception) { false }
    }

    /**
     * A fix from the last few minutes, otherwise a new one, otherwise the old one.
     * Callers must keep [Location.getTime]: the result can be old and must not be shown as "now".
     */
    suspend fun bestAvailable(
        context: Context,
        preferCurrent: Boolean = false,
        timeoutMs: Long = 10_000L
    ): Location? {
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = enabledProviders(context, lm)
        val last = providers.mapNotNull {
            try { lm.getLastKnownLocation(it) } catch (_: Exception) { null }
        }.maxByOrNull { it.time }

        if (!preferCurrent && last != null && System.currentTimeMillis() - last.time <= FRESH_MS) return last

        val current = providers.firstOrNull()?.let { currentLocation(context, lm, it, timeoutMs) }
        return current ?: last
    }

    /** The street and the town in the language of the phone, null when the phone does not know or is offline. */
    suspend fun address(context: Context, latitude: Double, longitude: Double): String? {
        if (!Geocoder.isPresent()) return null
        val found = withTimeoutOrNull<Address?>(8_000L) {
            suspendCancellableCoroutine { cont ->
                Geocoder(context).getFromLocation(latitude, longitude, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        if (cont.isActive) cont.resume(addresses.firstOrNull())
                    }

                    override fun onError(errorMessage: String?) {
                        if (cont.isActive) cont.resume(null)
                    }
                })
            }
        } ?: return null
        val street = listOfNotNull(found.thoroughfare, found.subThoroughfare).joinToString(" ").ifBlank { null }
        return listOfNotNull(street, found.locality ?: found.subAdminArea).joinToString(", ").ifBlank { found.getAddressLine(0) }
    }

    private suspend fun currentLocation(
        context: Context,
        lm: LocationManager,
        provider: String,
        timeoutMs: Long
    ): Location? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            try {
                lm.getCurrentLocation(provider, signal, context.mainExecutor) { location ->
                    if (cont.isActive) cont.resume(location)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to request current location: ${e.message}")
                if (cont.isActive) cont.resume(null)
            }
        }
    }
}
