package me.kavishdevar.librepods.core.bluetooth.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.bluetooth.verifyRPA
import me.kavishdevar.librepods.core.data.apple.AccessoryState
import me.kavishdevar.librepods.core.data.apple.DeviceColor
import me.kavishdevar.librepods.core.devices.AppleDevice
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
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

data class BleSighting(
    val publicMac: MacAddress,
    val bleMac: MacAddress,
    val rssi: Int,
    val smoothedRssi: Float,
    val lastSeenElapsedMs: Long,
    val isCase: Boolean,
    val modelId: Int? = null
)

data class GenericAppleSighting(
    val bleMac: String,
    val rssi: Int,
    val smoothedRssi: Float,
    val lastSeenElapsedMs: Long,
    val isCase: Boolean,
    val modelId: Int? = null
)

@SuppressLint("MissingPermission")
class BLEManager(
    private val context: Context,
    private val scope: CoroutineScope,

    private var scanMode: Int,
    private var reportDelay: Long,

    private val getDevices: () -> Map<MacAddress, Device<*, *, *>>,

    irkMap: Map<MacAddress, ByteArray>,
    encKeyMap: Map<MacAddress, ByteArray>,
) {
    companion object {
        private const val TAG = "BLEManager"
        private const val RSSI_EMA_ALPHA = 0.35f
        private const val SIGHTING_STALE_MS = 12_000L
        private const val SIGHTING_EMIT_RADAR_MS = 110L
        private const val SIGHTING_EMIT_IDLE_MS = 1_200L
        private const val MAX_REJECTED_MACS = 512
        private const val MAX_RPAS_PER_DEVICE = 8

        // Not instance properties: the checker started in init could read them before they are set, and with
        // a zero delay it would never stop spinning.
        // How recent a packet must be to act on it: lid state, automatic takeover
        private val timeoutDuration = 5.seconds

        // Android batches scan results with the screen off, so gaps over 5 s are normal while the AirPods are still here
        private val availabilityTimeout = 12.seconds

        @SuppressLint("GetInstance")
        private val aesCipher = ThreadLocal.withInitial {
            Cipher.getInstance("AES/ECB/NoPadding")
        }
    }

    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        context.getSystemService(BluetoothManager::class.java)?.adapter
    }

    @Volatile
    private var irkSnapshot: Map<MacAddress, ByteArray> = irkMap.toMap()

    @Volatile
    private var encKeySpecSnapshot: Map<MacAddress, SecretKeySpec> = encKeyMap.mapValues { SecretKeySpec(it.value, "AES") }

    private val internalSightings = ConcurrentHashMap<MacAddress, BleSighting>()
    private val lastSightingEmitMs = ConcurrentHashMap<MacAddress, Long>()
    private val internalGenericSightings = ConcurrentHashMap<String, GenericAppleSighting>()
    private val lastGenericEmitMs = ConcurrentHashMap<String, Long>()

    private val rpasByPublicMac = ConcurrentHashMap<MacAddress, MutableSet<MacAddress>>()
    private val rejectedRandomMac = ConcurrentHashMap.newKeySet<MacAddress>()

    private var retryScanJob: Job? = null

    // Strictly tracks bud advertisements for proximity/availability timeouts
    private val lastSeenMap = ConcurrentHashMap<MacAddress, Long>()
    private var connectionTimeoutJob: Job? = null

    private val _sightings = MutableStateFlow<Map<MacAddress, BleSighting>>(emptyMap())
    val sightings: StateFlow<Map<MacAddress, BleSighting>> = _sightings.asStateFlow()

    private val _genericSightings = MutableStateFlow<Map<String, GenericAppleSighting>>(emptyMap())
    val genericSightings: StateFlow<Map<String, GenericAppleSighting>> = _genericSightings.asStateFlow()

    private val scanLock = Any()

    @Volatile
    private var radarBoostEnabled: Boolean = false
    @Volatile
    private var desiredStarted: Boolean = false
    @Volatile
    private var isScanning: Boolean = false

    private var savedScanMode: Int = scanMode
    private var savedReportDelay: Long = reportDelay

    init {
        startTimeoutChecker()
    }

    private fun startTimeoutChecker() {
        connectionTimeoutJob?.cancel()
        connectionTimeoutJob = scope.launch {
            while (isActive) {
                delay(timeoutDuration / 2)
                val nowElapsed = SystemClock.elapsedRealtime()

                getDevices().values.forEach { device ->
                    val lastSeen = lastSeenMap[device.macAddress] ?: 0L
                    if (lastSeen > 0L && nowElapsed - lastSeen > timeoutDuration.inWholeMilliseconds) {
                        when (device) {
                            is AppleDevice -> {
                                if (device.state.value.caseLidOpen) {
                                    device.updateState { it.copy(caseLidOpen = false) }
                                }
                                val silent = nowElapsed - lastSeen > availabilityTimeout.inWholeMilliseconds
                                if (silent) {
                                    device.caseLid.onSilence(device.state.value.componentState.any { it.status == ComponentStatus.IN_CASE })
                                }
                                if (silent &&
                                    device.compareAndSetConnectionState(ConnectionState.AVAILABLE, ConnectionState.DISCONNECTED)
                                ) {
                                    Log.i(
                                        TAG,
                                        "Device ${device.macAddress.toRedactedString()} timed out (no packets received). setting to DISCONNECTED"
                                    )
                                }
                            }
                        }
                    }
                }

                if (internalSightings.isNotEmpty()) {
                    internalSightings.entries.removeIf { (mac, s) ->
                        val stale = nowElapsed - s.lastSeenElapsedMs > SIGHTING_STALE_MS
                        if (stale) lastSightingEmitMs.remove(mac)
                        stale
                    }
                }
                if (internalGenericSightings.isNotEmpty()) {
                    internalGenericSightings.entries.removeIf { (mac, s) ->
                        val stale = nowElapsed - s.lastSeenElapsedMs > SIGHTING_STALE_MS
                        if (stale) lastGenericEmitMs.remove(mac)
                        stale
                    }
                }
                if (_sightings.value.isNotEmpty()) {
                    _sightings.update { current ->
                        val filtered = current.filterValues { nowElapsed - it.lastSeenElapsedMs <= SIGHTING_STALE_MS }
                        if (filtered.size == current.size) current else filtered
                    }
                }
                if (_genericSightings.value.isNotEmpty()) {
                    _genericSightings.update { current ->
                        val filtered = current.filterValues { nowElapsed - it.lastSeenElapsedMs <= SIGHTING_STALE_MS }
                        if (filtered.size == current.size) current else filtered
                    }
                }
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            processScanResult(result)
        }

        override fun onBatchScanResults(results: List<ScanResult?>?) {
            results?.filterNotNull()?.forEach { processScanResult(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            synchronized(scanLock) {
                isScanning = false
                Log.w(TAG, "BLE scan failed with code=$errorCode")
                if (desiredStarted) {
                    scheduleScanRetryLocked()
                }
            }
        }
    }

    private fun scheduleScanRetryLocked() {
        retryScanJob?.cancel()
        retryScanJob = scope.launch {
            delay(5500.milliseconds)
            synchronized(scanLock) {
                if (desiredStarted && !isScanning) {
                    startInternalLocked()
                }
            }
        }
    }

    fun start() {
        synchronized(scanLock) {
            desiredStarted = true
            if (connectionTimeoutJob?.isActive != true) {
                startTimeoutChecker()
            }
            startInternalLocked()
        }
    }

    private fun startInternalLocked() {
        retryScanJob?.cancel()
        retryScanJob = null
        if (isScanning) return

        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "BLUETOOTH_SCAN not granted; skipping BLE scan start")
            isScanning = false
            return
        }

        val bleScanner = bluetoothAdapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (bleScanner == null) {
            Log.w(TAG, "error starting BLE scanner: Bluetooth disabled or scanner unavailable")
            isScanning = false
            return
        }

        val effectiveMode = if (radarBoostEnabled) ScanSettings.SCAN_MODE_LOW_LATENCY else scanMode
        val effectiveDelay = if (radarBoostEnabled) 0L else reportDelay

        val scanSettings = ScanSettings.Builder()
            .setScanMode(effectiveMode)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
            .setLegacy(false)
            .setReportDelay(effectiveDelay)
            .build()

        val budsFilter = ScanFilter.Builder()
            .setManufacturerData(
                0x004C,
                byteArrayOf(0x07, 0x00, 0x01),
                byteArrayOf(0xFF.toByte(), 0x00, 0xFF.toByte())
            )
            .build()

        val chargingCaseFilter = ScanFilter.Builder()
            .setManufacturerData(
                0x004C,
                byteArrayOf(0x07, 0x00, 0x06),
                byteArrayOf(0xFF.toByte(), 0x00, 0xFF.toByte())
            )
            .build()

        val filters = if (radarBoostEnabled) {
            val findMyFilter = ScanFilter.Builder()
                .setManufacturerData(
                    0x004C,
                    byteArrayOf(0x12),
                    byteArrayOf(0xFF.toByte())
                )
                .build()
            val nearbyInfoFilter = ScanFilter.Builder()
                .setManufacturerData(
                    0x004C,
                    byteArrayOf(0x10),
                    byteArrayOf(0xFF.toByte())
                )
                .build()
            listOf(budsFilter, chargingCaseFilter, findMyFilter, nearbyInfoFilter)
        } else {
            listOf(budsFilter, chargingCaseFilter)
        }

        try {
            bleScanner.startScan(filters, scanSettings, scanCallback)
            isScanning = true
            Log.i(TAG, "started BLE scan: mode=$effectiveMode, delay=$effectiveDelay, radarBoost=$radarBoostEnabled")
        } catch (e: SecurityException) {
            isScanning = false
            Log.w(TAG, "BLE scan blocked by permission: ${e.message}")
            return
        } catch (e: Exception) {
            isScanning = false
            Log.e(TAG, "error starting BLE scan: ${e.message}")
            if (desiredStarted) {
                scheduleScanRetryLocked()
            }
            return
        }
    }

    fun stop(cancelTimeoutChecker: Boolean = true) {
        synchronized(scanLock) {
            stopLocked(cancelTimeoutChecker)
        }
    }

    private fun stopLocked(cancelTimeoutChecker: Boolean) {
        if (cancelTimeoutChecker) {
            desiredStarted = false
            connectionTimeoutJob?.cancel()
            connectionTimeoutJob = null
        }
        retryScanJob?.cancel()
        retryScanJob = null
        isScanning = false
        val bleScanner = bluetoothAdapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return
        try {
            bleScanner.stopScan(scanCallback)
            Log.i(TAG, "stopped BLE scan")
        } catch (e: Exception) {
            Log.e(TAG, "error stopping BLE scan", e)
        }
    }

    fun setRadarBoost(enabled: Boolean) {
        synchronized(scanLock) {
            if (radarBoostEnabled == enabled) return
            radarBoostEnabled = enabled
            if (enabled) {
                savedScanMode = scanMode
                savedReportDelay = reportDelay
                rejectedRandomMac.clear()
            } else {
                scanMode = savedScanMode
                reportDelay = savedReportDelay
                internalGenericSightings.clear()
                lastGenericEmitMs.clear()
                _genericSightings.value = emptyMap()
            }
            if (desiredStarted) {
                stopLocked(cancelTimeoutChecker = false)
                startInternalLocked()
            }
        }
    }

    fun updateIrkMap(irkMap: Map<MacAddress, ByteArray>) {
        this.irkSnapshot = irkMap.toMap()
        rejectedRandomMac.clear()
    }

    fun updateEncKeyMap(encKeyMap: Map<MacAddress, ByteArray>) {
        this.encKeySpecSnapshot = encKeyMap.mapValues { SecretKeySpec(it.value, "AES") }
        rejectedRandomMac.clear()
    }

    fun updateScanMode(scanMode: Int) {
        synchronized(scanLock) {
            this.scanMode = scanMode
            this.savedScanMode = scanMode
            if (!radarBoostEnabled && desiredStarted) {
                stopLocked(cancelTimeoutChecker = false)
                startInternalLocked()
            }
        }
    }

    fun updateReportDelay(reportDelay: Long) {
        synchronized(scanLock) {
            this.reportDelay = reportDelay
            this.savedReportDelay = reportDelay
            if (!radarBoostEnabled && desiredStarted) {
                stopLocked(cancelTimeoutChecker = false)
                startInternalLocked()
            }
        }
    }

    private fun rejectMac(mac: MacAddress) {
        if (rejectedRandomMac.size >= MAX_REJECTED_MACS) {
            rejectedRandomMac.clear()
        }
        rejectedRandomMac.add(mac)
    }

    private fun recordSighting(publicMac: MacAddress, bleMac: MacAddress, rssi: Int, isCase: Boolean, modelId: Int?) {
        val nowElapsed = SystemClock.elapsedRealtime()
        val prev = internalSightings[publicMac]
        val smoothed = if (prev != null && nowElapsed - prev.lastSeenElapsedMs < 5_000L) {
            prev.smoothedRssi + RSSI_EMA_ALPHA * (rssi - prev.smoothedRssi)
        } else {
            rssi.toFloat()
        }
        val updated = BleSighting(
            publicMac = publicMac,
            bleMac = bleMac,
            rssi = rssi,
            smoothedRssi = smoothed,
            lastSeenElapsedMs = nowElapsed,
            isCase = isCase,
            modelId = modelId ?: prev?.modelId
        )
        internalSightings[publicMac] = updated

        val minInterval = if (radarBoostEnabled) SIGHTING_EMIT_RADAR_MS else SIGHTING_EMIT_IDLE_MS
        val lastEmit = lastSightingEmitMs[publicMac] ?: 0L
        if (prev == null || nowElapsed - lastEmit >= minInterval) {
            lastSightingEmitMs[publicMac] = nowElapsed
            _sightings.update { it + (publicMac to updated) }
        }
    }

    private fun recordGenericSighting(bleMac: String, rssi: Int, isCase: Boolean, modelId: Int?) {
        if (!radarBoostEnabled) return
        val nowElapsed = SystemClock.elapsedRealtime()
        val prev = internalGenericSightings[bleMac]
        val smoothed = if (prev != null && nowElapsed - prev.lastSeenElapsedMs < 5_000L) {
            prev.smoothedRssi + RSSI_EMA_ALPHA * (rssi - prev.smoothedRssi)
        } else {
            rssi.toFloat()
        }
        val updated = GenericAppleSighting(
            bleMac = bleMac,
            rssi = rssi,
            smoothedRssi = smoothed,
            lastSeenElapsedMs = nowElapsed,
            isCase = isCase,
            modelId = modelId ?: prev?.modelId
        )
        internalGenericSightings[bleMac] = updated

        val lastEmit = lastGenericEmitMs[bleMac] ?: 0L
        if (prev == null || nowElapsed - lastEmit >= SIGHTING_EMIT_RADAR_MS) {
            lastGenericEmitMs[bleMac] = nowElapsed
            _genericSightings.update { it + (bleMac to updated) }
        }
    }

    private fun processScanResult(result: ScanResult) {
        val macAddress = MacAddress(result.device.address)
        val rssi = result.rssi
        val manufacturerData = result.scanRecord?.getManufacturerSpecificData(0x004C) ?: return

        val firstByte = manufacturerData.getOrNull(0)?.toInt()?.and(0xFF) ?: return
        val isProximityPairing = firstByte == 0x07
        val isFindMyBeacon = firstByte == 0x12
        val isCaseAdvert = isProximityPairing && manufacturerData.size >= 3 && manufacturerData[2] == 0x06.toByte()
        val parsedModelId = if (isProximityPairing && !isCaseAdvert && manufacturerData.size >= 5) {
            ((manufacturerData[3].toInt() and 0xFF) shl 8) or (manufacturerData[4].toInt() and 0xFF)
        } else null

        // Case adverts rotate independently and should be checked before rejectedRandomMac filter
        if (isCaseAdvert && handleAppleCaseAdvertisement(macAddress, manufacturerData, rssi)) {
            return
        }

        if (!rejectedRandomMac.contains(macAddress)) {
            val deviceMac = resolveDeviceMac(macAddress)
            if (deviceMac != null) {
                if (isProximityPairing) {
                    handleResolvedAppleBudsAdvertisement(deviceMac, macAddress, manufacturerData, rssi)
                } else if (radarBoostEnabled) {
                    recordSighting(deviceMac, macAddress, rssi, isCase = isFindMyBeacon, modelId = parsedModelId)
                }
                return
            }
            rejectMac(macAddress)
        }

        // Unverified nearby fallback ONLY for AirPods proximity pairing (0x07) or Find My (0x12) beacons during active radar search
        if (radarBoostEnabled && (isProximityPairing || isFindMyBeacon)) {
            recordGenericSighting(macAddress.value, rssi, isCaseAdvert || isFindMyBeacon, parsedModelId)
        }
    }

    private fun resolveDeviceMac(bleMac: MacAddress): MacAddress? {
        val devices = getDevices()
        var deviceMac: MacAddress? = devices[bleMac]?.macAddress

        if (deviceMac == null) {
            for ((address, addresses) in rpasByPublicMac) {
                if (addresses.contains(bleMac)) {
                    deviceMac = address
                    break
                }
            }
        }

        if (deviceMac == null) {
            for ((macAddress, irk) in irkSnapshot) {
                if (verifyRPA(bleMac.value, irk)) {
                    Log.i(TAG, "new RPA verified for device ${macAddress.toRedactedString()}")
                    deviceMac = macAddress
                    val set = rpasByPublicMac.computeIfAbsent(macAddress) { ConcurrentHashMap.newKeySet() }
                    if (set.size >= MAX_RPAS_PER_DEVICE) set.clear()
                    set.add(bleMac)
                    break
                }
            }
        }

        if (deviceMac == null) {
            rejectMac(bleMac)
        }

        return deviceMac?.let { devices[it]?.macAddress }
    }

    @Suppress("unused", "UnusedVariable")
    private fun handleResolvedAppleBudsAdvertisement(
        publicMac: MacAddress,
        bleMac: MacAddress,
        data: ByteArray,
        rssi: Int
    ) {
        if (data.size < 16) return
        val nowElapsed = SystemClock.elapsedRealtime()
        lastSeenMap[publicMac] = nowElapsed
        val modelId = if (data.size >= 5) ((data[3].toInt() and 0xFF) shl 8) or (data[4].toInt() and 0xFF) else null
        recordSighting(publicMac, bleMac, rssi, isCase = false, modelId = modelId)

        val keySpec = encKeySpecSnapshot[publicMac] ?: return
        val plaintext = try {
            val cipher = aesCipher.get()!!
            cipher.init(Cipher.DECRYPT_MODE, keySpec)
            cipher.doFinal(data, data.size - 16, 16)
        } catch (_: Exception) {
            Log.e(TAG, "error decrypting data for device ${publicMac.toRedactedString()}")
            return
        }

        if (plaintext == null || data.size <= 10) {
            Log.e(TAG, "decrypted data invalid for device ${publicMac.toRedactedString()}")
            return
        }

        val status = data[5].toInt() and 0xFF
        val lid = data[8].toInt() and 0xFF
        val color = DeviceColor.fromProximity(data[9])
        val state = AccessoryState.fromProximity(data[10])

        val primaryLeft = ((status shr 5) and 0x01) == 1
        val thisInCase = ((status shr 6) and 0x01) == 1
        val xorFactor = primaryLeft xor thisInCase

        val isLeftInEar = if (xorFactor) (status and 0x08) != 0 else (status and 0x02) != 0
        val isRightInEar = if (xorFactor) (status and 0x02) != 0 else (status and 0x08) != 0

        val isFlipped = !primaryLeft

        val leftByteIndex = if (isFlipped) 2 else 1
        val rightByteIndex = if (isFlipped) 1 else 2

        val batteries = buildSet {
            for ((component, index) in listOf(
                BatteryComponent.CASE to 3,
                BatteryComponent.LEFT to leftByteIndex,
                BatteryComponent.RIGHT to rightByteIndex
            )) {
                val raw = plaintext[index].toInt() and 0xFF
                if (raw == 0xFF) continue
                val level = raw and 0x7F
                if (level > 100) continue
                val charging = raw and 0x80 != 0
                add(
                    Battery(
                        component = component,
                        level = level,
                        status = if (charging) BatteryStatus.CHARGING else BatteryStatus.NOT_CHARGING,
                        source = BatterySource.BUDS_ADVERT,
                        timestamp = System.currentTimeMillis()
                    )
                )
            }
        }

        val caseCanBeOpen = (!isLeftInEar || !isRightInEar) && batteries.any { it.status == BatteryStatus.CHARGING || it.status == BatteryStatus.OPTIMIZED_CHARGING }
        val lidOpen = ((lid shr 3) and 0x01) == 0 && caseCanBeOpen

        val device = (getDevices()[publicMac] as? AppleDevice)

        if (device != null) {
            val previousState = device.state.value

            val updates = batteries.associateBy { it.component }
            val merged = mergeBattery(previousState, updates)
            val batteryChanged = !previousState.battery.hasSameState(merged)

            val anyBudChargingInCase = batteries.any {
                (it.component == BatteryComponent.LEFT || it.component == BatteryComponent.RIGHT) &&
                    (it.status == BatteryStatus.CHARGING || it.status == BatteryStatus.OPTIMIZED_CHARGING)
            }

            val newPrimary = if (primaryLeft) DeviceComponent.LEFT else DeviceComponent.RIGHT
            val primaryChanged = previousState.primaryComponent != newPrimary && !anyBudChargingInCase
            val stateChanged = previousState.state != state
            val lidChanged = previousState.caseLidOpen != lidOpen
            val caseOpened = device.caseLid.onAdvert(lidClosed = ((lid shr 3) and 0x01) == 1, budInCase = anyBudChargingInCase)
            if (caseOpened) Log.i(TAG, "The case was opened")

            if (device.metadata.value.color != color) {
                device.updateMetadata {
                    it.copy(color = color)
                }
            }

            device.compareAndSetConnectionState(ConnectionState.DISCONNECTED, ConnectionState.AVAILABLE)

            val newComponentState = if (device.connectionState.value != ConnectionState.CONNECTED) {
                val leftCharging = batteries.any { it.component == BatteryComponent.LEFT && it.status == BatteryStatus.CHARGING }
                val rightCharging = batteries.any { it.component == BatteryComponent.RIGHT && it.status == BatteryStatus.CHARGING }
                setOf(
                    DeviceComponentState(
                        component = DeviceComponent.LEFT,
                        status = if (isLeftInEar) ComponentStatus.IN_EAR else if (leftCharging) ComponentStatus.IN_CASE else ComponentStatus.OUT_OF_EAR
                    ),
                    DeviceComponentState(
                        component = DeviceComponent.RIGHT,
                        status = if (isRightInEar) ComponentStatus.IN_EAR else if (rightCharging) ComponentStatus.IN_CASE else ComponentStatus.OUT_OF_EAR
                    )
                )
            } else null
            val componentChanged = newComponentState != null && previousState.componentState != newComponentState

            // Batch all real changes into ONE StateFlow emission (zero churn on identical BLE packets!)
            if (batteryChanged || primaryChanged || stateChanged || lidChanged || componentChanged || caseOpened) {
                device.updateState { appleState ->
                    appleState.copy(
                        battery = if (batteryChanged) mergeBattery(appleState, updates) else appleState.battery,
                        primaryComponent = if (primaryChanged) newPrimary else appleState.primaryComponent,
                        state = if (stateChanged) state else appleState.state,
                        caseLidOpen = if (lidChanged) lidOpen else appleState.caseLidOpen,
                        caseOpenings = if (caseOpened) appleState.caseOpenings + 1 else appleState.caseOpenings,
                        // Once the AACP session is live, ear state comes only from it
                        componentState = if (componentChanged && !appleState.hasReceivedAacpPacket) newComponentState else appleState.componentState
                    )
                }
                if (batteryChanged) {
                    Log.d(TAG, "battery changed for ${device.macAddress.toRedactedString()}: ${merged.format()}")
                }
                if (primaryChanged) {
                    Log.d(TAG, "primary component changed for ${device.macAddress.toRedactedString()}: $newPrimary")
                }
                if (stateChanged) {
                    Log.d(TAG, "state changed for ${device.macAddress.toRedactedString()}: $state")
                }
                if (lidChanged) {
                    Log.d(TAG, "case lid open changed for ${device.macAddress.toRedactedString()}: $lidOpen")
                }
            }
        }
    }

    // Live AACP readings of the buds win over BLE adverts, which can be older
    private fun mergeBattery(
        state: AppleState,
        updates: Map<BatteryComponent, Battery>
    ): Set<Battery> {
        val accepted = updates.filterKeys { component ->
            !state.hasReceivedAacpPacket || component == BatteryComponent.CASE || state.battery.none {
                it.component == component &&
                    it.source == BatterySource.AACP &&
                    it.level in 1..100 &&
                    it.status != BatteryStatus.DISCONNECTED
            }
        }
        return (state.battery.filterNot { it.component in accepted } + accepted.values).toSet()
    }

    private fun handleAppleCaseAdvertisement(caseMac: MacAddress, data: ByteArray, rssi: Int): Boolean {
        var offset = 0
        while (offset + 2 <= data.size) {
            val kind = data[offset].toInt() and 0xFF
            val rawLength = data[offset + 1].toInt() and 0xFF
            val length = rawLength and 0x1F
            val payloadStart = offset + 2
            val payloadEnd = payloadStart + length

            if (payloadEnd > data.size) break

            if (kind == 0x07 && length >= 17 && data[payloadStart] == 0x06.toByte()) {
                for ((publicMac, keySpec) in encKeySpecSnapshot) {
                    val plaintext = try {
                        val cipher = aesCipher.get()!!
                        cipher.init(Cipher.DECRYPT_MODE, keySpec)
                        cipher.doFinal(data, payloadStart + 1, 16)
                    } catch (_: Exception) {
                        continue
                    }

                    if (!isValidCasePlaintext(plaintext)) continue

                    // Record radar sighting without polluting buds lastSeenMap used for ProxConnect
                    recordSighting(publicMac, caseMac, rssi, isCase = true, modelId = null)
                    rejectedRandomMac.remove(caseMac)

                    val batteries = buildSet {
                        for ((component, index) in listOf(
                            BatteryComponent.CASE to 3,
                            BatteryComponent.LEFT to 4,
                            BatteryComponent.RIGHT to 5
                        )) {
                            val raw = plaintext[index].toInt() and 0xFF
                            if (raw == 0xFF) continue
                            val charging = raw and 0x80 != 0
                            add(
                                Battery(
                                    component,
                                    raw and 0x7F,
                                    if (charging) BatteryStatus.CHARGING else BatteryStatus.NOT_CHARGING,
                                    BatterySource.CASE_ADVERT,
                                    System.currentTimeMillis()
                                )
                            )
                        }
                    }

                    if (batteries.isNotEmpty()) {
                        val device = (getDevices()[publicMac] as? AppleDevice) ?: continue
                        val previousState = device.state.value

                        val updates = batteries.associateBy { it.component }
                        val merged = mergeBattery(previousState, updates)

                        if (!previousState.battery.hasSameState(merged)) {
                            device.updateState { state ->
                                state.copy(
                                    battery = mergeBattery(state, updates)
                                )
                            }
                            Log.d(
                                TAG,
                                "battery changed for ${device.macAddress.toRedactedString()} from case: ${merged.format()}"
                            )
                        }
                    }

                    return true
                }
            }
            offset = payloadEnd
        }
        return false
    }

    private fun isValidCasePlaintext(pt: ByteArray): Boolean {
        if (pt.size != 16) return false
        if (pt[1] != 0x20.toByte() || pt[15] != 0.toByte()) return false
        return (3..5).all { index ->
            val battery = pt[index].toInt() and 0xFF
            battery == 0xFF || (battery and 0x7F) <= 100
        }
    }

    /** True if the device has been heard within the last few seconds. */
    fun isNearby(macAddress: MacAddress): Boolean {
        val lastSeen = lastSeenMap[macAddress] ?: return false
        return SystemClock.elapsedRealtime() - lastSeen <= timeoutDuration.inWholeMilliseconds
    }

    fun getCandidateDevicesForProxConnect(): List<Pair<AppleDevice, AccessoryState>> {
        val now = SystemClock.elapsedRealtime()
        return getDevices().values
            .filterIsInstance<AppleDevice>()
            .mapNotNull { device ->
                val lastSeen = lastSeenMap[device.macAddress] ?: return@mapNotNull null
                val accState = device.state.value.state

                val isFresh = (now - lastSeen) <= timeoutDuration.inWholeMilliseconds
                val isNotConnectedLocally = device.connectionState.value != ConnectionState.CONNECTED &&
                    device.connectionState.value != ConnectionState.CONNECTING
                val hasBudInEar = device.state.value.componentState.any { it.status == ComponentStatus.IN_EAR }

                if (isFresh && isNotConnectedLocally && hasBudInEar && !device.autoConnectPaused) {
                    device to accState
                } else {
                    null
                }
            }
    }
}
