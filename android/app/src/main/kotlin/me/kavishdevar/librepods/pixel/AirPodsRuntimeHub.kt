package me.kavishdevar.librepods.pixel

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.bluetooth.ble.BleSighting
import me.kavishdevar.librepods.core.bluetooth.ble.GenericAppleSighting
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.AppleState
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatteryStatus
import me.kavishdevar.librepods.core.devices.ComponentStatus
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.core.devices.Device
import me.kavishdevar.librepods.core.devices.DeviceComponent
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.services.AirPodsQSService
import me.kavishdevar.librepods.services.LibrePodsService
import me.kavishdevar.librepods.services.qs.AirPodsBatteryTileService
import me.kavishdevar.librepods.services.qs.AirPodsConversationTileService
import me.kavishdevar.librepods.services.qs.AirPodsCycleModeTileService
import me.kavishdevar.librepods.services.qs.AirPodsFindTileService
import me.kavishdevar.librepods.services.qs.AirPodsHearingProtectionTileService
import me.kavishdevar.librepods.services.qs.AirPodsTakeoverTileService
import me.kavishdevar.librepods.services.qs.ReactiveAirPodsTileService
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.sin

object AirPodsRuntimeHub {
    private const val TAG = "AirPodsRuntimeHub"
    private const val PENDING_COMMAND_TTL_MS = 15_000L
    private val AACP_UUID = ParcelUuid.fromString("74ec2172-0bad-4d01-8f77-997b2be0722a")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _service = MutableStateFlow<LibrePodsService?>(null)
    val service: StateFlow<LibrePodsService?> = _service.asStateFlow()

    private val _devices = MutableStateFlow<Map<MacAddress, Device<*, *, *>>>(emptyMap())
    val devices: StateFlow<Map<MacAddress, Device<*, *, *>>> = _devices.asStateFlow()

    private val _bleSightings = MutableStateFlow<Map<MacAddress, BleSighting>>(emptyMap())
    val bleSightings: StateFlow<Map<MacAddress, BleSighting>> = _bleSightings.asStateFlow()

    private val _genericBleSightings = MutableStateFlow<Map<String, GenericAppleSighting>>(emptyMap())
    val genericBleSightings: StateFlow<Map<String, GenericAppleSighting>> = _genericBleSightings.asStateFlow()

    private val _isChimePlaying = MutableStateFlow(false)
    val isChimePlaying: StateFlow<Boolean> = _isChimePlaying.asStateFlow()

    private val tileRefreshPending = AtomicBoolean(false)
    private val activeTiles = CopyOnWriteArraySet<ReactiveAirPodsTileService>()
    private val chimeGeneration = AtomicLong(0L)
    private val lastServiceKickElapsedMs = AtomicLong(0L)
    @Volatile
    private var desiredRadarBoost = false
    @Volatile
    private var activeChimeTrack: AudioTrack? = null

    private var chimeJob: Job? = null
    private var radarBoostOffJob: Job? = null
    private var devicesMirrorJob: Job? = null
    private var sightingsMirrorJob: Job? = null
    private var genericSightingsMirrorJob: Job? = null

    fun attachService(
        service: LibrePodsService,
        devicesFlow: StateFlow<Map<MacAddress, Device<*, *, *>>>,
        sightingsFlow: StateFlow<Map<MacAddress, BleSighting>>,
        genericSightingsFlow: StateFlow<Map<String, GenericAppleSighting>>
    ) {
        _service.value = service
        // Synchronously seed snapshots so cold-start onStartCommand actions never see empty maps
        _devices.value = devicesFlow.value
        _bleSightings.value = sightingsFlow.value
        _genericBleSightings.value = genericSightingsFlow.value

        if (desiredRadarBoost) {
            service.setRadarBoost(true)
        }

        devicesMirrorJob?.cancel()
        sightingsMirrorJob?.cancel()
        genericSightingsMirrorJob?.cancel()

        devicesMirrorJob = scope.launch {
            devicesFlow.collect { map ->
                _devices.value = map
                requestAllTilesUpdate(service)
            }
        }
        sightingsMirrorJob = scope.launch {
            sightingsFlow.collect { map ->
                _bleSightings.value = map
            }
        }
        genericSightingsMirrorJob = scope.launch {
            genericSightingsFlow.collect { map ->
                _genericBleSightings.value = map
            }
        }
    }

