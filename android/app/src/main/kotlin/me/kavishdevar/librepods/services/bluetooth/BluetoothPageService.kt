package me.kavishdevar.librepods.services.bluetooth

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.devices.AirPodsSpecs
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.AppleSettings
import me.kavishdevar.librepods.core.devices.BaseCapability
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.presentation.activities.MainActivity
import me.kavishdevar.librepods.presentation.widgets.WidgetBattery
import me.kavishdevar.librepods.presentation.widgets.WidgetIcon
import me.kavishdevar.librepods.presentation.widgets.WidgetSnapshot
import me.kavishdevar.librepods.presentation.widgets.WidgetSnapshots
import me.kavishdevar.librepods.services.bluetooth.DeviceSettingsProtocol.Choice
import me.kavishdevar.librepods.services.bluetooth.DeviceSettingsProtocol.Choices
import me.kavishdevar.librepods.services.bluetooth.DeviceSettingsProtocol.Item
import me.kavishdevar.librepods.services.bluetooth.DeviceSettingsProtocol.Row
import me.kavishdevar.librepods.services.bluetooth.DeviceSettingsProtocol.Setting

/**
 * The page of the AirPods in the system Bluetooth settings: the listening modes, the charge and the switches of
 * this app between the usual blocks of the system. Settings look for this service in the metadata of the device,
 * which [BluetoothPageInstaller] writes.
 */
class BluetoothPageService : Service() {
    private val config by lazy {
        DeviceSettingsProtocol.ConfigBinder(packageName, javaClass.name, ACTION_SETTINGS, ::items, ::moreItems)
    }

    override fun onBind(intent: Intent?): IBinder? {
        AirPodsRuntimeHub.ensureServiceStartedThrottled(this)
        BluetoothPageImages.rememberModels(this)
        return when (intent?.action) {
            ACTION_CONFIG -> config
            ACTION_SETTINGS -> settingsBinder(applicationContext)
            else -> null
        }
    }

    private fun items(mac: String): List<Item>? {
        val snapshot = snapshot(this, mac) ?: return null
        return buildList {
            add(Item(2, "advanced_bluetooth_device_header"))
            add(Item(6, "action_buttons"))
            if (snapshot.supportsModes) add(Item(ID_MODES))
            if (snapshot.supportsAdaptive) add(Item(ID_ADAPTIVE_STRENGTH))
            add(Item(ID_BATTERY))
            if (snapshot.supportsConversation) add(Item(ID_CONVERSATION))
            add(Item(ID_EAR_DETECTION))
            if (snapshot.supportsAdaptiveVolume) add(Item(ID_ADAPTIVE_VOLUME))
            if (snapshot.supportsProtection) add(Item(ID_PROTECTION))
            add(Item(ID_MORE))
            add(Item(ID_APP))
            add(Item(13, "spatial_audio_group"))
            add(Item(14, "bluetooth_profiles"))
            add(Item(12, "bluetooth_audio_device_type_group"))
            add(Item(17, "data_sync_group"))
            add(Item(19, "device_details_footer"))
        }
    }

    /** A row that has nothing to show at the moment is simply not sent, and the system hides it. */
    private fun moreItems(mac: String): List<Item> =
        (ID_ALLOW_OFF..ID_WIDGETS).map { Item(it) }

    /** Everything the page shows, to tell whether it has to be drawn again. */
    private data class Page(
        val snapshot: WidgetSnapshot,
        val controls: Map<ControlCommandIdentifier, Int?>,
        val settings: AppleSettings?,
        val capabilities: Set<BaseCapability>
    ) {
        fun isOn(id: ControlCommandIdentifier) = controls[id] == 1
    }

