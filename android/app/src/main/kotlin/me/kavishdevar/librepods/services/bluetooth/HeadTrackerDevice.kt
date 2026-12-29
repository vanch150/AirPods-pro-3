package me.kavishdevar.librepods.services.bluetooth

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import kotlin.math.PI
import kotlin.math.roundToInt

/**
 * Makes the AirPods a head tracker of the system, so that its spatial audio follows the head. Runs in the process that
 * adb started, see [BluetoothPageInstaller]: an app may not create input devices, and adb may.
 *
 * Android talks to a head tracker as described in
 * https://source.android.com/docs/core/interaction/sensors/head-tracker-hid-protocol
 */
@SuppressLint("PrivateApi", "BlockedPrivateApi", "DiscouragedPrivateApi")
internal class HeadTrackerDevice(
    private val shell: Context,
    private val app: String,
    private val restart: (apk: String) -> Unit,
    private val turnOff: () -> Unit
) {
    private val apk = System.getenv("CLASSPATH")
    private var hid: Hid? = null

    @Volatile
    private var link: IBinder? = null

    /** Never returns: finds the app again whenever its process has ended. */
    fun run() {
        while (true) {
            val info = try {
                shell.packageManager.getApplicationInfo(app, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                return
            }
            if (apk != null && info.sourceDir != apk) return restart(info.sourceDir)
            // Stopped by the user in the settings: calling it would start it again
            if (info.flags and ApplicationInfo.FLAG_STOPPED == 0) {
                try {
                    serve(info.uid)
                } catch (e: Exception) {
                    println("Head tracker: $e")
                }
                detach()
            }
            Thread.sleep(RETRY_MS)
        }
    }

    private fun serve(appUid: Int) {
        val ended = CountDownLatch(1)
        val tracker = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != INTERFACE_TRANSACTION && getCallingUid() != appUid) return false
                when (code) {
                    HeadTrackerLink.ATTACH -> attach(data.readString().orEmpty())
                    HeadTrackerLink.DETACH -> detach()
                    HeadTrackerLink.POSE -> hid?.report(FloatArray(6) { data.readFloat() }, data.readInt())
                    HeadTrackerLink.ASSISTANT -> pressAssistantKey()
                    HeadTrackerLink.TURN_OFF -> turnOff()
                    else -> return super.onTransact(code, data, reply, flags)
                }
                return true
            }
        }
        val answer = callApp(Bundle().apply { putBinder(HeadTrackerLink.TRACKER, tracker) })
        val target = answer?.getBinder(HeadTrackerLink.APP) ?: return
        target.linkToDeath({ ended.countDown() }, 0)
        link = target
        synchronized(this) { hid }?.let { wanted(it.isWanted) }
        ended.await()
        link = null
    }

    private fun pressAssistantKey() {
        try {
            ProcessBuilder("/system/bin/input", "keyevent", "KEYCODE_VOICE_ASSIST")
                .redirectInput(File("/dev/null")).redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
        } catch (e: IOException) {
            println("Assistant: $e")
        }
    }

    private fun wanted(on: Boolean) {
        link?.let { HeadTrackerLink.send(it, HeadTrackerLink.WANTED) { writeInt(if (on) 1 else 0) } }
    }

    @Synchronized
    private fun attach(mac: String) {
        detach()
        hid = try {
            Hid(mac, ::wanted)
        } catch (e: ErrnoException) {
            println("Head tracker: $e")
            null
        }
    }

    @Synchronized
    private fun detach() {
        hid?.close()
        hid = null
    }

    /** ContentProvider.call without being an app, which this process is not. */
    private fun callApp(extras: Bundle): Bundle? {
        val authority = "$app.bluetooth"
        val manager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)!!
        val type = Class.forName("android.app.IActivityManager")
        val token = Binder()
        val holder = type.getMethod(
            "getContentProviderExternal", String::class.java, Int::class.javaPrimitiveType, IBinder::class.java, String::class.java
        ).invoke(manager, authority, 0, token, null) ?: return null
        try {
            val provider = holder.javaClass.getField("provider").get(holder) ?: return null
            val source = AttributionSource.Builder(HeadTrackerLink.SHELL_UID).setPackageName("com.android.shell").build()
            return Class.forName("android.content.IContentProvider").getMethod(
                "call", AttributionSource::class.java, String::class.java, String::class.java, String::class.java, Bundle::class.java
            ).invoke(provider, source, authority, HeadTrackerLink.METHOD, null, extras) as Bundle?
        } finally {
            type.getMethod("removeContentProviderExternalAsUser", String::class.java, IBinder::class.java, Int::class.javaPrimitiveType)
                .invoke(manager, authority, token, 0)
        }
    }

    /** The device itself, made with the uhid driver of Linux. */
    private class Hid(mac: String, private val onWanted: (Boolean) -> Unit) {
        private val file: FileDescriptor = Os.open("/dev/uhid", OsConstants.O_RDWR, 0)
        private val identity = ByteArray(1 + 23 + 16).also {
            it[0] = REPORT_IDENTITY
            "#AndroidHeadTracker#1.0".toByteArray().copyInto(it, 1)
            // The AirPods by their address, so that Android offers the switch on their page only
            "BT".toByteArray().copyInto(it, 1 + 23 + 8)
            mac.split(':').map { part -> part.toInt(16).toByte() }.toByteArray().copyInto(it, 1 + 23 + 10)
        }

        /** Bit 0: send reports, bit 1: power, the rest: how often. */
        @Volatile
        private var settings = 0

        @Volatile
        private var open = true

        val isWanted: Boolean get() = settings and 3 == 3

        init {
            write(event(CREATE, 4372).apply {
                position(4)
                put("AirPods".toByteArray())
                position(4 + 128 + 64 + 64)
                putShort(DESCRIPTOR.size.toShort())
                putShort(BUS_BLUETOOTH)
                repeat(4) { putInt(0) } // vendor, product, version, country
                put(DESCRIPTOR)
            })
            Thread({ listen() }, "head-tracker").apply { isDaemon = true }.start()
        }

        fun report(values: FloatArray, reference: Int) {
            if (!open || !isWanted) return
            write(event(INPUT, 2 + REPORT_SIZE).apply {
                putShort(REPORT_SIZE.toShort())
                put(REPORT_MOVEMENT)
                for (i in 0..2) putShort(scaled(values[i], PI.toFloat()))
                for (i in 3..5) putShort(scaled(values[i], MAX_VELOCITY))
                put(reference.toByte())
            })
        }

        private fun scaled(value: Float, max: Float): Short =
            (value / max * Short.MAX_VALUE).roundToInt().coerceIn(-Short.MAX_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

        @Synchronized
        fun close() {
            if (!open) return
            write(event(DESTROY, 0))
            open = false
            Os.close(file)
            onWanted(false)
        }

        private fun listen() {
            val buffer = ByteArray(4380)
            val ready = StructPollfd().apply { fd = file; events = OsConstants.POLLIN.toShort() }
            try {
                while (open) {
                    if (Os.poll(arrayOf(ready), 1000) == 0 || !open) continue
                    Os.read(file, buffer, 0, buffer.size)
                    val event = ByteBuffer.wrap(buffer).order(ByteOrder.nativeOrder())
                    when (event.getInt()) {
                        GET_REPORT -> {
                            val id = event.getInt()
                            val report = if (event.get() == REPORT_IDENTITY) identity else byteArrayOf(REPORT_MOVEMENT, settings.toByte())
                            write(event(GET_REPORT_REPLY, 8 + 4096).putInt(id).putShort(0).putShort(report.size.toShort()).put(report))
                        }
                        SET_REPORT -> {
                            val id = event.getInt()
                            val number = event.get()
                            event.get()
                            val size = event.getShort()
                            event.get()
                            val before = isWanted
                            if (number == REPORT_MOVEMENT && size >= 2) settings = event.get().toInt() and 0xFF
                            write(event(SET_REPORT_REPLY, 6).putInt(id).putShort(0))
                            if (isWanted != before) onWanted(isWanted)
                        }
                    }
                }
            } catch (e: ErrnoException) {
                if (open) println("Head tracker: $e")
            }
        }

        private fun event(type: Int, size: Int): ByteBuffer =
            ByteBuffer.allocate(4 + size).order(ByteOrder.nativeOrder()).putInt(type)

        @Synchronized
        private fun write(event: ByteBuffer) {
            if (!open) return
            try {
                Os.write(file, event.array(), 0, event.capacity())
            } catch (e: ErrnoException) {
                println("Head tracker: $e")
            }
        }
    }

    private companion object {
        const val RETRY_MS = 5_000L

        // linux/uhid.h
        const val DESTROY = 1
        const val GET_REPORT = 9
        const val GET_REPORT_REPLY = 10
        const val CREATE = 11
        const val INPUT = 12
        const val SET_REPORT = 13
        const val SET_REPORT_REPLY = 14
        const val BUS_BLUETOOTH: Short = 5

        const val REPORT_MOVEMENT: Byte = 1
        const val REPORT_IDENTITY: Byte = 2
        const val REPORT_SIZE = 1 + 6 * 2 + 1
        const val MAX_VELOCITY = 32f

        /** The example from the documentation of the protocol. */
        val DESCRIPTOR: ByteArray = (
            "0520 09E1 A101" +
                // Read only: the name of the protocol and the address
                "8502 0A0803 1500 25FF 7508 9517 B103 0A0203 1500 25FF 7508 9510 B103" +
                // Set by Android: reports on or off, power, interval of 10 to 100 ms
                "8501 0A1603 1500 2501 7501 9501 A102 0A4008 0A4108 B100 C0" +
                "0A1903 1500 2501 7501 9501 A102 0A5508 0A5108 B100 C0" +
                "0A0E03 1500 253F 350A 4564 7506 9501 660110 550D B102" +
                // Sent: the rotation, the velocity, the number of the reference
                "0A4405 160180 26FF7F 37604F46ED 47A1B0B912 5508 7510 9503 8102" +
                "0A4505 160180 26FF7F 35E0 4520 5500 7510 9503 8102" +
                "0A4605 150026FF00 3500 4500 5500 7508 9501 8102 C0"
            ).replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
