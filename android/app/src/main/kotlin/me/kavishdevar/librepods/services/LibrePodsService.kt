package me.kavishdevar.librepods.services

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.appwidget.AppWidgetManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.ParcelUuid
import android.os.Process
import android.os.SystemClock
import android.os.ext.SdkExtensions
import android.provider.Settings
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.kavishdevar.librepods.LibrePodsApplication
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.audio.EldDecoder
import me.kavishdevar.librepods.audio.WavWriter
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.bluetooth.aacp.types.AppleEvent
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.bluetooth.aacp.types.MagicKeyType
import me.kavishdevar.librepods.core.bluetooth.ble.BLEManager
import me.kavishdevar.librepods.core.data.StemAction
import me.kavishdevar.librepods.core.data.StemPressBud
import me.kavishdevar.librepods.core.data.StemPressType
import me.kavishdevar.librepods.core.data.apple.AccessoryState
import me.kavishdevar.librepods.core.data.apple.BuddyState
import me.kavishdevar.librepods.core.data.heartrate.HeartRateSample
import me.kavishdevar.librepods.core.data.recording.Recording
import me.kavishdevar.librepods.core.devices.AirPodsSpecs
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.AppleSettings
import me.kavishdevar.librepods.core.devices.AppleState
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatterySource
import me.kavishdevar.librepods.core.devices.BatteryStatus
import me.kavishdevar.librepods.core.devices.ComponentStatus
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.core.devices.Device
import me.kavishdevar.librepods.core.devices.DeviceComponent
import me.kavishdevar.librepods.core.devices.DeviceComponentState
import me.kavishdevar.librepods.core.devices.format
import me.kavishdevar.librepods.core.devices.hasSameState
import me.kavishdevar.librepods.core.utils.redactMac
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.database.app.AppSettingsEntity
import me.kavishdevar.librepods.pixel.AirPodsLocation
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.ListeningPreset
import me.kavishdevar.librepods.pixel.MaterialCapsule
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.pixel.SavedAirPodsLocation
import me.kavishdevar.librepods.presentation.activities.MainActivity
import me.kavishdevar.librepods.presentation.activities.QuickSettingsDialogActivity
import me.kavishdevar.librepods.presentation.overlays.IslandType
import me.kavishdevar.librepods.presentation.overlays.IslandWindow
import me.kavishdevar.librepods.presentation.overlays.ProximityCardWindow
import me.kavishdevar.librepods.presentation.widgets.BatteryWidget
import me.kavishdevar.librepods.presentation.widgets.NoiseControlWidget
import me.kavishdevar.librepods.utils.MediaController
import me.kavishdevar.librepods.utils.calculateLevel
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.collections.getOrNull
import kotlin.time.Duration
import kotlin.time.toJavaInstant

private const val TAG = "LibrePodsService"
private const val HRM_ALERT_NOTIFICATION_ID = 999
private const val CAPSULE_COOLDOWN_MS = 15_000L
private val AACP_RETRY_DELAYS_MS = listOf(1_000L, 2_000L, 5_000L, 15_000L)

@SuppressLint("MissingPermission")
class LibrePodsService: Service() {
    inner class LocalBinder : Binder() {
        fun getService(): LibrePodsService = this@LibrePodsService
    }

    private val binder = LocalBinder()

    private val _devices = MutableStateFlow<Map<MacAddress, Device<*, *, *>>>(emptyMap())
    val devices = _devices.asStateFlow()

    private val serviceCoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    val irkMap = ConcurrentHashMap<MacAddress, ByteArray>()
    val encKeyMap = ConcurrentHashMap<MacAddress, ByteArray>()

    @Volatile
    private var eldDecoder: EldDecoder? = null

    private val wavWriters = ConcurrentHashMap<Recording, WavWriter>()
    private val pendingUuidMacs = ConcurrentHashMap.newKeySet<MacAddress>()
    private var telephonyCallbackRegistered = false
    private var receiversRegistered = false
    private var lastPhoneBatteryLevel = -1
    private var lastPhoneCharging = false

    private fun getOrCreateEldDecoder(): EldDecoder {
        return eldDecoder ?: synchronized(this) {
            eldDecoder ?: EldDecoder().also { eldDecoder = it }
        }
    }

    // Decoding, writing and closing must never overlap: the native decoder and the file die on close
    private val recordingLock = Any()

    private fun closeEldDecoderIfIdle() {
        if (wavWriters.isEmpty()) {
            synchronized(this) {
                try { eldDecoder?.close() } catch (_: Exception) {}
                eldDecoder = null
            }
        }
    }

    private val appleRepository by lazy {
        (application as LibrePodsApplication).appleRepository
    }

    private val appDataRepository by lazy {
        (application as LibrePodsApplication).appDataRepository
    }

    private val widgetConfigRepository by lazy {
        (application as LibrePodsApplication).widgetConfigRepository
    }

    private val heartRateRepository by lazy {
        (application as LibrePodsApplication).heartRateRepository
    }

    private val pixelPrefsRepository by lazy {
        PixelPrefsRepository.getInstance(this)
    }

    private val lowBatteryNotifiedMacs = ConcurrentHashMap.newKeySet<MacAddress>()
    @Volatile
    private var automationSavedMode: Int? = null
    @Volatile
    private var automationActivePackage: String? = null

    private val bleManager by lazy {
        val appSettings = appDataRepository.settings.value
        BLEManager(
            context = this,
            scope = serviceCoroutineScope,

            scanMode = appSettings.bleScanMode,
            reportDelay = appSettings.bleReportDelay,

            getDevices = { devices.value },

            irkMap = irkMap,
            encKeyMap = encKeyMap
        )
    }

    fun setRadarBoost(enabled: Boolean) {
        bleManager.setRadarBoost(enabled)
    }

    @Suppress("unused")
    private val recordingRepository by lazy {
        (application as LibrePodsApplication).recordingRepository
    }

    private val healthConnectClient by lazy {
        (application as LibrePodsApplication).healthConnectClient
    }

    private val islandWindow: IslandWindow by lazy {
        (application as LibrePodsApplication).islandWindow
    }

    private val proximityCardWindow: ProximityCardWindow by lazy {
        (application as LibrePodsApplication).proximityCardWindow
    }

    @Suppress("unused")
    private fun observeCameraState() {
        CoroutineScope(Dispatchers.IO).launch {
            LibrePodsAccessibilityService.isCameraOpen.collect { isCamera ->
                if (isCamera) {
                    Log.d(TAG, "Camera is open")
                } else {
                    Log.d(TAG, "Camera is closed")
                }
            }
        }
    }

    @Volatile
    private var isCallRinging = false

    private val lastCapsuleShownAt = AtomicLong(0L)

    private val aclConnectedMacs = ConcurrentHashMap.newKeySet<MacAddress>()
    private val reconnectAttempts = ConcurrentHashMap<MacAddress, Int>()
    private val reconnectJobs = ConcurrentHashMap<MacAddress, Job>()

    // The device whose AACP session is up and initialized; app automations wait for it
    private val automationReadyDevice = MutableStateFlow<MacAddress?>(null)

    private val callGesturesLock = Any()