    companion object {
        private const val TAG = "BluetoothPage"
        const val ACTION_CONFIG = "me.kavishdevar.librepods.action.BLUETOOTH_PAGE_CONFIG"
        const val ACTION_SETTINGS = "me.kavishdevar.librepods.action.BLUETOOTH_PAGE_SETTINGS"

        /** The number the system has for the row that opens the second page. */
        private const val ID_MORE = 21

        private const val ID_MODES = 1001
        private const val ID_BATTERY = 1002
        private const val ID_CONVERSATION = 1003
        private const val ID_EAR_DETECTION = 1004
        private const val ID_ADAPTIVE_VOLUME = 1005
        private const val ID_PROTECTION = 1006
        private const val ID_APP = 1007
        private const val ID_ADAPTIVE_STRENGTH = 1008

        // The second page, in this order
        private const val ID_ALLOW_OFF = 1020
        private const val ID_ONE_BUD = 1021
        private const val ID_VOLUME_SWIPE = 1022
        private const val ID_HEAD_GESTURES = 1023
        private const val ID_MICROPHONE = 1024
        private const val ID_AUTO_CONNECT = 1025
        private const val ID_RELEASE_AUDIO = 1026
        private const val ID_SLEEP = 1027
        private const val ID_CHARGING = 1028
        private const val ID_CASE_SOUNDS = 1029
        private const val ID_HEART_RATE = 1030
        private const val ID_FIND = 1031
        private const val ID_AUTOMATIONS = 1032
        private const val ID_TILES = 1033
        private const val ID_WIDGETS = 1034

        /** Switches that live inside the AirPods. */
        private val CONTROLS = mapOf(
            ID_ALLOW_OFF to ControlCommandIdentifier.ALLOW_OFF_OPTION,
            ID_ONE_BUD to ControlCommandIdentifier.ONE_BUD_ANC_MODE,
            ID_VOLUME_SWIPE to ControlCommandIdentifier.VOLUME_SWIPE_MODE,
            ID_SLEEP to ControlCommandIdentifier.SLEEP_DETECTION_CONFIG,
            ID_CHARGING to ControlCommandIdentifier.DYNAMIC_END_OF_CHARGE,
            ID_CASE_SOUNDS to ControlCommandIdentifier.IN_CASE_TONE_CONFIG
        )
        private val SHOWN = CONTROLS.values + ControlCommandIdentifier.MIC_MODE + ControlCommandIdentifier.SMART_ROUTING_MODE

        /** The strength the AirPods expect for quieter, balanced and more open. */
        private val STRENGTHS = listOf(100, 50, 0)

        /** Automatic, left, right. */
        private val MICROPHONES = listOf(0, 2, 1)

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private const val ICON_PX = 96

        @Volatile
        private var binder: DeviceSettingsProtocol.SettingsBinder? = null
        private val drawn = HashMap<String, Page>()

        /** Sends the current state to an open page. Cheap when there is none. */
        fun refresh(context: Context) {
            BluetoothPageImages.rememberModels(context)
            val target = binder ?: return
            val changed = synchronized(drawn) {
                drawn.any { (mac, old) -> page(context, mac) != old }
            }
            if (changed) target.push()
        }

        @Synchronized
        private fun settingsBinder(context: Context): DeviceSettingsProtocol.SettingsBinder =
            binder ?: DeviceSettingsProtocol.SettingsBinder(
                settings = { mac -> settings(context, mac) },
                onSwitch = { mac, id, checked -> switch(context, mac, id, checked) },
                onChoice = { mac, id, index -> choose(context, mac, id, index) }
            ).also { binder = it }

        private fun snapshot(context: Context, mac: String): WidgetSnapshot? = try {
            WidgetSnapshots.current(context, MacAddress(mac))
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Not an address", e)
            null
        }

        private fun device(mac: String): AppleDevice? =
            AirPodsRuntimeHub.devices.value.values.filterIsInstance<AppleDevice>().find { it.macAddress.value.equals(mac, true) }

        private fun page(context: Context, mac: String): Page? {
            val snapshot = snapshot(context, mac) ?: return null
            val device = device(mac)
            val controls = device?.state?.value?.controlStates.orEmpty()
            return Page(
                snapshot = snapshot,
                controls = SHOWN.associateWith { controls[it]?.getOrNull(0)?.toInt() },
                settings = device?.settings?.value,
                capabilities = device?.let { AirPodsSpecs.getSpec(it.metadata.value.model).baseCapabilities }.orEmpty()
            )
        }

        private fun choose(context: Context, mac: String, id: Int, index: Int) {
            when (id) {
                ID_MODES -> snapshot(context, mac)?.modes?.getOrNull(index)?.let { mode ->
                    AirPodsRuntimeHub.setListeningMode(context, mode, MacAddress(mac))
                }
                ID_ADAPTIVE_STRENGTH -> STRENGTHS.getOrNull(index)?.let {
                    send(mac, ControlCommandIdentifier.AUTO_ANC_STRENGTH, it)
                }
                ID_MICROPHONE -> MICROPHONES.getOrNull(index)?.let { send(mac, ControlCommandIdentifier.MIC_MODE, it) }
            }
        }

        private fun send(mac: String, id: ControlCommandIdentifier, value: Int) {
            val device = device(mac) ?: return
            scope.launch { device.setControlCommand(id, value) }
        }

        private fun switch(context: Context, mac: String, id: Int, checked: Boolean) {
            CONTROLS[id]?.let { return send(mac, it, if (checked) 1 else 2) }
            val device = device(mac)
            val snapshot = snapshot(context, mac) ?: return
            val address = MacAddress(mac)
            when (id) {
                ID_CONVERSATION -> if (snapshot.conversation != checked) AirPodsRuntimeHub.toggleConversationAwareness(context, address)
                ID_EAR_DETECTION -> if (snapshot.earDetection != checked) AirPodsRuntimeHub.toggleEarDetection(context, address)
                ID_ADAPTIVE_VOLUME -> if (snapshot.adaptiveVolume != checked) AirPodsRuntimeHub.toggleAdaptiveVolume(context, address)
                ID_AUTO_CONNECT -> {
                    device?.updateSettings { it.copy(automaticConnectionEnabled = checked) }
                    send(mac, ControlCommandIdentifier.SMART_ROUTING_MODE, if (checked) 1 else 2)
                }
                ID_RELEASE_AUDIO -> device?.updateSettings { it.copy(disconnectWhenNotWearing = checked) }
                ID_HEAD_GESTURES -> device?.setHeadGesturesEnabled(checked)
                ID_PROTECTION -> if (snapshot.protection != checked) AirPodsRuntimeHub.toggleHearingProtection(context, address)
            }
        }

        private fun settings(context: Context, mac: String): List<Setting> {
            val page = page(context, mac) ?: return emptyList()
            val s = page.snapshot
            synchronized(drawn) { drawn[mac] = page }
            fun icon(res: Int): Bitmap = requireNotNull(ContextCompat.getDrawable(context, res)).mutate()
                .apply { setTint(Color.BLACK) }.toBitmap(ICON_PX, ICON_PX)

            fun switch(id: Int, title: Int, summary: Int, icon: Int, on: Boolean, enabled: Boolean = s.isConnected) =
                Row(id, context.getString(title), context.getString(summary), icon(icon), enabled, checked = on)

            fun link(id: Int, title: Int, summary: Int, icon: Int, route: String) = Row(
                id = id,
                title = context.getString(title),
                summary = context.getString(summary),
                icon = icon(icon),
                enabled = true,
                opens = Intent(context, MainActivity::class.java)
                    .putExtra(LibrePodsIntents.Extras.OPEN_ROUTE, route)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )

            return buildList {
                if (s.supportsModes) {
                    add(
                        Choices(
                            id = ID_MODES,
                            title = context.getString(R.string.listening_mode),
                            choices = s.modes.map {
                                Choice(context.getString(modeLabel(it)), icon(WidgetIcon.mode(it).res))
                            },
                            selected = s.modes.indexOf(s.mode).coerceAtLeast(0),
                            enabled = s.isConnected
                        )
                    )
                }
                if (s.supportsAdaptive && s.mode == 4) {
                    add(
                        Choices(
                            id = ID_ADAPTIVE_STRENGTH,
                            title = context.getString(R.string.adaptive_audio),
                            choices = listOf(
                                Choice(context.getString(R.string.bt_page_quieter), icon(WidgetIcon.mode(2).res)),
                                Choice(context.getString(R.string.bt_page_balanced), icon(WidgetIcon.mode(4).res)),
                                Choice(context.getString(R.string.bt_page_more_open), icon(WidgetIcon.mode(3).res))
                            ),
                            selected = when {
                                s.adaptiveStrength > 75 -> 0
                                s.adaptiveStrength < 25 -> 2
                                else -> 1
                            },
                            enabled = s.isConnected
                        )
                    )
                }
                add(
                    Row(
                        id = ID_BATTERY,
                        title = context.getString(R.string.battery),
                        summary = batteryText(context, s),
                        icon = icon(R.drawable.ic_airpods),
                        enabled = true
                    )
                )
                if (s.supportsConversation) {
                    add(switch(ID_CONVERSATION, R.string.conversation_awareness, R.string.conversation_awareness_description, R.drawable.ic_qs_conversation, s.conversation))
                }
                add(switch(ID_EAR_DETECTION, R.string.ear_detection, R.string.ear_detection_description, R.drawable.ic_w_ear, s.earDetection, enabled = true))
                if (s.supportsAdaptiveVolume) {
                    add(switch(ID_ADAPTIVE_VOLUME, R.string.personalized_volume, R.string.personalized_volume_description, R.drawable.ic_w_volume, s.adaptiveVolume))
                }
                if (s.supportsProtection) {
                    add(switch(ID_PROTECTION, R.string.hearing_protection, R.string.hearing_protection_subtitle, R.drawable.ic_qs_hearing_protection, s.protection))
                }
                add(link(ID_APP, R.string.bt_page_app, R.string.bt_page_app_hint, R.drawable.ic_w_panel, LibrePodsIntents.Routes.AIRPODS))

                if (page.settings != null) addAll(moreSettings(context, page, page.settings, ::icon, ::switch))
                if (s.supportsHeartRate) {
                    add(link(ID_HEART_RATE, R.string.heart_rate, R.string.bt_page_heart_rate_hint, R.drawable.ic_w_heart, LibrePodsIntents.Routes.HEART_RATE))
                }
                add(link(ID_FIND, R.string.find_airpods, R.string.bt_page_find_hint, R.drawable.ic_qs_find_radar, LibrePodsIntents.Routes.FIND_AIRPODS))
                add(link(ID_AUTOMATIONS, R.string.automations_title, R.string.bt_page_automations_hint, R.drawable.ic_set_automation, LibrePodsIntents.Routes.AUTOMATIONS))
                add(link(ID_TILES, R.string.bt_page_tiles, R.string.bt_page_tiles_hint, R.drawable.ic_set_tiles, LibrePodsIntents.Routes.QS_SETTINGS))
                add(link(ID_WIDGETS, R.string.bt_page_widgets, R.string.bt_page_widgets_hint, R.drawable.ic_set_widgets, LibrePodsIntents.Routes.WIDGETS))
            }
        }

        private fun moreSettings(
            context: Context,
            page: Page,
            settings: AppleSettings,
            icon: (Int) -> Bitmap,
            switch: (id: Int, title: Int, summary: Int, icon: Int, on: Boolean, enabled: Boolean) -> Setting
        ): List<Setting> = buildList {
            val connected = page.snapshot.isConnected
            fun control(id: Int, title: Int, summary: Int, icon: Int, unknown: Boolean = false) {
                val control = CONTROLS.getValue(id)
                val on = if (page.controls[control] == null) unknown else page.isOn(control)
                add(switch(id, title, summary, icon, on, connected))
            }
            if (page.snapshot.supportsModes) {
                control(ID_ALLOW_OFF, R.string.off_listening_mode, R.string.bt_page_allow_off_hint, R.drawable.ic_qs_off)
                control(ID_ONE_BUD, R.string.noise_cancellation_single_airpod, R.string.bt_page_one_bud_hint, R.drawable.ic_qs_anc)
            }
            if (BaseCapability.SWIPE_FOR_VOLUME in page.capabilities) {
                control(ID_VOLUME_SWIPE, R.string.volume_control, R.string.bt_page_volume_swipe_hint, R.drawable.ic_set_swipe)
            }
            if (BaseCapability.HEAD_GESTURES in page.capabilities) {
                add(switch(ID_HEAD_GESTURES, R.string.head_gestures, R.string.bt_page_head_gestures_hint, R.drawable.ic_set_head, settings.headGesturesEnabled, true))
            }
            val microphone = icon(R.drawable.ic_set_microphone)
            add(
                Choices(
                    id = ID_MICROPHONE,
                    title = context.getString(R.string.microphone_mode),
                    choices = listOf(R.string.bt_page_microphone_auto, R.string.left, R.string.right)
                        .map { Choice(context.getString(it), microphone) },
                    selected = MICROPHONES.indexOf(page.controls[ControlCommandIdentifier.MIC_MODE] ?: 0).coerceAtLeast(0),
                    enabled = connected
                )
            )
            val autoConnect = settings.automaticConnectionEnabled ?: page.isOn(ControlCommandIdentifier.SMART_ROUTING_MODE)
            add(switch(ID_AUTO_CONNECT, R.string.automatically_connect, R.string.bt_page_auto_connect_hint, R.drawable.ic_set_link, autoConnect, true))
            add(switch(ID_RELEASE_AUDIO, R.string.disconnect_when_not_wearing, R.string.bt_page_release_audio_hint, R.drawable.ic_set_phone, settings.disconnectWhenNotWearing, true))
            if (BaseCapability.SLEEP_DETECTION in page.capabilities) {
                control(ID_SLEEP, R.string.sleep_detection, R.string.sleep_detection_description, R.drawable.ic_set_sleep)
            }
            control(ID_CHARGING, R.string.optimized_charging, R.string.bt_page_charging_hint, R.drawable.ic_w_bolt)
            // The AirPods do not report this one until it has been changed
            control(ID_CASE_SOUNDS, R.string.case_sounds_toggle, R.string.bt_page_case_sounds_hint, R.drawable.ic_w_sound, unknown = true)
        }

        /** Four labels share the width of the screen, so these are shorter than elsewhere. */
        private fun modeLabel(mode: Int) = when (mode) {
            1 -> R.string.bt_page_mode_off
            3 -> R.string.bt_page_mode_transparency
            4 -> R.string.bt_page_mode_adaptive
            else -> R.string.bt_page_mode_anc
        }

        private fun batteryText(context: Context, s: WidgetSnapshot): String {
            fun part(name: Int, battery: WidgetBattery?): String? = battery?.takeIf { !it.stale }?.let {
                context.getString(R.string.bt_page_battery_part, context.getString(name), it.level) + if (it.charging) " ⚡" else ""
            }
            return listOfNotNull(
                part(R.string.left, s.left),
                part(R.string.right, s.right),
                part(R.string.case_alt, s.case),
                s.headset?.takeIf { !it.stale }?.let { "${it.level}%" }
            ).joinToString(" · ").ifEmpty { context.getString(R.string.battery_not_available) }
        }
    }
}