    fun detachService(service: LibrePodsService) {
        if (_service.value === service) {
            devicesMirrorJob?.cancel()
            sightingsMirrorJob?.cancel()
            genericSightingsMirrorJob?.cancel()
            _service.value = null
            _devices.value = emptyMap()
            _bleSightings.value = emptyMap()
            _genericBleSightings.value = emptyMap()
        }
    }

    fun setRadarBoost(enabled: Boolean) {
        if (enabled) {
            radarBoostOffJob?.cancel()
            radarBoostOffJob = null
            desiredRadarBoost = true
            _service.value?.setRadarBoost(true)
        } else {
            radarBoostOffJob?.cancel()
            radarBoostOffJob = scope.launch {
                delay(1500L)
                desiredRadarBoost = false
                _service.value?.setRadarBoost(false)
            }
        }
    }

    fun primaryAppleDevice(preferredMac: MacAddress? = null): AppleDevice? {
        val all = _devices.value
        if (preferredMac != null) {
            (all[preferredMac] as? AppleDevice)?.let { return it }
        }
        val appleDevices = all.values.filterIsInstance<AppleDevice>()
        return appleDevices.firstOrNull { it.connectionState.value == ConnectionState.CONNECTED }
            ?: appleDevices.firstOrNull { it.connectionState.value == ConnectionState.AVAILABLE }
            ?: appleDevices.firstOrNull { it.connectionState.value == ConnectionState.CONNECTING }
            ?: appleDevices.firstOrNull()
    }

