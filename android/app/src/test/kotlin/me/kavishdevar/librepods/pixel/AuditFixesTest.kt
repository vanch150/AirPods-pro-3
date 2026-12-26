package me.kavishdevar.librepods.pixel

import me.kavishdevar.librepods.audio.WavWriter
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.bluetooth.aacp.packet.AudioSourcePacket
import me.kavishdevar.librepods.core.bluetooth.aacp.packet.ConnectedDevicesPacket
import me.kavishdevar.librepods.core.bluetooth.aacp.packet.RenamePacket
import me.kavishdevar.librepods.core.bluetooth.aacp.types.AudioSourceType
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ConnectedDevice
import me.kavishdevar.librepods.core.data.apple.AppleMotionReport
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.AppleMetadata
import me.kavishdevar.librepods.core.utils.GestureDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/** Regression tests for docs/AUDIT_v2.0.0-alpha.8.md */
class AuditFixesTest {

    /** Feeds samples to the detector the way the 40 ms head tracking stream does. */
    private class GestureFeed {
        private val detector = GestureDetector()
        private val process = GestureDetector::class.java
            .getDeclaredMethod("processReport", AppleMotionReport::class.java)
            .apply { isAccessible = true }
        private var nowMs = 1_000L
        var result: Boolean? = null
            private set

        init {
            GestureDetector::class.java.getDeclaredField("isRunning").apply { isAccessible = true }
                .setBoolean(detector, true)
            // Keeps the audible feedback (Dispatchers.Main) out of a JVM test
            GestureDetector::class.java.getDeclaredField("lastFeedbackTimeMs").apply { isAccessible = true }
                .setLong(detector, Long.MAX_VALUE / 2)
            still(200)
        }

        private fun sample(pitch: Float, yaw: Float) {
            val report = AppleMotionReport(
                version = 5, flags = 0,
                sensorTimestampUs = nowMs.toULong() * 1000UL,
                quaternion = listOf(0.1f, 0.2f, 0.3f, 0.927f),
                rotationRate = listOf(pitch, 0f, yaw), // gravity along Z: yaw is Z, pitch is X
                biasCovariance = listOf(0f, 0f, 0f),
                auxiliaryStatus = null, gyroBias = null,
                userAcceleration = listOf(0f, 0f, 0f),
                filteredAcceleration = listOf(0f, 0f, 1f),
                quiescentNoise = 0f, quiescentMode = 0, sequence = 1,
                pitchDegrees = 0f, yawDegrees = 0f, dropped = false
            )
            val r = process.invoke(detector, report) as Boolean?
            if (result == null) result = r
            nowMs += 40
        }

        fun still(ms: Int) = repeat(ms / 40) { sample(0f, 0f) }

        fun swing(pitchPeak: Float, yawPeak: Float, halfCycles: Int, halfCycleMs: Int = 240) = apply {
            val n = halfCycles * halfCycleMs / 40
            repeat(n) {
                val s = sin(PI * (it + 0.5) * 40 / halfCycleMs).toFloat()
                sample(pitchPeak * s, yawPeak * s)
            }
        }
    }

    @Test
    fun nodAndShake_areRecognised() {
        assertEquals(true, GestureFeed().swing(1.5f, 0f, 5).result)
        assertEquals(false, GestureFeed().swing(0f, 1.5f, 5).result)
    }

    @Test
    fun nod_afterDiagonalGlance_isStillRecognised() {
        for (nod in listOf(0.8f, 1.2f, 1.8f)) {
            val feed = GestureFeed().swing(1.6f, 1.6f, 1)
            feed.still(400)
            assertEquals("nod $nod", true, feed.swing(nod, 0f, 6).result)
        }
    }

    @Test
    fun nod_afterSlowDrift_isStillRecognised() {
        val feed = GestureFeed().swing(0f, 0.5f, 1)
        feed.still(1200)
        assertEquals(true, feed.swing(0.6f, 0f, 7).result)
    }

    @Test
    fun diagonalMovement_isNotAGesture() {
        assertNull(GestureFeed().swing(1.6f, 1.6f, 6).result)
    }

