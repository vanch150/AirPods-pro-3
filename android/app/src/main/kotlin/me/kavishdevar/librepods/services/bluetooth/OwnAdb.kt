package me.kavishdevar.librepods.services.bluetooth

import android.Manifest
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Log
import java.net.ConnectException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import java.io.IOException
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.GeneralSecurityException
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Starts the helper with the debugging over Wi-Fi of the phone itself. The user allows it once, see [allow]. After a
 * restart of the phone this needs nothing but a Wi-Fi network: Android has no debugging over the air without one.
 */
internal object OwnAdb {
    enum class Answer { ALLOWED, REFUSED, PORT_CLOSED }

    /** "adb tcpip 5555" on a computer opens it. */
    private const val PORT = 5555
    private const val SERVICE = "_adb-tls-connect._tcp"
    private const val WIFI_DEBUGGING = "adb_wifi_enabled"
    private const val KEY_LIFETIME = "adb_allowed_connection_time"
    private const val DONE = "pixelpods-done"
    private const val ONLY_WIFI = "pixelpods-only-wifi"
    private const val TAG = "OwnAdb"
    private val FIND_TIMEOUT = 20.seconds
    private val ANSWER_TIMEOUT = 2.minutes
    private val SETTLE = 1.seconds

    /** Where Android has already asked the user about debugging. Once is enough until the phone connects anew. */
    @Volatile
    private var askedIn: Network? = null

    /** Shows the question of Android whether to allow debugging and remembers the answer. */
    suspend fun allow(context: Context): Answer = withContext(Dispatchers.IO) {
        val connection = try {
            AdbConnection.open(PORT, AdbKey.get(), mayAsk = true)
        } catch (e: AdbRefusedException) {
            Log.w(TAG, "Not allowed", e)
            return@withContext Answer.REFUSED
        } catch (e: ConnectException) {
            Log.w(TAG, "The port is closed", e)
            return@withContext Answer.PORT_CLOSED
        } catch (e: IOException) {
            // The time for the answer is over
            Log.w(TAG, "No answer", e)
            return@withContext Answer.REFUSED
        }
        connection.use {
            val app = context.packageName
            it.shell(
                "pm grant $app ${Manifest.permission.WRITE_SECURE_SETTINGS}; pm grant $app ${Manifest.permission.ACCESS_LOCAL_NETWORK}"
            )
            // Android forgets a key that was not used for a week, and phones run longer without a restart
            try {
                Settings.Global.putLong(context.contentResolver, KEY_LIFETIME, 0L)
            } catch (e: SecurityException) {
                Log.w(TAG, "The key will be forgotten after a week without use", e)
            }
            PixelPrefsRepository.getInstance(context).update { config -> config.copy(ownAdb = true, helperAutoStart = true) }
            it.closePort()
        }
        Answer.ALLOWED
    }

    /** False when it did not work this time. Throws [AdbRefusedException] when the phone no longer knows the key. */
    suspend fun start(context: Context, network: Network): Boolean = withContext(Dispatchers.IO) {
        val settings = context.contentResolver
        try {
            val wasOn = Settings.Global.getInt(settings, WIFI_DEBUGGING, 0) == 1
            val asked = askedIn == network
            if (!wasOn) {
                if (asked) return@withContext false
                Settings.Global.putInt(settings, WIFI_DEBUGGING, 1)
            }
            var onlyWifi = false
            try {
                var timeout = FIND_TIMEOUT
                if (!wasOn) {
                    delay(SETTLE)
                    if (Settings.Global.getInt(settings, WIFI_DEBUGGING, 0) == 0) {
                        // Android does not trust this network yet: it has turned debugging off again and asks the user
                        askedIn = network
                        timeout = ANSWER_TIMEOUT
                    }
                }
                val port = withTimeoutOrNull(timeout) { ports(context).firstOrNull() }
                if (port == null) {
                    Log.w(TAG, "Debugging over Wi-Fi is not there")
                    return@withContext false
                }
                AdbConnection.open(port, AdbKey.get()).use {
                    val printed = it.shell(
                        "${BluetoothPageInstaller.script(context)}sleep 1; pgrep -f '^${BluetoothPageInstaller.WATCHER}' && echo $DONE; " +
                            "[ \"$(settings get global ${Settings.Global.ADB_ENABLED})\" = 1 ] || echo $ONLY_WIFI"
                    )
                    onlyWifi = ONLY_WIFI in printed
                    DONE in printed
                }
            } finally {
                // Without debugging over the cable the helper would end with this one. Only the shell sees whether the
                // cable is allowed: Android 17 tells apps that it is not.
                if ((!wasOn || asked) && !onlyWifi) Settings.Global.putInt(settings, WIFI_DEBUGGING, 0)
            }
        } catch (e: AdbRefusedException) {
            throw e
        } catch (e: IOException) {
            Log.w(TAG, "No connection", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "A permission is missing", e)
            false
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "The key does not work", e)
            false
        }
    }

    /** Null without Wi-Fi. */
    fun wifi(context: Context): Flow<Network?> = callbackFlow {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val networks = mutableSetOf<Network>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                networks += network
                trySend(network)
            }

            override fun onLost(network: Network) {
                networks -= network
                trySend(networks.lastOrNull())
            }
        }
        trySend(null)
        manager.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.conflate().distinctUntilChanged()

    /** The port changes every time, but the phone announces it in its network. */
    private fun ports(context: Context): Flow<Int> = callbackFlow {
        val manager = context.getSystemService(NsdManager::class.java)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) {
                trySend(service)
            }

            override fun onStartDiscoveryFailed(type: String, error: Int) {
                Log.w(TAG, "Unable to look for the port: $error")
                close()
            }

            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }
        manager.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose {
            try {
                manager.stopServiceDiscovery(listener)
            } catch (_: IllegalArgumentException) {
                // It has never started
            }
        }
    }.mapNotNull { resolve(context, it) }

    /** Null for another phone in the same network. */
    @Suppress("DEPRECATION")
    private suspend fun resolve(context: Context, service: NsdServiceInfo): Int? = suspendCancellableCoroutine { waiting ->
        context.getSystemService(NsdManager::class.java).resolveService(service, object : NsdManager.ResolveListener {
            override fun onServiceResolved(resolved: NsdServiceInfo) {
                val addresses = if (Build.VERSION.SDK_INT >= 34) resolved.hostAddresses else listOfNotNull(resolved.host)
                val here = addresses.any(::isThisPhone)
                if (waiting.isActive) waiting.resume(resolved.port.takeIf { here })
            }

            override fun onResolveFailed(service: NsdServiceInfo, error: Int) {
                if (waiting.isActive) waiting.resume(null)
            }
        })
    }

    private fun isThisPhone(address: InetAddress): Boolean = NetworkInterface.getNetworkInterfaces().asSequence()
        .flatMap { it.inetAddresses.asSequence() }
        .any { it.address.contentEquals(address.address) }
}