    private val telephonyCallback = object: TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            if (state == TelephonyManager.CALL_STATE_RINGING) {
                isCallRinging = true
                serviceCoroutineScope.launch { attemptConnect("phone") }
                _devices.value.values.filterIsInstance<AppleDevice>().any { startCallGestures(it) }
            } else {
                isCallRinging = false
                _devices.value.values.filterIsInstance<AppleDevice>().forEach { stopCallGestures(it) }
            }
        }
    }

    /** Also called when the AirPods connect or are put in while the phone is already ringing. */
    private fun startCallGestures(device: AppleDevice): Boolean {
        val ready = isCallRinging &&
            device.settings.value.headGesturesEnabled &&
            device.connectionState.value == ConnectionState.CONNECTED &&
            device.state.value.componentState.any { it.status == ComponentStatus.IN_EAR }
        if (!ready) return false
        synchronized(callGesturesLock) {
            if (device.callGesturesActive) return true
            device.callGesturesActive = true
        }

        serviceCoroutineScope.launch {
            device.stopHeadGestureDetection() // a running test on the head tracking screen
            device.detectHeadGestures { accept ->
                if (!isCallRinging) return@detectHeadGestures
                try {
                    val telecomManager = getSystemService(TelecomManager::class.java)

                    @Suppress("DEPRECATION")
                    if (accept) {
                        telecomManager?.acceptRingingCall(VideoProfile.STATE_AUDIO_ONLY)
                    } else {
                        telecomManager?.endCall()
                    }
                    android.os.Handler(mainLooper).post {
                        Toast.makeText(
                            this@LibrePodsService,
                            getString(if (accept) R.string.call_accepted else R.string.call_rejected),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    isCallRinging = false
                    stopCallGestures(device)
                } catch (e: Exception) {
                    Log.e(TAG, "Error handling call gesture", e)
                }
            }
            // The call may have ended while tracking was being started
            if (!isCallRinging) stopCallGestures(device)
        }
        return true
    }

    private fun stopCallGestures(device: AppleDevice) {
        synchronized(callGesturesLock) {
            if (!device.callGesturesActive) return
            device.callGesturesActive = false
        }
        serviceCoroutineScope.launch { device.stopHeadTracking() }
    }

    private fun attemptConnect(trigger: String) {
        val candidates = bleManager.getCandidateDevicesForProxConnect()
        if (candidates.isEmpty()) {
            Log.d(TAG, "No valid BLE candidates found for $trigger takeover")
            return
        }

        for ((device, accessoryState) in candidates) {
            val settings = device.settings.value

            val shouldConnect = when (trigger) {
                "phone" -> when (accessoryState) {
                    AccessoryState.Disconnected -> settings.connectOnPhoneWhenAccessoryDisconnected
                    AccessoryState.Idle -> settings.connectOnPhoneWhenAccessoryIdle
                    AccessoryState.Music -> settings.connectOnPhoneWhenAccessoryMusic
                    else -> false
                }
                "media" -> when (accessoryState) {
                    AccessoryState.Disconnected -> settings.connectOnMediaWhenAccessoryDisconnected
                    AccessoryState.Idle -> settings.connectOnMediaWhenAccessoryIdle
                    AccessoryState.Music -> settings.connectOnMediaWhenAccessoryMusic
                    else -> false
                } else -> false
            }

            if (shouldConnect) {
                Log.i(
                    TAG,
                    "Connecting to ${device.macAddress.toRedactedString()} (state state: $accessoryState) for $trigger"
                )
                device.connect()
                break
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        // Enter foreground immediately before any device/BLE work to avoid FGS timeout on Android 14-17
        if (startForegroundNotification()) ensureInitialized()
    }

    private var initialized = false

    /** Runs once the service is in the foreground; that can be later than onCreate if permissions were missing. */
    private fun ensureInitialized() {
        if (initialized) return
        initialized = true

        // Initialize MediaController before loading devices so ear/state observers never hit lateinit crash
        MediaController.initialize(
            audioManager = getSystemService(AudioManager::class.java),
            sharedPreferences = getSharedPreferences("settings", MODE_PRIVATE),
            localMac = null,
            musicPlayed = {
                serviceCoroutineScope.launch { attemptConnect("media") }
            }
        )

        observeAppSettings()
        observePixelConfig()
        observeForegroundAppAutomations()

        registerBluetoothReceivers()

        loadDevices()

        bleManager.start()

        AirPodsRuntimeHub.attachService(
            service = this,
            devicesFlow = devices,
            sightingsFlow = bleManager.sightings,
            genericSightingsFlow = bleManager.genericSightings
        )

        registerTelephonyCallbackIfPermitted()

        AirPodsRuntimeHub.requestAllTilesUpdate(this)
    }

    private fun registerTelephonyCallbackIfPermitted() {
        if (telephonyCallbackRegistered) return
        if (
            checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED
        ) {
            try {
                val telephonyManager = getSystemService(TelephonyManager::class.java)
                telephonyManager?.registerTelephonyCallback(mainExecutor, telephonyCallback)
                telephonyCallbackRegistered = telephonyManager != null
            } catch (e: Exception) {
                Log.w(TAG, "Unable to register telephony callback: ${e.message}")
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isForegroundActive && !startForegroundNotification()) return START_NOT_STICKY
        ensureInitialized()
        // The app re-sends a start on every resume: pick up whatever was permitted meanwhile (all no-ops otherwise)
        registerTelephonyCallbackIfPermitted()
        loadDevices()
        bleManager.start()

        if (intent != null) {
            val macExtra = intent.getStringExtra(LibrePodsIntents.Extras.MAC_ADDRESS)?.let {
                runCatching { MacAddress(it) }.getOrNull()
            }
            when (intent.action) {
                LibrePodsIntents.ACTION_CONNECT,
                LibrePodsIntents.ACTION_TAKEOVER -> {
                    val device = macExtra?.let { devices.value[it] }
                        ?: AirPodsRuntimeHub.primaryAppleDevice()
                        ?: devices.value.values.filterIsInstance<AppleDevice>().firstOrNull()
                    if (device != null) {
                        serviceCoroutineScope.launch {
                            device.connect()
                            device.enableAudio()
                            device.connectA2dp()
                            AirPodsRuntimeHub.requestAllTilesUpdate(this@LibrePodsService)
                        }
                    }
                }
                LibrePodsIntents.ACTION_SET_ANC_MODE -> {
                    val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
                    val ancMode = intent.getIntExtra(LibrePodsIntents.Extras.ANC_MODE, -1)
                    val device =
                        widgetConfigRepository.widgetConfigs.value.find { it.appWidgetId == appWidgetId }
                            ?.let { config -> devices.value[config.macAddress] }
                            ?: macExtra?.let { devices.value[it] }
                            ?: devices.value.values.firstOrNull { it.connectionState.value == ConnectionState.CONNECTED }

                    if (ancMode != -1) {
                        // Applied right away or as soon as the session is ready
                        AirPodsRuntimeHub.setListeningMode(
                            context = this,
                            modeValue = ancMode,
                            mac = device?.macAddress ?: macExtra,
                            fromService = true
                        )
                    } else {
                        Log.w(TAG, "Missing ANC mode in intent")
                    }
                }
                LibrePodsIntents.ACTION_CYCLE_ANC_MODE -> {
                    AirPodsRuntimeHub.cycleListeningMode(this, macExtra, fromService = true)
                }
                LibrePodsIntents.ACTION_TOGGLE_CONVERSATION_AWARENESS -> {
                    AirPodsRuntimeHub.toggleConversationAwareness(this, macExtra, fromService = true)
                }
                LibrePodsIntents.ACTION_TOGGLE_HEARING_PROTECTION -> {
                    AirPodsRuntimeHub.toggleHearingProtection(this, macExtra, fromService = true)
                }
                LibrePodsIntents.ACTION_APPLY_PRESET -> {
                    val presetId = intent.getStringExtra(LibrePodsIntents.Extras.PRESET_ID)
                    val preset = ListeningPreset.entries.find { it.id == presetId }
                    if (preset != null) {
                        AirPodsRuntimeHub.applyPreset(this, preset, macExtra, fromService = true)
                    }
                }
                LibrePodsIntents.ACTION_UPDATE_WIDGETS -> {
                    updateWidgets()
                    AirPodsRuntimeHub.requestAllTilesUpdate(this)
                }
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        AirPodsRuntimeHub.detachService(this)
        if (telephonyCallbackRegistered) {
            try {
                getSystemService(TelephonyManager::class.java)?.unregisterTelephonyCallback(telephonyCallback)
            } catch (_: Exception) {}
            telephonyCallbackRegistered = false
        }
        unregisterBluetoothReceivers()
        bleManager.stop()
        _devices.value.values.forEach { device ->
            try { device.disconnect() } catch (_: Exception) {}
        }
        synchronized(recordingLock) {
            wavWriters.values.forEach { writer ->
                try { writer.close() } catch (_: Exception) {}
            }
            wavWriters.clear()
            closeEldDecoderIfIdle()
        }
        serviceCoroutineScope.cancel("Service stopped")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun onDeviceConnected(bluetoothDevice: BluetoothDevice) {
        val mac = MacAddress(bluetoothDevice.address)
        reconnectAttempts.remove(mac)
        // Before the early return below: our own nearby auto-connect may already be in progress
        announceConnectionInCapsule(mac)
        val existing = devices.value[mac]
        if (existing?.connectionState?.value == ConnectionState.CONNECTED ||
            existing?.connectionState?.value == ConnectionState.CONNECTING
        ) {
            Log.d(TAG, "Device already connected/connecting: ${mac.toRedactedString()}")
            return
        }

        val createdNow = existing == null
        val device = existing ?: createDevice(bluetoothDevice, connectIfReady = true, forceConnect = true)

        if (device == null) {
            Log.d(TAG, "Unsupported device connected: ${mac.toRedactedString()}")
            return
        }

        ensureDeviceNotificationChannel(device)
        if (createdNow) {
            _devices.update { it + (device.macAddress to device) }
            // createDevice(connectIfReady = true) sequentially loads DB, attaches observers, then connects
            return
        }

        serviceCoroutineScope.launch {
            if (device is AppleDevice) {
                appleRepository.load(device.macAddress)?.let { entity ->
                    device.loadInitialState(
                        state = AppleState().copy(
                            capabilities = entity.cache.capabilities,
                            magicKeys = entity.cache.magicKeys,
                            controlStates = entity.cache.controlStates,
                        ),
                        settings = entity.settings,
                        metadata = entity.metadata
                    )
                }
            }
            val connected = device.connect()
            Log.i(
                TAG,
                "Device connect result=$connected for ${device.macAddress.toRedactedString()} (${device.javaClass.simpleName})"
            )
        }
    }

    private fun onDeviceDisconnected(mac: MacAddress) {
        Log.i(TAG, "Device disconnected: ${mac.toRedactedString()}")
        reconnectJobs.remove(mac)?.cancel()
        reconnectAttempts.remove(mac)
        lastCapsuleShownAt.set(0L)
        automationActivePackage = null
        automationSavedMode = null
        val device = devices.value[mac] ?: return
        if (device is AppleDevice) {
            captureLastKnownLocationIfEnabled(device)
        }
        device.disconnect()
        updateDeviceNotification(device = device)
        updateWidgets()
        AirPodsRuntimeHub.requestAllTilesUpdate(this)
    }

    private fun onDeviceUnpaired(mac: MacAddress) {
        if (!devices.value.containsKey(mac)) return
        Log.i(TAG, "Device unpaired: ${mac.toRedactedString()}")
        onDeviceDisconnected(mac)
        irkMap.remove(mac)
        encKeyMap.remove(mac)
        bleManager.updateIrkMap(irkMap)
        bleManager.updateEncKeyMap(encKeyMap)
        lowBatteryNotifiedMacs.remove(mac)
        _devices.update { it - mac }
        updateWidgets()
    }

    /**
     * The AACP socket can drop, or fail to open, while Bluetooth itself stays connected and no
     * broadcast will ever follow. Retry a few times; the counter resets after a stable session.
     */
    private fun scheduleAacpReconnect(device: AppleDevice) {
        val mac = device.macAddress
        fun shouldRetry() = !device.disconnectRequested &&
            (mac in aclConnectedMacs || isBluetoothDeviceConnected(device.bluetoothDevice))

        if (!shouldRetry() || reconnectJobs[mac]?.isActive == true) return
        reconnectJobs[mac] = serviceCoroutineScope.launch {
            while (true) {
                val attempt = reconnectAttempts[mac] ?: 0
                val waitMs = AACP_RETRY_DELAYS_MS.getOrNull(attempt) ?: return@launch
                reconnectAttempts[mac] = attempt + 1
                delay(waitMs)
                if (!shouldRetry()) return@launch
                Log.i(TAG, "AACP reconnect attempt ${attempt + 1} for ${mac.toRedactedString()}")
                if (device.connect()) return@launch
            }
        }
    }

    private fun observePixelConfig() {
        serviceCoroutineScope.launch {
            pixelPrefsRepository.config.collect { cfg ->
                if (!cfg.appAutomationsEnabled) {
                    automationActivePackage = null
                    automationSavedMode = null
                }
                devices.value.values.forEach { device ->
                    updateDeviceNotification(device)
                }
                AirPodsRuntimeHub.requestAllTilesUpdate(this@LibrePodsService)
            }
        }
    }

    private fun observeForegroundAppAutomations() {
        serviceCoroutineScope.launch {
            // Re-evaluated on connect too: the app may have been opened before the AirPods
            combine(
                LibrePodsAccessibilityService.currentForegroundPackage,
                automationReadyDevice
            ) { pkg, ready -> pkg to ready }
                .debounce(400L)
                .collect { (pkg, ready) ->
                    if (ready == null) return@collect
                    val cfg = pixelPrefsRepository.config.value
                    if (!cfg.appAutomationsEnabled) return@collect
                    val device = AirPodsRuntimeHub.primaryAppleDevice() ?: return@collect
                    if (device.connectionState.value != ConnectionState.CONNECTED) return@collect

                    val matchingRule = pkg?.let { p ->
                        cfg.appRules.firstOrNull { it.enabled && it.packageName == p }
                    }

                    if (matchingRule != null) {
                        if (automationActivePackage == null) {
                            automationSavedMode = AirPodsRuntimeHub.currentListeningMode(device)
                        }
                        automationActivePackage = matchingRule.packageName
                        Log.i(TAG, "Automation matched $pkg -> mode ${matchingRule.listeningMode}")
                        device.setControlCommand(
                            ControlCommandIdentifier.LISTENING_MODE,
                            matchingRule.listeningMode
                        )
                        matchingRule.adaptiveStrength?.let {
                            device.setControlCommand(ControlCommandIdentifier.AUTO_ANC_STRENGTH, it)
                        }
                    } else if (automationActivePackage != null && pkg != packageName) {
                        val restoreMode = automationSavedMode
                        automationActivePackage = null
                        automationSavedMode = null
                        if (cfg.restoreModeOnAppExit && restoreMode != null) {
                            Log.i(TAG, "Automation exiting app -> restoring mode $restoreMode")
                            device.setControlCommand(
                                ControlCommandIdentifier.LISTENING_MODE,
                                restoreMode
                            )
                        }
                    }
                }
        }
    }

    private fun captureLastKnownLocationIfEnabled(device: AppleDevice) {
        if (!pixelPrefsRepository.config.value.saveLocationOnDisconnect) return
        if (!AirPodsLocation.hasPermission(this)) return

        val batterySummary = AirPodsRuntimeHub.formatCompactBattery(this, device.state.value.battery)
        val deviceName = device.metadata.value.name.ifBlank { "AirPods" }
        val macStr = device.macAddress.value

        serviceCoroutineScope.launch {
            val loc = AirPodsLocation.bestAvailable(this@LibrePodsService) ?: return@launch
            val saved = pixelPrefsRepository.config.value.lastLocations[macStr]
            // An old fix keeps its own time and never replaces a newer saved place
            if (saved != null && saved.timestampMs >= loc.time) return@launch
            pixelPrefsRepository.saveLocation(
                SavedAirPodsLocation(
                    macAddress = macStr,
                    deviceName = deviceName,
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    accuracyMeters = loc.accuracy,
                    timestampMs = loc.time,
                    batterySummary = batterySummary
                )
            )
            AirPodsRuntimeHub.requestAllTilesUpdate(this@LibrePodsService)
        }
    }

    private fun checkLowBatteryAlert(device: AppleDevice) {
        val cfg = pixelPrefsRepository.config.value
        if (!cfg.lowBatteryAlertEnabled) return
        val buds = device.state.value.battery.filter {
            (it.component == BatteryComponent.LEFT || it.component == BatteryComponent.RIGHT) &&
                it.level in 1..100
        }
        if (buds.isEmpty()) return

        val dischargingBuds = buds.filter {
            it.status == BatteryStatus.NOT_CHARGING
        }
        val lowestDischarging = dischargingBuds.minOfOrNull { it.level }

        // Re-arm only once both buds are clearly charged again, not on every trip through the case or reconnect
        if (buds.minOf { it.level } > cfg.lowBatteryThreshold + 10) {
            lowBatteryNotifiedMacs.remove(device.macAddress)
            return
        }

        if (lowestDischarging != null && lowestDischarging <= cfg.lowBatteryThreshold && lowBatteryNotifiedMacs.add(device.macAddress)) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                "low_battery_alert",
                getString(R.string.low_battery_alert_channel),
                NotificationManager.IMPORTANCE_DEFAULT
            )
            nm.createNotificationChannel(channel)

            val notification = NotificationCompat.Builder(this, "low_battery_alert")
                .setSmallIcon(R.drawable.ic_airpods)
                .setContentTitle(getString(R.string.low_battery_alert_title, device.metadata.value.name.ifBlank { "AirPods" }))
                .setContentText(getString(R.string.low_battery_alert_body, lowestDischarging))
                .setAutoCancel(true)
                .build()
            nm.notify(device.macAddress.toNotificationId() + 500, notification)
        }
    }

    private val createdNotificationChannels = ConcurrentHashMap<MacAddress, String>()
    private val lastNotificationRenderKey = ConcurrentHashMap<MacAddress, String>()
    private val notificationLock = Any()
    @Volatile
    private var foregroundNotificationOwner: MacAddress? = null

    private fun ensureDeviceNotificationChannel(device: Device<*, *, *>) {
        val displayName = device.metadata.value.name.ifBlank { "AirPods" }
        if (createdNotificationChannels[device.macAddress] == displayName) return
        val notificationManager = getSystemService(NotificationManager::class.java) ?: return
        val channelName = getString(R.string.device_notification_channel, displayName)
        val channel = NotificationChannel(
            "device_${device.macAddress}",
            channelName,
            NotificationManager.IMPORTANCE_LOW
        )
        notificationManager.createNotificationChannel(channel)
        createdNotificationChannels[device.macAddress] = displayName
    }

    private fun loadDevices() {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "BLUETOOTH_CONNECT not granted yet; skipping loadDevices()")
            return
        }
        val bluetoothAdapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val bondedDevices = bluetoothAdapter.bondedDevices ?: return

        bondedDevices.forEach { bluetoothDevice ->
            val mac = MacAddress(bluetoothDevice.address)
            if (devices.value.containsKey(mac)) return@forEach
            val device = createDevice(bluetoothDevice)
            if (device != null) {
                ensureDeviceNotificationChannel(device)
                _devices.update { it + (device.macAddress to device) }
            }
        }
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    when (state) {
                        BluetoothAdapter.STATE_TURNING_OFF,
                        BluetoothAdapter.STATE_OFF -> {
                            Log.i(TAG, "Bluetooth turning off -> stopping BLE & disconnecting devices")
                            bleManager.stop(cancelTimeoutChecker = false)
                            aclConnectedMacs.clear()
                            serviceCoroutineScope.launch {
                                _devices.value.values.forEach { dev ->
                                    try { dev.disconnect() } catch (_: Exception) {}
                                }
                                updateWidgets()
                                AirPodsRuntimeHub.requestAllTilesUpdate(this@LibrePodsService)
                            }
                        }
                        BluetoothAdapter.STATE_ON -> {
                            Log.i(TAG, "Bluetooth turned on -> reloading devices & starting BLE")
                            loadDevices()
                            bleManager.start()
                        }
                    }
                    return
                }

                Intent.ACTION_BATTERY_CHANGED -> {
                    val showPhone = getSharedPreferences("settings", MODE_PRIVATE)
                        .getBoolean("show_phone_battery_in_widget", false)
                    if (!showPhone) return
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    val pct = (level * 100) / scale
                    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
                    if (pct != lastPhoneBatteryLevel || charging != lastPhoneCharging) {
                        lastPhoneBatteryLevel = pct
                        lastPhoneCharging = charging
                        updateWidgets()
                    }
                    return
                }
            }

            val bluetoothDevice = intent.getParcelableExtra(
                BluetoothDevice.EXTRA_DEVICE,
                BluetoothDevice::class.java
            ) ?: return

            when (intent.action) {
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    if (bondState == BluetoothDevice.BOND_BONDED) {
                        loadDevices()
                    } else if (bondState == BluetoothDevice.BOND_NONE) {
                        onDeviceUnpaired(MacAddress(bluetoothDevice.address))
                    }
                }

                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val mac = MacAddress(bluetoothDevice.address)
                    val transport = intent.getIntExtra(
                        "android.bluetooth.device.extra.TRANSPORT",
                        BluetoothDevice.TRANSPORT_AUTO
                    )
                    if (transport != BluetoothDevice.TRANSPORT_LE) aclConnectedMacs.add(mac)
                    if (bluetoothDevice.uuids == null) {
                        pendingUuidMacs.add(mac)
                        bluetoothDevice.fetchUuidsWithSdp()
                    } else {
                        onDeviceConnected(bluetoothDevice)
                    }
                }

                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val transport = intent.getIntExtra(
                        "android.bluetooth.device.extra.TRANSPORT",
                        BluetoothDevice.TRANSPORT_AUTO
                    )
                    if (transport == BluetoothDevice.TRANSPORT_LE) {
                        Log.d(TAG, "Ignoring LE-only ACL disconnect for ${bluetoothDevice.address.redactMac()}")
                        return
                    }
                    aclConnectedMacs.remove(MacAddress(bluetoothDevice.address))
                    onDeviceDisconnected(MacAddress(bluetoothDevice.address))
                }

                BluetoothDevice.ACTION_UUID -> {
                    val mac = MacAddress(bluetoothDevice.address)
                    if (pendingUuidMacs.remove(mac)) {
                        onDeviceConnected(bluetoothDevice)
                    }
                }
            }
        }
    }

    fun registerBluetoothReceivers() {
        if (receiversRegistered) return
        val intentFilter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_UUID)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }

        registerReceiver(bluetoothReceiver, intentFilter, RECEIVER_EXPORTED)
        receiversRegistered = true
    }

    fun unregisterBluetoothReceivers() {
        if (!receiversRegistered) return
        try {
            unregisterReceiver(bluetoothReceiver)
        } catch (_: Exception) {}
        receiversRegistered = false
    }

    private fun isBluetoothDeviceConnected(bluetoothDevice: BluetoothDevice): Boolean {
        return try {
            val isConnectedMethod = BluetoothDevice::class.java.getMethod("isConnected")
            isConnectedMethod.isAccessible = true
            isConnectedMethod.invoke(bluetoothDevice) as? Boolean ?: false
        } catch (e: Exception) {
            Log.d(TAG, "BluetoothDevice.isConnected unavailable: ${e.message}")
            false
        }
    }

    private fun createDevice(
        bluetoothDevice: BluetoothDevice,
        connectIfReady: Boolean = true,
        forceConnect: Boolean = false
    ): Device<*, *, *>? {
        val aacpUuid = ParcelUuid.fromString("74ec2172-0bad-4d01-8f77-997b2be0722a")
        val bluetoothAdapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        val initiallyConnected = isBluetoothDeviceConnected(bluetoothDevice)

        val device = when {
            bluetoothDevice.uuids?.contains(aacpUuid) == true -> {
                Log.i(TAG, "Apple device detected: ${bluetoothDevice.address.redactMac()} (aclConnected=$initiallyConnected)")
                AppleDevice(
                    context = this,
                    bluetoothAdapter = bluetoothAdapter,
                    bluetoothDevice = bluetoothDevice,
                    currentState = if (initiallyConnected) ConnectionState.AVAILABLE else ConnectionState.DISCONNECTED
                )
            }

            else -> null
        }

        if (device is AppleDevice) {
            ensureDeviceNotificationChannel(device)
            serviceCoroutineScope.launch {
                Log.i(TAG, "Loading device ${device.macAddress.toRedactedString()} from db")

                appleRepository.load(device.macAddress)?.let { entity ->
                    val cache = entity.cache

                    cache.magicKeys[MagicKeyType.IRK]?.let { irk ->
                        irkMap[device.macAddress] = irk
                        bleManager.updateIrkMap(irkMap)
                        Log.d(TAG, "Loaded IRK for device ${device.macAddress.toRedactedString()}")
                    }

                    cache.magicKeys[MagicKeyType.ENC_KEY]?.let { encKey ->
                        encKeyMap[device.macAddress] = encKey
                        bleManager.updateEncKeyMap(encKeyMap)
                        Log.d(TAG, "Loaded ENC_KEY for device ${device.macAddress.toRedactedString()}")
                    }

                    device.loadInitialState(
                        state = AppleState().copy(
                            capabilities = cache.capabilities,
                            magicKeys = cache.magicKeys,
                            controlStates = cache.controlStates,
                        ),
                        settings = entity.settings,
                        metadata = entity.metadata
                    )
                }

                seedCachedCaseBatteryIfRecent(device)

                observeAppleState(device)
                observeAppleSettings(device)
                observeAppleMetadata(device)
                observeAppleEvents(device)
                observeAppleMicrophoneFrames(device)

                // Connect asynchronously off the main thread AFTER cache & observers are ready
                if (forceConnect || (connectIfReady && initiallyConnected)) {
                    device.connect()
                }
            }
        }

        if (device != null) observeConnectionState(device)

        return device
    }

    fun observeConnectionState(device: Device<*, *, *>) {
        serviceCoroutineScope.launch {
            var previousConnectionState = ConnectionState.DISCONNECTED
            var connectedAtMs = 0L
            device.connectionState.collect { state ->
                if (proximityCardWindow.isVisible) proximityCardWindow.updateConnectionState(state == ConnectionState.CONNECTED)

                if (previousConnectionState == ConnectionState.DISCONNECTED && state == ConnectionState.AVAILABLE) {
                    when (device) {
                        is AppleDevice -> {
                            val settings = device.settings.value
                            val state = device.state.value
                            if (
                                settings.alwaysConnectWhenAccessoryDisconnected &&
                                state.state == AccessoryState.Disconnected &&
                                System.currentTimeMillis() - state.lastDisconnected > 5_000
                            ) {
                                Log.i(TAG, "device ${device.macAddress.toRedactedString()} is nearby and disconnected, connecting")
                                serviceCoroutineScope.launch { device.connect() }
                            }
                        }
                    }
                }

                if (device is AppleDevice) {
                    val now = SystemClock.elapsedRealtime()
                    if (state == ConnectionState.CONNECTED) {
                        if (previousConnectionState != ConnectionState.CONNECTED) connectedAtMs = now
                    } else if (state == ConnectionState.DISCONNECTED || state == ConnectionState.AVAILABLE) {
                        if (previousConnectionState == ConnectionState.CONNECTED && now - connectedAtMs > 30_000L) {
                            reconnectAttempts.remove(device.macAddress)
                        }
                        if (previousConnectionState == ConnectionState.CONNECTED ||
                            previousConnectionState == ConnectionState.CONNECTING
                        ) {
                            scheduleAacpReconnect(device)
                        }
                    }
                }

                if (previousConnectionState != state) {
                    updateDeviceNotification(device)
                    updateWidgets()
                    AirPodsRuntimeHub.requestAllTilesUpdate(this@LibrePodsService)
                }

                previousConnectionState = state
            }
        }
    }

    fun observeAppSettings(): Job {
        var oldAppSettings: AppSettingsEntity = appDataRepository.settings.value

        return serviceCoroutineScope.launch {
            appDataRepository.settings.collect { settings ->
                if (oldAppSettings.bleReportDelay != settings.bleReportDelay) {
                    bleManager.updateReportDelay(settings.bleReportDelay)
                }
                if (oldAppSettings.bleScanMode != settings.bleScanMode) {
                    bleManager.updateScanMode(settings.bleScanMode)
                }

                oldAppSettings = settings
            }
        }
    }

    private fun <K> byteArrayMapChanged(
        old: Map<K, ByteArray>,
        new: Map<K, ByteArray>
    ): Boolean {
        if (old.size != new.size) return true
        for ((k, newVal) in new) {
            val oldVal = old[k] ?: return true
            if (!oldVal.contentEquals(newVal)) return true
        }
        return false
    }

    fun observeAppleState(device: AppleDevice) {
        serviceCoroutineScope.launch {
            var previousState = device.state.value
            // Last ear state that was acted on. BLE also sees the buds while they play on another
            // device, so nothing is done with it until our own AACP session is up.
            var handledComponentState: Set<DeviceComponentState> = emptySet()

            device.state.collect { state ->
                val deviceSettings = device.settings.value

                if (state.hasReceivedAacpPacket && !previousState.hasReceivedAacpPacket) {
                    if (!appDataRepository.state.value.hasConnectedToAACP) {
                        appDataRepository.updateState { it.copy(hasConnectedToAACP = true) }
                    }
                    if (appDataRepository.state.value.firstSuccessfulConnectionTime == null) {
                        appDataRepository.updateState { it.copy(firstSuccessfulConnectionTime = System.currentTimeMillis()) }
                    }
                    serviceCoroutineScope.launch {
                        delay(850L)
                        if (!device.state.value.hasReceivedAacpPacket) return@launch
                        val cfg = device.settings.value
                        if (cfg.longPressSyncPending ||
                            cfg.leftLongPressAction != StemAction.CYCLE_listening_mode_MODES ||
                            cfg.rightLongPressAction != StemAction.CYCLE_listening_mode_MODES
                        ) {
                            device.syncLongPressConfig()
                        }
                        if (cfg.hrmAlertEnabled && device.state.value.hrmState == BuddyState.INACTIVE) {
                            device.startHr()
                        }
                        automationReadyDevice.value = device.macAddress
                    }
                } else if (!state.hasReceivedAacpPacket && previousState.hasReceivedAacpPacket) {
                    automationReadyDevice.compareAndSet(device.macAddress, null)
                }

                if (previousState.hrmState != BuddyState.INACTIVE && state.hrmState == BuddyState.INACTIVE) {
                    getSystemService(NotificationManager::class.java)?.cancel(HRM_ALERT_NOTIFICATION_ID)
                }

                if (state.state != previousState.state) {
                    if (state.state == AccessoryState.Disconnected) {
                        if (deviceSettings.alwaysConnectWhenAccessoryDisconnected &&
                            device.connectionState.value != ConnectionState.CONNECTED &&
                            device.connectionState.value != ConnectionState.CONNECTING &&
                            System.currentTimeMillis() - state.lastDisconnected > 5_000
                        ) {
                            Log.d(TAG, "device ${device.macAddress.toRedactedString()} is now disconnected, connecting")
                            serviceCoroutineScope.launch { device.connect() }
                        }
                    }

                    if (MediaController.getMusicActive()) {
                        serviceCoroutineScope.launch { attemptConnect("media") }
                    }
                }

                if (state.caseLidOpen != previousState.caseLidOpen) {
                    if (state.caseLidOpen && deviceSettings.showBottomSheetPopup &&
                        (Settings.canDrawOverlays(this@LibrePodsService) || proximityCardWindow.usingAccessibilityService)
                    ) {
                        val displayName = device.metadata.value.name.ifBlank { "AirPods" }
                        if (appDataRepository.settings.value.proximityCardSettings.requireBothBudsInCase) {
                            val leftInCase = state.componentState.find { it.component == DeviceComponent.LEFT }?.status == ComponentStatus.IN_CASE ||
                                state.battery.find { it.component == BatteryComponent.LEFT }?.status == BatteryStatus.CHARGING ||
                                state.battery.find { it.component == BatteryComponent.LEFT }?.status == BatteryStatus.OPTIMIZED_CHARGING

                            val rightInCase = state.componentState.find { it.component == DeviceComponent.RIGHT }?.status == ComponentStatus.IN_CASE ||
                                state.battery.find { it.component == BatteryComponent.RIGHT }?.status == BatteryStatus.CHARGING ||
                                state.battery.find { it.component == BatteryComponent.RIGHT }?.status == BatteryStatus.OPTIMIZED_CHARGING

                            if (state.componentState.all { it.status == ComponentStatus.IN_CASE } || (leftInCase && rightInCase)) {
                                proximityCardWindow.show(
                                    name = displayName,
                                    batteries = state.battery,
                                    spec = AirPodsSpecs.getSpec(device.metadata.value.model),
                                    onConnect = {
                                        serviceCoroutineScope.launch { device.connect() }
                                    },
                                    airPodsConnected = device.connectionState.value == ConnectionState.CONNECTED
                                )
                            } else proximityCardWindow.close()
                        } else {
                            proximityCardWindow.show(
                                name = displayName,
                                batteries = state.battery,
                                spec = AirPodsSpecs.getSpec(device.metadata.value.model),
                                onConnect = {
                                    serviceCoroutineScope.launch { device.connect() }
                                },
                                airPodsConnected = device.connectionState.value == ConnectionState.CONNECTED
                            )
                        }
                    } else if (!state.caseLidOpen) {
                        proximityCardWindow.close()
                    }
                }

                var needsCacheSave = false
                var needsUiBroadcast = false

                if (state.capabilities != previousState.capabilities) {
                    Log.i(TAG, "capabilities changed for device ${device.macAddress.toRedactedString()}")
                    if (state.capabilities.isNotEmpty()) {
                        needsCacheSave = true
                    }
                }

                if (byteArrayMapChanged(previousState.magicKeys, state.magicKeys)) {
                    state.magicKeys[MagicKeyType.IRK]?.let { irk ->
                        irkMap[device.macAddress] = irk
                        bleManager.updateIrkMap(irkMap)
                        Log.i(TAG, "Updated live IRK in BLEManager for ${device.macAddress.toRedactedString()}")
                    }
                    state.magicKeys[MagicKeyType.ENC_KEY]?.let { encKey ->
                        encKeyMap[device.macAddress] = encKey
                        bleManager.updateEncKeyMap(encKeyMap)
                        Log.i(TAG, "Updated live ENC_KEY in BLEManager for ${device.macAddress.toRedactedString()}")
                    }
                    if (state.magicKeys.isNotEmpty()) {
                        needsCacheSave = true
                    }
                }

                if (!state.battery.hasSameState(previousState.battery)) {
                    Log.i(
                        TAG,
                        "battery state changed for device ${device.macAddress.toRedactedString()}: ${state.battery.format()}"
                    )

                    if (islandWindow.isVisible) {
                        val leftLevel = state.battery.find { it.component == BatteryComponent.LEFT }?.level ?: 0
                        val rightLevel = state.battery.find { it.component == BatteryComponent.RIGHT }?.level ?: 0
                        val displayBatteryLevel = when {
                            leftLevel > 0 && rightLevel > 0 -> minOf(leftLevel, rightLevel)
                            leftLevel > 0 -> leftLevel
                            rightLevel > 0 -> rightLevel
                            else -> 0
                        }
                        islandWindow.updateBattery(displayBatteryLevel)
                    }

                    if (proximityCardWindow.isVisible) proximityCardWindow.updateBatteries(state.battery)
                    state.battery.find {
                        it.component == BatteryComponent.CASE &&
                            it.level in 1..100 &&
                            it.status != BatteryStatus.DISCONNECTED
                    }?.let { liveCase ->
                        pixelPrefsRepository.saveCaseBattery(
                            macAddress = device.macAddress.value,
                            level = liveCase.level,
                            charging = liveCase.status == BatteryStatus.CHARGING || liveCase.status == BatteryStatus.OPTIMIZED_CHARGING,
                            timestampMs = liveCase.timestamp
                        )
                    }
                    checkLowBatteryAlert(device)
                    needsUiBroadcast = true
                }

                if (state.componentState != previousState.componentState) {
                    Log.i(TAG, "component state changed for device ${device.macAddress.toRedactedString()}: ${state.componentState}")
                    needsUiBroadcast = true
                }

                val aacpLive = state.hasReceivedAacpPacket &&
                    device.connectionState.value == ConnectionState.CONNECTED
                if (!aacpLive) {
                    // Taken out while disconnected: the next insertion counts as a new one
                    if (earPresenceOf(state.componentState) == EarPresence.NONE) handledComponentState = emptySet()
                } else if (state.componentState.isNotEmpty() && state.componentState != handledComponentState) {
                    val previousHandled = handledComponentState
                    handledComponentState = state.componentState

                    if (isCallRinging) startCallGestures(device)

                    val earDetectionCtrlCmdValue =
                        state.controlStates[ControlCommandIdentifier.EAR_DETECTION_CONFIG]
                    val earDetectionEnabled = earDetectionCtrlCmdValue?.getOrNull(0)?.let { it == 0x01.toByte() }
                        ?: deviceSettings.earDetectionEnabled
                    if (earDetectionEnabled) {
                        processComponentStateChange(
                            device = device,
                            previousComponentState = previousHandled,
                            newComponentState = state.componentState,
                            disconnectWhenNotWearing = deviceSettings.disconnectWhenNotWearing
                        )
                    }
                }

                if (byteArrayMapChanged(previousState.controlStates, state.controlStates)) {
                    Log.i(TAG, "control states changed for device ${device.macAddress.toRedactedString()}")
                    if (islandWindow.isVisible) {
                        islandWindow.updateNoiseControl(
                            mode = state.controlStates[ControlCommandIdentifier.LISTENING_MODE]?.getOrNull(0)?.toInt() ?: 3,
                            strength = state.controlStates[ControlCommandIdentifier.AUTO_ANC_STRENGTH]?.getOrNull(0)?.toInt() ?: 50,
                            showOff = state.controlStates[ControlCommandIdentifier.ALLOW_OFF_OPTION]?.getOrNull(0)?.toInt() == 1
                        )
                    }
                    if (state.controlStates.isNotEmpty()) {
                        needsCacheSave = true
                    }
                    needsUiBroadcast = true
                }

                if (needsCacheSave) {
                    appleRepository.saveCacheFromState(device.macAddress, state)
                }

                if (needsUiBroadcast) {
                    updateDeviceNotification(device = device)
                    updateWidgets()
                    AirPodsRuntimeHub.requestAllTilesUpdate(this@LibrePodsService)
                }

                if (state.conversationAwarenessState != previousState.conversationAwarenessState) {
                    Log.i(
                        TAG,
                        "conversation awareness state changed for device ${device.macAddress.toRedactedString()}: ${state.conversationAwarenessState}"
                    )

                    val useRelative = deviceSettings.relativeConversationAwarenessVolumeEnabled
                    val pauseMusic = deviceSettings.conversationAwarenessPauseMusicEnabled
                    when (state.conversationAwarenessState) {
                        1 -> {
                            MediaController.startSpeaking(pauseMusic = pauseMusic)
                            if (!pauseMusic) {
                                MediaController.setVolume(
                                    deviceSettings.conversationAwarenessVolume.toInt(),
                                    relative = useRelative
                                )
                            }
                        }

                        2 -> {
                            if (!pauseMusic) {
                                MediaController.setVolume(
                                    deviceSettings.conversationAwarenessReducedVolume.toInt(),
                                    relative = useRelative
                                )
                            }
                        }

                        3 -> {
                            if (!pauseMusic) {
                                MediaController.setVolume(
                                    deviceSettings.conversationAwarenessVolume.toInt(),
                                    relative = useRelative
                                )
                            }
                        }

                        6, 7, 8, 9 -> {
                            MediaController.stopSpeaking(resumeMusic = pauseMusic)
                        }

                        // Session lost while speaking: restore the volume, but do not start music on the phone speaker
                        0 -> MediaController.stopSpeaking(resumeMusic = false)
                    }
                }

                if (state.currentHeartRate?.timestamp != previousState.currentHeartRate?.timestamp) {
                    state.currentHeartRate?.let { heartRateSample ->
                        // 0 means "no contact"; Health Connect also rejects anything outside 1..300
                        if (heartRateSample.bpm.toInt() in 1..300) processHeartRateSample(
                            heartRateSample = heartRateSample,
                            interval = state.heartRateInterval,
                            alertThreshold = deviceSettings.hrmAlertThreshold
                        )
                    }
                }

                val previousRecording = previousState.recordingState.run { recording.takeIf { isRecording } }
                val currentRecording = state.recordingState.run { recording.takeIf { isRecording } }
                if (previousRecording != currentRecording) {
                    Log.i(TAG, "recording active=${currentRecording != null} for device ${device.macAddress.toRedactedString()}")
                    synchronized(recordingLock) {
                        previousRecording?.let { recording ->
                            try {
                                wavWriters.remove(recording)?.close()
                            } catch (e: Exception) {
                                Log.e(TAG, "Failed to finish recording", e)
                            }
                            closeEldDecoderIfIdle()
                        }
                        currentRecording?.let { recording ->
                            try {
                                wavWriters[recording] = WavWriter(recording.file)
                            } catch (e: Exception) {
                                Log.e(TAG, "Failed to create WavWriter", e)
                            }
                        }
                    }
                }

                previousState = state
            }
        }
    }

    fun observeAppleSettings(device: AppleDevice) {
        serviceCoroutineScope.launch {
            var previousSettings = device.settings.value

            device.settings.collect { settings ->
                if (settings != previousSettings) {
                    Log.i(TAG, "settings changed for device ${device.macAddress.toRedactedString()}")
                    Log.d(TAG, "settings: $settings")

                    appleRepository.saveSettings(device.macAddress, settings)
                }
                previousSettings = settings
            }
        }
    }

    fun observeAppleMetadata(device: AppleDevice) {
        serviceCoroutineScope.launch {
            var previousMetadata = device.metadata.value

            device.metadata.collect { metadata ->
                if (metadata != previousMetadata) {
                    Log.i(TAG, "metadata changed for device ${device.macAddress.toRedactedString()}")
                    Log.d(TAG, "metadata: $metadata")

                    appleRepository.saveMetadata(device.macAddress, metadata)

                    setAppleBluetoothMetadata(device)
                    ensureDeviceNotificationChannel(device)
                }
                previousMetadata = metadata
            }
        }
    }

    private fun seedCachedCaseBatteryIfRecent(device: AppleDevice) {
        val cached = pixelPrefsRepository.config.value.lastCaseBatteries[device.macAddress.value] ?: return
        val ageMs = System.currentTimeMillis() - cached.timestampMs
        if (cached.level in 1..100 && ageMs in 0L..(24L * 60L * 60L * 1000L)) {
            device.seedCachedCaseBattery(
                Battery(
                    component = BatteryComponent.CASE,
                    level = cached.level,
                    status = BatteryStatus.DISCONNECTED,
                    source = BatterySource.CASE_ADVERT,
                    timestamp = cached.timestampMs
                )
            )
        }
    }

    private fun observeAppleEvents(device: AppleDevice) {
        serviceCoroutineScope.launch {
            device.events.collect { event ->
                when (event) {
                    is AppleEvent.StemPress -> handleStemPress(device, event)
                    else -> {}
                }
            }
        }
    }

    private fun handleStemPress(device: AppleDevice, event: AppleEvent.StemPress) {
        Log.i(TAG, "StemPress received: bud=${event.bud}, type=${event.pressType}")
        if (event.pressType != StemPressType.LONG_PRESS) return

        val action = when (event.bud) {
            StemPressBud.LEFT -> device.settings.value.leftLongPressAction
            StemPressBud.RIGHT -> device.settings.value.rightLongPressAction
        }
        when (action) {
            StemAction.DIGITAL_ASSISTANT -> launchVoiceAssistant(device)
            StemAction.CYCLE_listening_mode_MODES -> {
                device.cycleListeningMode()
                AirPodsRuntimeHub.requestAllTilesUpdate(this)
            }
            StemAction.PLAY_PAUSE -> MediaController.sendPlayPause()
            StemAction.NEXT_TRACK -> MediaController.sendNextTrack()
            StemAction.PREVIOUS_TRACK -> MediaController.sendPreviousTrack()
        }
    }

    private fun isAppInForeground(): Boolean {
        return try {
            val am = getSystemService(ActivityManager::class.java) ?: return false
            val myPid = Process.myPid()
            am.runningAppProcesses?.any { proc ->
                proc.pid == myPid &&
                    proc.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            } == true
        } catch (_: Exception) {
            false
        }
    }

    private fun launchVoiceAssistant(device: AppleDevice) {
        val a11yCtx = LibrePodsAccessibilityService.instance.value
        val hostCtx: Context = a11yCtx ?: this
        val canStartActivityDirectly = a11yCtx != null || Settings.canDrawOverlays(this) || isAppInForeground()

        if (canStartActivityDirectly) {
            val candidates = listOf(
                Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            for (intent in candidates) {
                try {
                    if (intent.resolveActivity(packageManager) != null) {
                        hostCtx.startActivity(intent)
                        Log.i(TAG, "Launched voice assistant via ${intent.action}")
                        return
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed launching ${intent.action}: ${e.message}")
                }
            }
        }

        // BAL-exempt fallback via system Bluetooth HFP Voice Recognition (opens Assistant over AirPods mic)
        startBluetoothVoiceRecognition(device.bluetoothDevice)
    }

    private fun startBluetoothVoiceRecognition(bluetoothDevice: BluetoothDevice) {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                try {
                    val headset = proxy as? BluetoothHeadset
                    val ok = headset?.startVoiceRecognition(bluetoothDevice) == true
                    Log.i(TAG, "BluetoothHeadset.startVoiceRecognition result=$ok")
                } catch (e: Exception) {
                    Log.w(TAG, "BluetoothHeadset.startVoiceRecognition failed: ${e.message}")
                } finally {
                    try { adapter.closeProfileProxy(profile, proxy) } catch (_: Exception) {}
                }
            }

            override fun onServiceDisconnected(profile: Int) {}
        }
        try {
            adapter.getProfileProxy(this, listener, BluetoothProfile.HEADSET)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to bind BluetoothHeadset profile proxy: ${e.message}")
        }
    }

    fun observeAppleMicrophoneFrames(device: AppleDevice) {
        serviceCoroutineScope.launch {
            device.microphoneFrames.collect { frame ->
                val recordingState = device.state.value.recordingState
                val recording = recordingState.recording
                if (!recordingState.isRecording || recording == null) return@collect

                try {
                    synchronized(recordingLock) {
                        // No writer: not opened yet or already closed, the frame belongs to nobody
                        val writer = wavWriters[recording] ?: return@synchronized
                        getOrCreateEldDecoder().decode(
                            accessUnit = frame.accessUnit
                        ) { pcm ->
                            writer.write(pcm)

                            device.updateMicrophoneState {
                                it.copy(
                                    isActive = true,
                                    packetsReceived = it.packetsReceived + 1,
                                    durationMs = it.durationMs + 30,
                                    level = calculateLevel(pcm)
                                )
                            }
                        }
                    }
                } catch (e: Exception) {
                    // One bad frame or a full disk must not take the whole app down
                    Log.e(TAG, "Failed to process microphone frame", e)
                }
            }
        }
    }

    fun showIsland(
        device: Device<*, *, *>,
        type: IslandType = IslandType.CONNECTED,
        reversed: Boolean = false,
        otherDeviceName: String? = null
    ) {
        Log.d(TAG, "Showing island window")

        val state = device.state.value
        val settings = device.settings.value

        when (state) {
            is AppleState -> {
                val device = device as AppleDevice
                val state = device.state.value
                val settings = settings as AppleSettings
                val metadata = device.metadata.value

                if (state.componentState.isEmpty()) {
                    Log.w(TAG, "No component state available, can't show island")
                    return
                }

                // The capsule replaces our island: both sit around the camera cutout
                if (isMaterialCapsuleEnabled()) {
                    serviceCoroutineScope.launch { showMaterialCapsule(device) }
                    return
                }

                if (settings.showIslandPopup) {
                    if (!Settings.canDrawOverlays(this) && !islandWindow.usingAccessibilityService) {
                        Log.w(TAG, "No permission for SYSTEM_ALERT_WINDOW")
                        return
                    }

                    Log.i(TAG, "Showing island for device ${device.macAddress.toRedactedString()}")

                    val leftBattery = state.battery.find { it.component == BatteryComponent.LEFT }?.level ?: 0
                    val rightBattery = state.battery.find { it.component == BatteryComponent.RIGHT }?.level ?: 0
                    val batteryPercentage = when {
                        leftBattery > 0 && rightBattery > 0 -> minOf(leftBattery, rightBattery)
                        leftBattery > 0 -> leftBattery
                        rightBattery > 0 -> rightBattery
                        else -> 0
                    }

                    islandWindow.show(
                        name = metadata.name.ifBlank { "AirPods" },
                        batteryLevel = batteryPercentage,
                        type = type,
                        reversed = reversed,
                        otherDeviceName = otherDeviceName,

                        openApp = {
                            val intent = Intent(
                                this,
                                MainActivity::class.java,
                            ).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            startActivity(intent)
                        },

                        showOffListeningMode = state.controlStates[ControlCommandIdentifier.ALLOW_OFF_OPTION]?.getOrNull(0)?.toInt() == 1,
                        noiseControlModeValue = state.controlStates[ControlCommandIdentifier.LISTENING_MODE]?.getOrNull(0)?.toInt() ?: 3,
                        onNoiseControlModeChanged = { mode ->
                            serviceCoroutineScope.launch {
                                device.setControlCommand(ControlCommandIdentifier.LISTENING_MODE, mode)
                            }
                        },
                        adaptiveStrength = state.controlStates[ControlCommandIdentifier.AUTO_ANC_STRENGTH]?.getOrNull(0)?.toInt() ?: 50,
                        onAdaptiveStrengthChanged = { strength ->
                            serviceCoroutineScope.launch {
                                device.setControlCommand(ControlCommandIdentifier.AUTO_ANC_STRENGTH, strength)
                            }
                        },
                        spec = AirPodsSpecs.getSpec(metadata.model)
                    )
                }
            }

            else -> {
                Log.d(
                    TAG,
                    "Unsupported device state: ${device.state.value.javaClass.simpleName}, not showing island"
                )
                return
            }
        }
    }

    private fun isMaterialCapsuleEnabled(): Boolean =
        appDataRepository.settings.value.islandSettings.showInMaterialCapsule &&
            MaterialCapsule.isInstalled(this)

    /** Called once per Bluetooth connection, whether or not the buds are in the ears. */
    private fun announceConnectionInCapsule(mac: MacAddress) {
        // An LE-only link is not an audio connection
        if (mac !in aclConnectedMacs || !isMaterialCapsuleEnabled()) return
        val connectedAt = System.currentTimeMillis()
        serviceCoroutineScope.launch {
            val device = withTimeoutOrNull(10_000) {
                devices.map { it[mac] as? AppleDevice }.first { it != null }
            } ?: return@launch
            showMaterialCapsule(device, connectedAt)
        }
    }

    private suspend fun showMaterialCapsule(device: AppleDevice, batterySinceMs: Long = 0L) {
        // The event often arrives before the first battery packet of the session
        val level = withTimeoutOrNull(8_000) {
            device.state.map { MaterialCapsule.budsBattery(it.battery, batterySinceMs) }.first { it != null }
        } ?: MaterialCapsule.budsBattery(device.state.value.battery)
        if (level == null) {
            Log.w(TAG, "No battery level, not showing Material Capsule")
            return
        }

        // Gone again while waiting for the level
        if (device.macAddress !in aclConnectedMacs && !isBluetoothDeviceConnected(device.bluetoothDevice)) return

        // Connecting and putting the buds in right after is one event for the user
        val now = SystemClock.elapsedRealtime()
        val last = lastCapsuleShownAt.get()
        if (last != 0L && now - last < CAPSULE_COOLDOWN_MS) return
        if (!lastCapsuleShownAt.compareAndSet(last, now)) return

        Log.i(TAG, "Showing Material Capsule at $level%")
        MaterialCapsule.show(this, level)
    }

    fun updateDeviceNotification(
        device: Device<*, *, *>
    ) {
        val notificationManager = getSystemService(NotificationManager::class.java) ?: return
        val notificationId = device.macAddress.toNotificationId()

        synchronized(notificationLock) {
            if (!pixelPrefsRepository.config.value.shadeNotificationEnabled) {
                lastNotificationRenderKey.remove(device.macAddress)
                notificationManager.cancel(notificationId)
                if (foregroundNotificationOwner == device.macAddress) {
                    foregroundNotificationOwner = null
                    notificationManager.notify(1, buildForegroundFallbackNotification())
                }
                return
            }
            ensureDeviceNotificationChannel(device)

            val isActiveState =
                device.connectionState.value == ConnectionState.CONNECTED ||
                    device.connectionState.value == ConnectionState.AVAILABLE

            if (isActiveState && device is AppleDevice) {
                val isConnected = device.connectionState.value == ConnectionState.CONNECTED
                val currentOwner = foregroundNotificationOwner
                val currentOwnerDev = currentOwner?.let { devices.value[it] }
                val ownsForeground = currentOwner == null ||
                    currentOwner == device.macAddress ||
                    (isConnected && currentOwnerDev?.connectionState?.value != ConnectionState.CONNECTED)

                if (ownsForeground) {
                    if (currentOwner != null && currentOwner != device.macAddress) {
                        lastNotificationRenderKey.remove(currentOwner)
                    }
                    foregroundNotificationOwner = device.macAddress
                }
                val targetNotificationId = if (ownsForeground) 1 else notificationId

                val mode = if (isConnected) AirPodsRuntimeHub.currentListeningMode(device) else -1
                val batteryText = AirPodsRuntimeHub.formatCompactBattery(this, device.state.value.battery)
                val modeText = if (isConnected) {
                    AirPodsRuntimeHub.modeShortLabel(this, mode)
                } else {
                    getString(R.string.qs_status_nearby)
                }

                val displayName = device.metadata.value.name.ifBlank { "AirPods" }
                val contentTitle = "$displayName · $modeText"
                val contentText = batteryText.ifBlank {
                    if (isConnected) getString(R.string.island_connected_text) else getString(R.string.qs_tile_takeover_nearby)
                }

                val renderKey = "$targetNotificationId|$isConnected|$mode|$contentTitle|$contentText"
                if (lastNotificationRenderKey[device.macAddress] == renderKey) {
                    return
                }
                lastNotificationRenderKey[device.macAddress] = renderKey

                Log.d(
                    TAG,
                    "Updating notification #$targetNotificationId for Apple device ${device.macAddress.toRedactedString()}"
                )

                val sheetIntent = Intent(this, QuickSettingsDialogActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    notificationId,
                    sheetIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val updatedNotificationBuilder =
                    NotificationCompat.Builder(this, "device_${device.macAddress}")
                        .setSmallIcon(if (isConnected) AirPodsRuntimeHub.modeIconRes(mode) else R.drawable.ic_airpods)
                        .setContentTitle(contentTitle)
                        .setContentText(contentText)
                        .setContentIntent(pendingIntent)
                        .setCategory(Notification.CATEGORY_STATUS)
                        .setPriority(NotificationCompat.PRIORITY_LOW)
                        .setSilent(true)
                        .setOngoing(true)

                if (isConnected) {
                    updatedNotificationBuilder
                        .addAction(
                            R.drawable.ic_qs_anc,
                            getString(R.string.qs_mode_anc_short),
                            PendingIntent.getForegroundService(
                                this,
                                notificationId * 10 + 1,
                                Intent(this, LibrePodsService::class.java).apply {
                                    action = LibrePodsIntents.ACTION_SET_ANC_MODE
                                    putExtra(LibrePodsIntents.Extras.MAC_ADDRESS, device.macAddress.value)
                                    putExtra(LibrePodsIntents.Extras.ANC_MODE, 2)
                                },
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            ),
                        )
                        .addAction(
                            R.drawable.ic_qs_transparency,
                            getString(R.string.qs_mode_transparency_short),
                            PendingIntent.getForegroundService(
                                this,
                                notificationId * 10 + 2,
                                Intent(this, LibrePodsService::class.java).apply {
                                    action = LibrePodsIntents.ACTION_SET_ANC_MODE
                                    putExtra(LibrePodsIntents.Extras.MAC_ADDRESS, device.macAddress.value)
                                    putExtra(LibrePodsIntents.Extras.ANC_MODE, 3)
                                },
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            ),
                        )
                        .addAction(
                            R.drawable.ic_qs_adaptive,
                            getString(R.string.qs_mode_adaptive_short),
                            PendingIntent.getForegroundService(
                                this,
                                notificationId * 10 + 3,
                                Intent(this, LibrePodsService::class.java).apply {
                                    action = LibrePodsIntents.ACTION_SET_ANC_MODE
                                    putExtra(LibrePodsIntents.Extras.MAC_ADDRESS, device.macAddress.value)
                                    putExtra(LibrePodsIntents.Extras.ANC_MODE, 4)
                                },
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            ),
                        )
                } else {
                    updatedNotificationBuilder.addAction(
                        R.drawable.ic_qs_takeover,
                        getString(R.string.qs_takeover_button),
                        PendingIntent.getForegroundService(
                            this,
                            notificationId * 10 + 4,
                            Intent(this, LibrePodsService::class.java).apply {
                                action = LibrePodsIntents.ACTION_TAKEOVER
                                putExtra(LibrePodsIntents.Extras.MAC_ADDRESS, device.macAddress.value)
                            },
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                    )
                }

                if (ownsForeground) {
                    // Remove any legacy duplicate notification so Android 17 never auto-groups the shade card
                    notificationManager.cancel(notificationId)
                }
                notificationManager.notify(targetNotificationId, updatedNotificationBuilder.build())
            } else {
                val removed = lastNotificationRenderKey.remove(device.macAddress) != null
                if (removed) {
                    notificationManager.cancel(notificationId)
                }
                if (foregroundNotificationOwner == device.macAddress) {
                    foregroundNotificationOwner = null
                    val replacement = devices.value.values
                        .filterIsInstance<AppleDevice>()
                        .firstOrNull {
                            it.macAddress != device.macAddress &&
                                (it.connectionState.value == ConnectionState.CONNECTED ||
                                    it.connectionState.value == ConnectionState.AVAILABLE)
                        }
                    if (replacement != null) {
                        lastNotificationRenderKey.remove(replacement.macAddress)
                        updateDeviceNotification(replacement)
                    } else {
                        notificationManager.notify(1, buildForegroundFallbackNotification())
                    }
                }
            }
        }
    }

    private fun buildForegroundFallbackNotification(): Notification {
        val notificationSettingsIntent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, "foreground_service_status")
        }

        val pendingIntentNotifDisable = PendingIntent.getActivity(
            this,
            0,
            notificationSettingsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, "foreground_service_status")
            .setSmallIcon(R.drawable.ic_airpods)
            .setContentTitle(getString(R.string.service_running))
            .setContentText(getString(R.string.foreground_notification_description))
            .setContentIntent(pendingIntentNotifDisable)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOngoing(true)
            .build()
    }

    private var isForegroundActive = false

    fun startForegroundNotification(): Boolean {
        val disconnectedNotificationChannel = NotificationChannel(
            "foreground_service_status",
            getString(R.string.foreground_service_status),
            NotificationManager.IMPORTANCE_NONE
        )

        val hrmAlertChannel = NotificationChannel(
            "hrm_alert",
            getString(R.string.heart_rate_alert),
            NotificationManager.IMPORTANCE_HIGH
        )

        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(disconnectedNotificationChannel)
        notificationManager.createNotificationChannel(hrmAlertChannel)

        val notification = buildForegroundFallbackNotification()

        return try {
            startForeground(1, notification)
            isForegroundActive = true
            true
        } catch (e: Exception) {
            // Missing permission or background start restriction; the next start command tries again
            Log.e(TAG, "Unable to enter foreground state; stopping service", e)
            stopSelf()
            false
        }
    }

    fun updateWidgets() {
        val appWidgetManager = AppWidgetManager.getInstance(this)
        val batteryWidgetIds = appWidgetManager.getAppWidgetIds(ComponentName(this, BatteryWidget::class.java))
        BatteryWidget.updateAll(this, appWidgetManager, batteryWidgetIds)

        val modeWidgetIds = appWidgetManager.getAppWidgetIds(ComponentName(this, NoiseControlWidget::class.java))
        NoiseControlWidget.updateAll(this, appWidgetManager, modeWidgetIds)
    }

    private fun processComponentStateChange(
        device: Device<*, *, *>,
        previousComponentState: Set<DeviceComponentState>,
        newComponentState: Set<DeviceComponentState>,
        disconnectWhenNotWearing: Boolean
    ) {
        val old = earPresenceOf(previousComponentState)
        val new = earPresenceOf(newComponentState)
        if (old == new) return

        Log.d(TAG, "earPresence: $old -> $new")

        // new != NONE because old!=new
        if (old == EarPresence.NONE) {
            showIsland(
                device = device,
                type = IslandType.CONNECTED
            )
            Log.i(TAG, "User put in at least one component, showing island.")

            val autoEarMode = pixelPrefsRepository.config.value.autoModeOnEarInsert
            if (autoEarMode != null && device is AppleDevice) {
                device.setControlCommand(ControlCommandIdentifier.LISTENING_MODE, autoEarMode)
            }
        }

        if (new == EarPresence.NONE && appDataRepository.settings.value.islandSettings.keepCompactVisible) {
            islandWindow.close()
        }

        var justEnabledA2dp = false

        when {
            old == EarPresence.NONE -> {
                Log.d(
                    TAG,
                    "User put in at least one component, enabling audio for device ${device.macAddress.toRedactedString()}"
                )
                device.enableAudio()
                device.connectA2dp()
                justEnabledA2dp = true

                device.waitForA2dpConnection(this) {
                    MediaController.sendPlay()
                    MediaController.iPausedTheMedia = false
                }

                if (MediaController.getMusicActive()) {
                    MediaController.userPlayedTheMedia = true
                }
                if (new == EarPresence.PARTIAL) {
                    MediaController.sendPlay()
                    MediaController.iPausedTheMedia = false
                }
            }

            new == EarPresence.NONE -> {
                MediaController.sendPause(force = true)
                if (disconnectWhenNotWearing) {
                    Log.d(
                        TAG,
                        "Disconnecting audio for device ${device.macAddress.toRedactedString()} because user took out all components and disconnectWhenNotWearing is true"
                    )
                    device.disableAudio()
                    device.disconnectAudio()
                }
            }
        }

        when {
            new == EarPresence.FULL -> {
                Log.d("AirPodsParser", "User put in all components.")
                MediaController.userPlayedTheMedia = false
                if (!justEnabledA2dp) {
                    MediaController.sendPlay()
                    MediaController.iPausedTheMedia = false
                }
            }

            old == EarPresence.FULL -> {
                Log.d("AirPodsParser", "User took one out.")
                MediaController.userPlayedTheMedia = false
                if (new == EarPresence.PARTIAL) {
                    MediaController.sendPause()
                }
            }
        }
    }

    private fun processHeartRateSample(heartRateSample: HeartRateSample, interval: Duration, alertThreshold: Int) {
        serviceCoroutineScope.launch {
            Log.d(TAG, "inserting to local db")
            heartRateRepository.insert(heartRateSample)
        }

        serviceCoroutineScope.launch(Dispatchers.Default) {
            val notificationManager = getSystemService(NotificationManager::class.java)

            if (heartRateSample.bpm > alertThreshold) {
                val notification = NotificationCompat.Builder(this@LibrePodsService, "hrm_alert")
                    .setSmallIcon(R.drawable.ic_pulse_alert)
                    .setContentTitle(getString(R.string.high_heart_rate))
                    .setContentText(
                        getString(
                            R.string.high_heart_rate_notification_text,
                            heartRateSample.bpm
                        )
                    )
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setOnlyAlertOnce(true)
                    .setOngoing(true)
                    .build()

                notificationManager.notify(HRM_ALERT_NOTIFICATION_ID, notification)
            } else {
                if (notificationManager.activeNotifications.any { it.id == HRM_ALERT_NOTIFICATION_ID }) {
                    notificationManager.cancel(HRM_ALERT_NOTIFICATION_ID)
                }
            }
        }

        serviceCoroutineScope.launch {
            if (SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 7) {
                if (checkSelfPermission(HealthPermission.getWritePermission(HeartRateRecord::class)) != PackageManager.PERMISSION_GRANTED) return@launch
                val healthConnectHeartRateSample = HeartRateRecord.Sample(
                    time = heartRateSample.timestamp.toJavaInstant(),
                    beatsPerMinute = heartRateSample.bpm.toLong()
                )

                val zoneOffset =
                    ZoneOffset.systemDefault().rules.getOffset(heartRateSample.timestamp.toJavaInstant())

                val heartRateRecord = HeartRateRecord(
                    startTime = (heartRateSample.timestamp - interval).toJavaInstant(),
                    endTime = heartRateSample.timestamp.toJavaInstant(),
                    startZoneOffset = zoneOffset,
                    endZoneOffset = zoneOffset,
                    samples = listOf(healthConnectHeartRateSample),
                    metadata = androidx.health.connect.client.records.metadata.Metadata.autoRecorded(
                        device = androidx.health.connect.client.records.metadata.Device(type = androidx.health.connect.client.records.metadata.Device.TYPE_HEARABLE)
                    )
                )

                if (healthConnectClient != null) {
                    try {
                        healthConnectClient!!.insertRecords(listOf(heartRateRecord))
                    } catch (e: Exception) {
                        Log.e(TAG, "Error inserting heart rate record", e)
                    }
                } else {
                    Log.w(TAG, "Health Connect client not available")
                }
            } else {
                Log.d(TAG, "U SDK Extension <7")
            }
        }
    }

    // TODO: Shizuku
    private fun setAppleBluetoothMetadata(
        @Suppress("unused") device: AppleDevice
    ) {
        /* val macAddress = device.macAddress.value
        val metadata = device.metadata.value
        val spec = AirPodsSpecs.getSpec(metadata.model)

        shizuku.setMetadata(
            macAddress,
            BluetoothMetadata.METADATA_MAIN_ICON,
            resToUri(spec.primaryImageRes).toString().toByteArray()
        )
        shizuku.setMetadata(
            macAddress, BluetoothMetadata.METADATA_MODEL_NAME, metadata.modelNumber.toByteArray()
        )
        shizuku.setMetadata(
            macAddress,
            BluetoothMetadata.METADATA_DEVICE_TYPE,
            BluetoothMetadata.DEVICE_TYPE_UNTETHERED_HEADSET.toByteArray()
        )
        spec.caseImageRes?.let {
            shizuku.setMetadata(
                macAddress,
                BluetoothMetadata.METADATA_UNTETHERED_CASE_ICON,
                resToUri(it).toString().toByteArray()
            )
        }
//        shizuku.setMetadata(
//            macAddress,
//            BluetoothMetadata.METADATA_UNTETHERED_RIGHT_ICON,
//            resToUri(spec.components.find { it.type == DeviceComponent.RIGHT }.imageRes).toString().toByteArray()
//        )
//        shizuku.setMetadata(
//            macAddress,
//            BluetoothMetadata.METADATA_UNTETHERED_LEFT_ICON,
//            resToUri(spec.components.find { it.type == DeviceComponent.LEFT }.imageRes).toString().toByteArray()
//        )
        shizuku.setMetadata(
            macAddress,
            BluetoothMetadata.METADATA_MANUFACTURER_NAME,
            metadata.manufacturer.toByteArray()
        )
        shizuku.setMetadata(
            macAddress, BluetoothMetadata.METADATA_COMPANION_APP, "me.kavishdevar.librepods".toByteArray()
        )
        shizuku.setMetadata(
            macAddress,
            BluetoothMetadata.METADATA_UNTETHERED_CASE_LOW_BATTERY_THRESHOLD,
            "20".toByteArray()
        )
        shizuku.setMetadata(
            macAddress,
            BluetoothMetadata.METADATA_UNTETHERED_LEFT_LOW_BATTERY_THRESHOLD,
            "20".toByteArray()
        )
        shizuku.setMetadata(
            macAddress,
            BluetoothMetadata.METADATA_UNTETHERED_RIGHT_LOW_BATTERY_THRESHOLD,
            "20".toByteArray()
        )
        Log.d(TAG, "Metadata set for apple device ${device.macAddress.toRedactedString()}")
     */
    }
}

// TODO: move out of this file
private enum class EarPresence { NONE, PARTIAL, FULL }

private fun earPresenceOf(components: Set<DeviceComponentState>): EarPresence {
    if (components.isEmpty()) return EarPresence.NONE
    val inEarCount = components.count { it.status == ComponentStatus.IN_EAR }
    return when (inEarCount) {
        0 -> EarPresence.NONE
        components.size -> EarPresence.FULL
        else -> EarPresence.PARTIAL
    }
}