    @SuppressLint("MissingPermission")
    fun findAnyBondedAppleDevice(context: Context): BluetoothDevice? {
        return try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
            val bonded = adapter.bondedDevices ?: return null
            bonded.firstOrNull { dev ->
                dev.uuids?.contains(AACP_UUID) == true ||
                    dev.name?.contains("AirPods", ignoreCase = true) == true
            }
        } catch (_: Exception) {
            null
        }
    }

    fun currentListeningMode(device: AppleDevice): Int {
        return device.state.value.controlStates[ControlCommandIdentifier.LISTENING_MODE]
            ?.getOrNull(0)?.toInt() ?: 3
    }

    fun isOffModeAllowed(device: AppleDevice): Boolean {
        return device.state.value.controlStates[ControlCommandIdentifier.ALLOW_OFF_OPTION]
            ?.getOrNull(0)?.toInt() == 1
    }

    fun isConversationAwarenessEnabled(device: AppleDevice): Boolean {
        return device.state.value.controlStates[ControlCommandIdentifier.CONVERSATION_DETECT_CONFIG]
            ?.getOrNull(0) == 0x01.toByte()
    }

    fun isHearingProtectionEnabled(device: AppleDevice): Boolean {
        return device.state.value.controlStates[ControlCommandIdentifier.PPE_TOGGLE_CONFIG]
            ?.getOrNull(0)?.toInt() == 1
    }

    private var pendingCommandJob: Job? = null

    /**
     * Runs [command] now, or as soon as the AACP session is ready within [PENDING_COMMAND_TTL_MS].
     * Only the latest tap is kept. Without a running service [startService] is used instead.
     */
    private fun runOrQueue(
        context: Context,
        mac: MacAddress?,
        fromService: Boolean,
        command: (AppleDevice) -> Unit,
        startService: () -> Unit
    ) {
        val device = primaryAppleDevice(mac)
        if (device == null) {
            if (!fromService && _service.value == null) startService()
            return
        }
        synchronized(this) {
            pendingCommandJob?.cancel()
            pendingCommandJob = null
            if (device.connectionState.value == ConnectionState.CONNECTED) {
                scope.launch {
                    command(device)
                    requestAllTilesUpdate(context, immediate = true)
                }
            } else {
                pendingCommandJob = scope.launch {
                    withTimeoutOrNull(PENDING_COMMAND_TTL_MS) {
                        combine(device.connectionState, device.state) { connection, state ->
                            connection == ConnectionState.CONNECTED && state.hasReceivedAacpPacket
                        }.first { it }
                        delay(600L) // let the AirPods report their current modes first
                        command(device)
                        requestAllTilesUpdate(context, immediate = true)
                    }
                }
            }
        }
    }

    fun setListeningMode(
        context: Context,
        modeValue: Int,
        mac: MacAddress? = null,
        fromService: Boolean = false
    ) = runOrQueue(
        context, mac, fromService,
        command = { device ->
            if (modeValue == 1 && !isOffModeAllowed(device)) {
                Log.w(TAG, "Ignoring Off listening mode request because ALLOW_OFF_OPTION is disabled")
            } else {
                device.setControlCommand(ControlCommandIdentifier.LISTENING_MODE, modeValue)
            }
        },
        startService = {
            dispatchServiceAction(context, LibrePodsIntents.ACTION_SET_ANC_MODE) {
                putExtra(LibrePodsIntents.Extras.ANC_MODE, modeValue)
                mac?.let { putExtra(LibrePodsIntents.Extras.MAC_ADDRESS, it.value) }
            }
        }
    )

    fun cycleListeningMode(
        context: Context,
        mac: MacAddress? = null,
        fromService: Boolean = false
    ) = runOrQueue(
        context, mac, fromService,
        command = { it.cycleListeningMode() },
        startService = {
            dispatchServiceAction(context, LibrePodsIntents.ACTION_CYCLE_ANC_MODE) {
                mac?.let { putExtra(LibrePodsIntents.Extras.MAC_ADDRESS, it.value) }
            }
        }
    )

    fun setAdaptiveStrength(context: Context, strength: Int, mac: MacAddress? = null) {
        val device = primaryAppleDevice(mac) ?: return
        if (device.connectionState.value == ConnectionState.CONNECTED) {
            scope.launch {
                device.setControlCommand(ControlCommandIdentifier.AUTO_ANC_STRENGTH, strength.coerceIn(0, 100))
            }
        }
    }

    fun toggleConversationAwareness(
        context: Context,
        mac: MacAddress? = null,
        fromService: Boolean = false
    ) = runOrQueue(
        context, mac, fromService,
        command = {
            it.setControlCommand(
                ControlCommandIdentifier.CONVERSATION_DETECT_CONFIG,
                !isConversationAwarenessEnabled(it)
            )
        },
        startService = {
            dispatchServiceAction(context, LibrePodsIntents.ACTION_TOGGLE_CONVERSATION_AWARENESS) {
                mac?.let { putExtra(LibrePodsIntents.Extras.MAC_ADDRESS, it.value) }
            }
        }
    )

    fun toggleHearingProtection(
        context: Context,
        mac: MacAddress? = null,
        fromService: Boolean = false
    ) = runOrQueue(
        context, mac, fromService,
        command = {
            it.setControlCommand(ControlCommandIdentifier.PPE_TOGGLE_CONFIG, !isHearingProtectionEnabled(it))
        },
        startService = {
            dispatchServiceAction(context, LibrePodsIntents.ACTION_TOGGLE_HEARING_PROTECTION) {
                mac?.let { putExtra(LibrePodsIntents.Extras.MAC_ADDRESS, it.value) }
            }
        }
    )

    fun applyPreset(
        context: Context,
        preset: ListeningPreset,
        mac: MacAddress? = null,
        fromService: Boolean = false
    ) {
        PixelPrefsRepository.getInstance(context).update { it.copy(activePresetId = preset.id) }
        runOrQueue(
            context, mac, fromService,
            command = { device ->
                device.setControlCommand(ControlCommandIdentifier.LISTENING_MODE, preset.listeningMode)
                preset.adaptiveStrength?.let {
                    device.setControlCommand(ControlCommandIdentifier.AUTO_ANC_STRENGTH, it)
                }
                preset.conversationAwareness?.let {
                    device.setControlCommand(ControlCommandIdentifier.CONVERSATION_DETECT_CONFIG, it)
                }
            },
            startService = {
                dispatchServiceAction(context, LibrePodsIntents.ACTION_APPLY_PRESET) {
                    putExtra(LibrePodsIntents.Extras.PRESET_ID, preset.id)
                    mac?.let { putExtra(LibrePodsIntents.Extras.MAC_ADDRESS, it.value) }
                }
            }
        )
    }

    fun connectOrTakeover(
        context: Context,
        mac: MacAddress? = null,
        fromService: Boolean = false
    ) {
        val device = primaryAppleDevice(mac)
        if (device != null) {
            scope.launch {
                device.connect()
                device.enableAudio()
                device.connectA2dp()
                requestAllTilesUpdate(context)
            }
        } else if (!fromService && _service.value == null) {
            dispatchServiceAction(context, LibrePodsIntents.ACTION_TAKEOVER) {
                mac?.let { putExtra(LibrePodsIntents.Extras.MAC_ADDRESS, it.value) }
            }
        }
    }

    fun modeShortLabel(context: Context, modeValue: Int): String = when (modeValue) {
        1 -> context.getString(R.string.qs_mode_off_short)
        2 -> context.getString(R.string.qs_mode_anc_short)
        3 -> context.getString(R.string.qs_mode_transparency_short)
        4 -> context.getString(R.string.qs_mode_adaptive_short)
        else -> context.getString(R.string.app_name)
    }

    fun modeIconRes(modeValue: Int): Int = when (modeValue) {
        1 -> R.drawable.ic_qs_off
        2 -> R.drawable.ic_qs_anc
        3 -> R.drawable.ic_qs_transparency
        4 -> R.drawable.ic_qs_adaptive
        else -> R.drawable.ic_airpods
    }

    fun formatCompactBattery(context: Context, batteries: Set<Battery>): String {
        if (batteries.isEmpty()) return ""
        val lPrefix = context.getString(R.string.battery_prefix_left)
        val rPrefix = context.getString(R.string.battery_prefix_right)
        val cPrefix = context.getString(R.string.battery_prefix_case)

        fun Battery.isValidLive(): Boolean = level in 1..100 && status != BatteryStatus.DISCONNECTED
        fun Battery.isValidCase(): Boolean = level in 1..100

        val parts = buildList {
            batteries.find { it.component == BatteryComponent.LEFT }?.takeIf { it.isValidLive() }?.let {
                val bolt = if (it.isChargingNow()) "⚡" else ""
                add("$lPrefix ${it.level}%$bolt")
            }
            batteries.find { it.component == BatteryComponent.RIGHT }?.takeIf { it.isValidLive() }?.let {
                val bolt = if (it.isChargingNow()) "⚡" else ""
                add("$rPrefix ${it.level}%$bolt")
            }
            batteries.find { it.component == BatteryComponent.CASE }?.takeIf { it.isValidCase() }?.let {
                val bolt = if (it.isChargingNow()) "⚡" else ""
                add("$cPrefix ${it.level}%$bolt")
            }
        }
        return parts.joinToString(" · ")
    }

    fun lowestBudBattery(batteries: Set<Battery>): Pair<Int?, Boolean> {
        fun Battery.isValidLive(): Boolean = level in 1..100 && status != BatteryStatus.DISCONNECTED
        val left = batteries.find { it.component == BatteryComponent.LEFT }?.takeIf { it.isValidLive() }
        val right = batteries.find { it.component == BatteryComponent.RIGHT }?.takeIf { it.isValidLive() }
        val caseBat = batteries.find { it.component == BatteryComponent.CASE }?.takeIf { it.isValidLive() }

        val buds = listOfNotNull(left, right)
        val picked = buds.minByOrNull { it.level } ?: caseBat
        return picked?.level to (picked?.isChargingNow() == true)
    }

    private fun Battery.isChargingNow(): Boolean =
        status == BatteryStatus.CHARGING || status == BatteryStatus.OPTIMIZED_CHARGING

    fun registerListeningTile(tile: ReactiveAirPodsTileService) {
        activeTiles.add(tile)
    }

    fun unregisterListeningTile(tile: ReactiveAirPodsTileService) {
        activeTiles.remove(tile)
    }

    fun requestAllTilesUpdate(context: Context, immediate: Boolean = false) {
        val appContext = context.applicationContext
        // Immediately refresh any currently-bound tiles in-process with zero delay
        mainHandler.post {
            activeTiles.forEach { tile ->
                try {
                    tile.refreshFromHub()
                } catch (_: Exception) {}
            }
        }

        val dispatchListeningRequest = {
            val activeTileClasses = listOf(
                AirPodsQSService::class.java,
                AirPodsCycleModeTileService::class.java,
                AirPodsTakeoverTileService::class.java,
                AirPodsBatteryTileService::class.java,
                AirPodsConversationTileService::class.java,
                AirPodsHearingProtectionTileService::class.java,
            )
            activeTileClasses.forEach { cls ->
                try {
                    TileService.requestListeningState(appContext, ComponentName(appContext, cls))
                } catch (e: Exception) {
                    Log.w(TAG, "Failed requesting listening state for ${cls.simpleName}: ${e.message}")
                }
            }
        }

        if (immediate) {
            mainHandler.post { dispatchListeningRequest() }
            return
        }
        if (!tileRefreshPending.compareAndSet(false, true)) return
        mainHandler.postDelayed({
            tileRefreshPending.set(false)
            dispatchListeningRequest()
        }, 80L)
    }

    fun isMediaVolumeMuted(context: Context): Boolean {
        return try {
            val am = context.getSystemService(AudioManager::class.java) ?: return false
            am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        } catch (_: Exception) {
            false
        }
    }

    fun toggleFinderChime(context: Context? = null) {
        if (_isChimePlaying.value) {
            stopFinderChime()
        } else {
            startFinderChime(context)
        }
    }

    fun ensureServiceStartedThrottled(context: Context) {
        if (_service.value != null) return
        val now = SystemClock.elapsedRealtime()
        val prev = lastServiceKickElapsedMs.get()
        if (now - prev < 5_000L) return
        if (!lastServiceKickElapsedMs.compareAndSet(prev, now)) return
        try {
            context.applicationContext.startForegroundService(
                Intent(context.applicationContext, LibrePodsService::class.java)
            )
        } catch (_: Exception) {}
    }

    private fun haltActiveChimeTrack() {
        activeChimeTrack?.let { t ->
            try { t.pause() } catch (_: Exception) {}
            try { t.flush() } catch (_: Exception) {}
            try { t.stop() } catch (_: Exception) {}
        }
    }

    private fun budsInEar(state: AppleState): Set<DeviceComponent> =
        state.componentState.filter { it.status == ComponentStatus.IN_EAR }.map { it.component }.toSet()

    /**
     * Plays the loud finder sound. Refuses to start with a bud in an ear unless the user confirmed it
     * ([allowInEar]), and stops wherever it was started from once a bud is put in or the session ends.
     */
    fun startFinderChime(context: Context? = null, allowInEar: Boolean = false) {
        val device = primaryAppleDevice() ?: return
        if (device.connectionState.value != ConnectionState.CONNECTED) return
        val inEarAtStart = budsInEar(device.state.value)
        if (inEarAtStart.isNotEmpty() && !allowInEar) {
            Log.w(TAG, "Finder chime refused: a bud is in an ear")
            return
        }

        val myGen = chimeGeneration.incrementAndGet()
        val previousJob = chimeJob
        haltActiveChimeTrack()
        previousJob?.cancel()
        _isChimePlaying.value = true

        chimeJob = scope.launch {
            // Wait for any previous track teardown / focus abandon before starting the new stream
            try { previousJob?.join() } catch (_: Exception) {}
            if (!isActive || chimeGeneration.get() != myGen) return@launch

            val guardJob = scope.launch {
                var known = inEarAtStart
                combine(device.connectionState, device.state) { connection, state ->
                    connection to budsInEar(state)
                }.first { (connection, inEar) ->
                    val stop = connection != ConnectionState.CONNECTED || (inEar - known).isNotEmpty()
                    known = inEar
                    stop
                }
                if (chimeGeneration.get() == myGen) stopFinderChime()
            }

            // Continuous 48 kHz STEREO PCM stream with real zero-filled silence frames (no delay() underruns on A2DP!)
            val sampleRate = 48000
            val channels = 2
            val chunkShorts = 1920 // 20 ms stereo slice -> bounded cancellation latency <= 20 ms
            val warmupFrames = (sampleRate * 0.18).toInt()
            val chirpFrames = (sampleRate * 0.18).toInt()
            val interChirpFrames = (sampleRate * 0.08).toInt()
            val cycleGapFrames = (sampleRate * 0.42).toInt()

            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(chirpFrames * channels * 2)
            val bufferBytes = maxOf(minBuf * 2, sampleRate / 4 * channels * 2)

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build()

            val audioManager = context?.applicationContext?.getSystemService(AudioManager::class.java)
            val focusRequest = if (audioManager != null) {
                AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .build()
            } else null

            val track = try {
                AudioTrack.Builder()
                    .apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && context != null) {
                            setContext(context.applicationContext)
                        }
                    }
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (e: Exception) {
                Log.e(TAG, "Failed creating AudioTrack for chime", e)
                guardJob.cancel()
                if (chimeGeneration.get() == myGen) _isChimePlaying.value = false
                return@launch
            }

            fun writeBlocking(pcm: ShortArray): Boolean {
                var offset = 0
                while (offset < pcm.size && isActive && chimeGeneration.get() == myGen) {
                    val toWrite = minOf(chunkShorts, pcm.size - offset)
                    val written = track.write(pcm, offset, toWrite, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) return false
                    offset += written
                }
                return isActive && chimeGeneration.get() == myGen
            }

            val warmupSilence = ShortArray(warmupFrames * channels)
            val interSilence = ShortArray(interChirpFrames * channels)
            val cycleSilence = ShortArray(cycleGapFrames * channels)
            val chirpPcm = ShortArray(chirpFrames * channels)

            var focusAcquired = false
            try {
                if (!isActive || chimeGeneration.get() != myGen) return@launch
                if (focusRequest != null) {
                    focusAcquired = try {
                        audioManager?.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                    } catch (_: Exception) { false }
                    if (!focusAcquired) {
                        // Typically an ongoing call
                        Log.w(TAG, "Finder chime skipped: audio focus denied")
                        return@launch
                    }
                }
                audioManager?.let { am ->
                    val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                        .filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
                    val airPods = outputs.find { it.address.equals(device.macAddress.value, ignoreCase = true) }
                        ?: outputs.singleOrNull()
                    if (airPods != null) track.preferredDevice = airPods
                }
                activeChimeTrack = track
                track.play()

                // 180 ms silent A2DP link wake-up so the very first chirp is never clipped
                if (!writeBlocking(warmupSilence)) return@launch

                val frequencies = doubleArrayOf(2200.0, 2793.83, 3322.44)
                var cycle = 0
                while (isActive && chimeGeneration.get() == myGen && cycle < 24) {
                    val gain = (0.38 + (cycle.coerceAtMost(5) * 0.11)).coerceAtMost(0.95)
                    for ((idx, freq) in frequencies.withIndex()) {
                        if (!isActive || chimeGeneration.get() != myGen) break
                        val harmonicFreq = freq * 2.0
                        for (frame in 0 until chirpFrames) {
                            val t = frame.toDouble() / sampleRate
                            val env = when {
                                frame < 480 -> frame / 480.0
                                frame > chirpFrames - 720 -> (chirpFrames - frame) / 720.0
                                else -> 1.0
                            }
                            val raw = (0.85 * sin(2.0 * PI * freq * t) + 0.15 * sin(2.0 * PI * harmonicFreq * t)) * gain * env
                            val sample = (raw * Short.MAX_VALUE).toInt()
                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                .toShort()
                            val pos = frame * 2
                            chirpPcm[pos] = sample
                            chirpPcm[pos + 1] = sample
                        }
                        if (!writeBlocking(chirpPcm)) break
                        if (idx < frequencies.lastIndex && !writeBlocking(interSilence)) break
                    }
                    if (!writeBlocking(cycleSilence)) break
                    cycle++
                }
            } catch (e: Exception) {
                Log.w(TAG, "Finder chime interrupted: ${e.message}")
            } finally {
                guardJob.cancel()
                if (activeChimeTrack === track) activeChimeTrack = null
                try { track.stop() } catch (_: Exception) {}
                try { track.release() } catch (_: Exception) {}
                if (focusAcquired && focusRequest != null) {
                    try { audioManager?.abandonAudioFocusRequest(focusRequest) } catch (_: Exception) {}
                }
                if (chimeGeneration.get() == myGen) {
                    _isChimePlaying.value = false
                }
            }
        }
    }

    fun stopFinderChime() {
        chimeGeneration.incrementAndGet()
        haltActiveChimeTrack()
        chimeJob?.cancel()
        chimeJob = null
        _isChimePlaying.value = false
    }

    private fun dispatchServiceAction(
        context: Context,
        action: String,
        configure: Intent.() -> Unit = {}
    ) {
        val intent = Intent(context, LibrePodsService::class.java).apply {
            this.action = action
            configure()
        }
        try {
            context.startForegroundService(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Fallback startService for $action: ${e.message}")
            try {
                context.startService(intent)
            } catch (e2: Exception) {
                Log.e(TAG, "Unable to start service for $action", e2)
            }
        }
    }
}
