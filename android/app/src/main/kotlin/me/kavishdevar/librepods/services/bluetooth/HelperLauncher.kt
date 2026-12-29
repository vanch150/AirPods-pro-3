package me.kavishdevar.librepods.services.bluetooth

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Network
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.kavishdevar.librepods.BuildConfig
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Starts the process of [BluetoothPageInstaller] without a computer, also after a restart of the phone. An app has no
 * right to do that. It borrows it from the app Shizuku or, once the user has allowed it, debugs its own phone, see [OwnAdb].
 */
object HelperLauncher {
    /** What Shizuku says. */
    enum class Access { STOPPED, NOT_ASKED, GRANTED }

    private sealed interface Way {
        data object Shizuku : Way
        data class OwnAdb(val network: Network) : Way
    }

    private data class Task(val way: Way, val airPods: Map<String, Boolean>)

    private const val TAG = "HelperLauncher"
    private const val REQUEST = 1
    private val CONNECT_TIMEOUT = 15.seconds
    private val FIRST_PAUSE = 8.seconds
    private val LONGEST_PAUSE = 10.minutes
    private const val REFUSALS = 3

    private val _access = MutableStateFlow(Access.STOPPED)
    val access: StateFlow<Access> = _access.asStateFlow()

    private val running = Mutex()
    private var onAnswer: ((Boolean) -> Unit)? = null

    init {
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { refresh() }
        Shizuku.addRequestPermissionResultListener { _, result ->
            refresh()
            onAnswer?.invoke(result == PackageManager.PERMISSION_GRANTED)
            onAnswer = null
        }
    }

    fun refresh() {
        _access.value = try {
            when {
                // Started as root, it would be a helper the app does not accept, see HeadTrackerLink
                !Shizuku.pingBinder() || Shizuku.isPreV11() || Shizuku.getUid() != HeadTrackerLink.SHELL_UID -> Access.STOPPED
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> Access.GRANTED
                else -> Access.NOT_ASKED
            }
        } catch (e: Exception) {
            Log.w(TAG, "Shizuku does not answer", e)
            Access.STOPPED
        }
    }

    /** Shizuku shows its own question; when the user has refused for good, it answers no at once. */
    fun ask(answer: (Boolean) -> Unit) {
        onAnswer = answer
        try {
            Shizuku.requestPermission(REQUEST)
        } catch (e: Exception) {
            Log.w(TAG, "Shizuku does not answer", e)
            onAnswer = null
            answer(false)
        }
    }

    /** Never returns: starts the helper whenever it is missing, for example after a restart of the phone. */
    suspend fun keepRunning(context: Context) {
        val config = PixelPrefsRepository.getInstance(context).config
        val way = combine(config, access, OwnAdb.wifi(context)) { config, access, wifi ->
            when {
                !config.helperAutoStart -> null
                access == Access.GRANTED -> Way.Shizuku
                config.ownAdb && wifi != null -> Way.OwnAdb(wifi)
                else -> null
            }
        }
        combine(way, HeadTrackerLink.isReady, airPods()) { way, ready, airPods ->
            // Without paired AirPods there is nothing to help with. A connection is a good moment to try again.
            if (way == null || ready || airPods.isEmpty()) null else Task(way, airPods)
        }.distinctUntilChanged().collectLatest { task ->
            if (task == null) return@collectLatest
            var pause = FIRST_PAUSE
            var refused = 0
            while (true) {
                // A helper that is still there reports by itself within seconds
                delay(pause)
                try {
                    val started = when (task.way) {
                        Way.Shizuku -> startWithShizuku(context)
                        is Way.OwnAdb -> OwnAdb.start(context, task.way.network)
                    }
                    refused = 0
                    Log.i(TAG, "Started the helper with ${task.way}: $started")
                } catch (e: AdbRefusedException) {
                    Log.w(TAG, "The phone does not know this app", e)
                    // The user has taken the permission back in the developer options
                    if (++refused == REFUSALS) PixelPrefsRepository.getInstance(context).update { it.copy(ownAdb = false) }
                }
                pause = (pause * 2).coerceAtMost(LONGEST_PAUSE)
            }
        }
    }

    /** The paired AirPods and whether they are connected. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun airPods(): Flow<Map<String, Boolean>> = AirPodsRuntimeHub.devices
        .map { devices -> devices.values.filterIsInstance<AppleDevice>() }
        .distinctUntilChanged()
        .flatMapLatest { devices ->
            if (devices.isEmpty()) flowOf(emptyMap())
            else combine(devices.map { device ->
                device.connectionState.map { device.macAddress.value to (it == ConnectionState.CONNECTED) }
            }) { it.toMap() }
        }

    /** Ends the helper and gives the page back to the system. */
    fun turnOff(context: Context) {
        PixelPrefsRepository.getInstance(context).update { it.copy(helperAutoStart = false) }
        HeadTrackerLink.turnOff()
    }

    private suspend fun startWithShizuku(context: Context): Boolean = withContext(Dispatchers.IO) {
        running.withLock {
            val args = Shizuku.UserServiceArgs(ComponentName(context, HelperStarter::class.java))
                .daemon(false).processNameSuffix("starter").version(BuildConfig.VERSION_CODE)
            var connection: ServiceConnection? = null
            try {
                val service = withTimeoutOrNull(CONNECT_TIMEOUT) {
                    suspendCancellableCoroutine<IBinder> { waiting ->
                        connection = object : ServiceConnection {
                            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                                if (waiting.isActive) waiting.resume(service)
                            }

                            override fun onServiceDisconnected(name: ComponentName) = Unit
                        }.also { Shizuku.bindUserService(args, it) }
                    }
                } ?: return@withLock false
                transact(service, BluetoothPageInstaller.script(context))
            } catch (e: Exception) {
                Log.w(TAG, "Unable to use Shizuku", e)
                false
            } finally {
                try {
                    connection?.let { Shizuku.unbindUserService(args, it, true) }
                } catch (e: Exception) {
                    Log.w(TAG, "Shizuku is gone", e)
                }
            }
        }
    }

    private fun transact(service: IBinder, script: String): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeString(script)
            service.transact(HelperStarter.RUN, data, reply, 0) && reply.readInt() == 1
        } catch (e: RemoteException) {
            Log.w(TAG, "The starter has ended", e)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