    @Test
    fun toggleMode_doesNotCountDisallowedOff() {
        // Off + Transparency + ANC, Off not allowed on the AirPods: only two usable modes left
        assertEquals(0x07, AppleDevice.computeToggledListeningMode(0x07, 0x02, allowOff = false))
        assertEquals(0x05, AppleDevice.computeToggledListeningMode(0x07, 0x02, allowOff = true))
    }

    @Test
    fun nextMode_followsConfiguredModes() {
        fun next(current: Int, mask: Int, off: Boolean = false, adaptive: Boolean = true) =
            AppleDevice.nextListeningMode(current, mask, off, adaptive)

        // Transparency + ANC only: Adaptive is skipped
        assertEquals(2, next(3, 0x06))
        assertEquals(3, next(2, 0x06))
        // A mode outside the cycle goes to the first configured one
        assertEquals(3, next(4, 0x06))
        // Off only when allowed, Adaptive only when supported
        assertEquals(1, next(2, 0x07, off = true))
        assertEquals(3, next(2, 0x07, off = false))
        assertEquals(2, next(3, 0x0E, adaptive = false))
        // Unusable mask (Off + ANC, Off not allowed) falls back to all modes instead of getting stuck
        assertEquals(3, next(2, 0x03))
    }

    @Test
    fun audioSource_macIsReversedAndTypeParsed() {
        val packet = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x0E, 0x00,
            0x66, 0x55, 0x44, 0x33, 0x22, 0x11, 0x02, 0x00
        )
        val source = AudioSourcePacket.parse(packet).audioSource
        assertEquals("11:22:33:44:55:66", source.mac.value)
        assertEquals(AudioSourceType.MEDIA, source.type)
    }

    @Test
    fun connectedDevices_keepKnownType() {
        val packet = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x2E, 0x00,
            0x00, 0x00, 0x01,
            0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x01, 0x02
        )
        val known = listOf(ConnectedDevice(MacAddress("11:22:33:44:55:66"), 0, 0, "Mac"))
        assertEquals("Mac", ConnectedDevicesPacket.parse(packet, known).connectedDevices.single().type)
        assertNull(ConnectedDevicesPacket.parse(packet).connectedDevices.single().type)
    }

    @Test
    fun rename_reportsTheNameActuallySent() {
        assertEquals("AirPods", RenamePacket.create("AirPods").encodedName)
        assertEquals("я".repeat(127), RenamePacket.create("я".repeat(200)).encodedName)
    }

    @Test
    fun firmwareMajor_readsAllDigits() {
        // Marketing strings
        assertEquals(8, AppleMetadata(version3 = "8B39").firmwareMajor)
        assertEquals(9, AppleMetadata(version3 = "9B47").firmwareMajor)
        assertEquals(10, AppleMetadata(version3 = "10A123").firmwareMajor)
        assertEquals(8, AppleMetadata(version3 = "8.1.2").firmwareMajor)
        // Apple packed 24-bit numeric firmware strings (AirPods Pro 3 reports "8454688" = 0x810220 = 8B34)
        assertEquals(8, AppleMetadata(version3 = "8454688").firmwareMajor)
        assertEquals(9, AppleMetadata(version3 = "9503472").firmwareMajor)
        assertEquals(10, AppleMetadata(version3 = "10487728").firmwareMajor)
        assertEquals(7, AppleMetadata(version3 = "7344912").firmwareMajor)
        // Small numeric and empty/invalid strings
        assertEquals(8, AppleMetadata(version3 = "8").firmwareMajor)
        assertEquals(10, AppleMetadata(version3 = "10").firmwareMajor)
        assertNull(AppleMetadata(version3 = "").firmwareMajor)
        assertNull(AppleMetadata(version3 = "   ").firmwareMajor)
    }

    @Test
    fun wav_headerIsValidEvenWithoutClose() {
        val file = File.createTempFile("audit", ".wav")
        fun dataSize() = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).getInt(40)
        try {
            val writer = WavWriter(file)
            repeat(100) { writer.write(ByteArray(3_840)) } // 3 s, never closed yet
            assert(dataSize() >= 256_000) { "header not updated while recording: ${dataSize()}" }
            assertEquals(44L + 384_000L, file.length())

            writer.close()
            assertEquals(384_000, dataSize())

            writer.write(ByteArray(10)) // a late frame after close is ignored, not an IOException
            writer.close()
            assertEquals(384_000, dataSize())
        } finally {
            file.delete()
        }
    }
}
