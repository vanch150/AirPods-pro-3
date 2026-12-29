package me.kavishdevar.librepods.services.bluetooth

import android.content.Intent
import android.graphics.Bitmap
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel

/**
 * How the system Settings talk to the app of a pair of earbuds: the binder interfaces and parcels of
 * com.android.settingslib.bluetooth.devicesettings (AOSP, since Android 15). They are not a part of the SDK, so
 * they are written out here by hand; the order of the fields is the contract.
 */
internal object DeviceSettingsProtocol {
    private const val PACKAGE = "com.android.settingslib.bluetooth.devicesettings"
    private const val CONFIG_SERVICE = "$PACKAGE.IDeviceSettingsConfigProviderService"
    private const val CONFIG_CALLBACK = "$PACKAGE.IGetDeviceSettingsConfigCallback"
    private const val SETTINGS_SERVICE = "$PACKAGE.IDeviceSettingsProviderService"
    private const val SETTINGS_LISTENER = "$PACKAGE.IDeviceSettingsListener"

    private const val TYPE_NONE = 0
    private const val TYPE_ACTION_SWITCH = 1
    private const val TYPE_MULTI_TOGGLE = 2
    private const val ACTION_INTENT = 1

    /** A row of the page: a block of the Settings app when it has a [systemKey], one of ours otherwise. */
    class Item(val id: Int, val systemKey: String? = null)

    class Choice(val label: String, val icon: Bitmap)

    sealed interface Setting {
        val id: Int
    }

    class Row(
        override val id: Int,
        val title: String,
        val summary: String?,
        val icon: Bitmap?,
        val enabled: Boolean,
        /** Null for a row without a switch. */
        val checked: Boolean? = null,
        val opens: Intent? = null
    ) : Setting

    class Choices(
        override val id: Int,
        val title: String,
        val choices: List<Choice>,
        val selected: Int,
        val enabled: Boolean
    ) : Setting

    /** Tells which rows the page has. [settingsAction] of the service [className] serves the rows with [Item.systemKey] null. */
    class ConfigBinder(
        private val packageName: String,
        private val className: String,
        private val settingsAction: String,
        private val items: (mac: String) -> List<Item>?,
        /** The rows of the second page, "More settings". */
        private val moreItems: (mac: String) -> List<Item>
    ) : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            // 1: without options, 2: with options, which only tell where the page is shown
            if (code != 1 && code != 2) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CONFIG_SERVICE)
            val mac = data.readDeviceAddress()
            val callback = data.readStrongBinder()
            val rows = mac?.let(items)
            val more = if (rows != null) moreItems(mac) else emptyList()
            callback?.send(CONFIG_CALLBACK, 1) {
                writeInt(1)
                writeInt(if (rows != null) 1 else 0)
                writeBundle(Bundle())
                if (rows == null) {
                    writeInt(0)
                } else {
                    writeInt(1)
                    writeInt(rows.size)
                    rows.forEach { writeItem(it) }
                    writeInt(more.size)
                    more.forEach { writeItem(it) }
                    writeParcelable(null, 0)
                    writeBundle(Bundle())
                }
            }
            reply?.writeNoException()
            return true
        }

        private fun Parcel.writeItem(item: Item) {
            writeInt(1)
            writeInt(item.id)
            writeString(packageName)
            writeString(className)
            writeString(settingsAction)
            writeInt(0)
            writeString(item.systemKey)
            writeBundle(Bundle())
        }
    }

    /** Serves the rows of the app: a listener gets them at once and then on every [push]. */
    class SettingsBinder(
        private val settings: (mac: String) -> List<Setting>,
        private val onSwitch: (mac: String, id: Int, checked: Boolean) -> Unit,
        private val onChoice: (mac: String, id: Int, index: Int) -> Unit
    ) : Binder() {
        private val listeners = HashMap<IBinder, String>()

        fun push() {
            val now = synchronized(listeners) { listeners.toMap() }
            now.forEach { (listener, mac) -> push(listener, mac) }
        }

        private fun push(listener: IBinder, mac: String) {
            val rows = settings(mac)
            val sent = listener.send(SETTINGS_LISTENER, 1) {
                writeInt(rows.size)
                rows.forEach { writeSetting(it) }
            }
            if (!sent) synchronized(listeners) { listeners.remove(listener) }
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code !in 1..4) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(SETTINGS_SERVICE)
            when (code) {
                1 -> reply?.apply {
                    writeNoException()
                    writeInt(1)
                    writeInt(1)
                    writeBundle(Bundle())
                }
                2 -> {
                    val mac = data.readDeviceAddress()
                    val listener = data.readStrongBinder()
                    if (mac != null && listener != null) {
                        synchronized(listeners) { listeners[listener] = mac }
                        push(listener, mac)
                    }
                }
                3 -> {
                    data.readDeviceAddress()
                    data.readStrongBinder()?.let { synchronized(listeners) { listeners.remove(it) } }
                }
                4 -> {
                    val mac = data.readDeviceAddress()
                    if (mac != null && data.readInt() != 0) {
                        val id = data.readInt()
                        data.readBundle(javaClass.classLoader)
                        when (data.readInt()) {
                            TYPE_ACTION_SWITCH -> onSwitch(mac, id, data.readInt() != 0)
                            TYPE_MULTI_TOGGLE -> onChoice(mac, id, data.readInt())
                        }
                    }
                }
            }
            return true
        }

        private fun Parcel.writeSetting(setting: Setting) {
            writeInt(1)
            writeInt(setting.id)
            writeBundle(Bundle())
            when (setting) {
                is Row -> {
                    writeInt(TYPE_ACTION_SWITCH)
                    writeString(setting.title)
                    writeString(setting.summary)
                    writeParcelable(setting.icon, 0)
                    if (setting.opens == null) {
                        writeInt(TYPE_NONE)
                    } else {
                        writeInt(ACTION_INTENT)
                        writeParcelable(setting.opens, 0)
                        writeBundle(Bundle())
                    }
                    writeInt(if (setting.checked != null) 1 else 0)
                    writeInt(if (setting.checked == true) 1 else 0)
                    writeInt(if (setting.enabled) 1 else 0)
                    writeBundle(Bundle())
                }
                is Choices -> {
                    writeInt(TYPE_MULTI_TOGGLE)
                    writeString(setting.title)
                    writeInt(setting.choices.size)
                    setting.choices.forEach {
                        writeInt(1)
                        writeString(it.label)
                        writeParcelable(it.icon, 0)
                        writeBundle(Bundle())
                    }
                    writeInt(setting.selected)
                    writeInt(if (setting.enabled) 1 else 0)
                    writeInt(if (setting.enabled) 1 else 0)
                    writeBundle(Bundle())
                }
            }
        }
    }

    /** DeviceInfo: the address and extras. */
    private fun Parcel.readDeviceAddress(): String? {
        if (readInt() == 0) return null
        val address = readString()
        readBundle(DeviceSettingsProtocol::class.java.classLoader)
        return address
    }

    private inline fun IBinder.send(descriptor: String, code: Int, write: Parcel.() -> Unit): Boolean {
        val data = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            data.write()
            transact(code, data, null, IBinder.FLAG_ONEWAY)
        } catch (_: android.os.RemoteException) {
            false
        } finally {
            data.recycle()
        }
    }
}
