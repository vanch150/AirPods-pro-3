package me.kavishdevar.librepods.pixel

import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import me.kavishdevar.librepods.core.bluetooth.aacp.packet.RenamePacket
import me.kavishdevar.librepods.core.data.apple.AppleMotionReport
import me.kavishdevar.librepods.core.devices.AirPodsModel
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatterySource
import me.kavishdevar.librepods.core.devices.BatteryStatus
import me.kavishdevar.librepods.core.utils.HeadRateEstimator
import me.kavishdevar.librepods.data.app.IslandSettings
import me.kavishdevar.librepods.data.app.OverlayBackgroundColor
import me.kavishdevar.librepods.data.app.OverlayType
import me.kavishdevar.librepods.data.app.ProximityCardSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelForkUnitTest {

    private val cbor = Cbor {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun sampleBattery(
        component: BatteryComponent,
        level: Int,
        status: BatteryStatus
    ) = Battery(
        component = component,
        level = level,
        status = status,
        source = BatterySource.AACP,
        timestamp = 1766690000000L
    )

    @Test
    fun pixelConfig_cborRoundTrip_preservesAllFields() {
        val original = PixelConfig(
            qsPanelTileOpensSheet = false,
            qsShowBatteryInSubtitle = true,
            shadeNotificationEnabled = false,
            lowBatteryAlertEnabled = true,
            lowBatteryThreshold = 22,
            saveLocationOnDisconnect = true,
            radarHapticsEnabled = false,
            lastLocations = mapOf(
                "AA:BB:CC:DD:EE:FF" to SavedAirPodsLocation(
                    macAddress = "AA:BB:CC:DD:EE:FF",
                    deviceName = "AirPods Pro 3",
                    latitude = 55.7558,
                    longitude = 37.6173,
                    accuracyMeters = 12.5f,
                    timestampMs = 1766690000000L,
                    batterySummary = "Л 85% · П 80% · К 60%"
                )
            ),
            activePresetId = ListeningPreset.STREET.id,
            appAutomationsEnabled = true,
            restoreModeOnAppExit = false,
            autoModeOnEarInsert = 2,
            appRules = defaultAppRules(),
            lastCaseBatteries = mapOf(
                "AA:BB:CC:DD:EE:FF" to CachedCaseBattery(
                    level = 64,
                    charging = true,
                    timestampMs = 1766690123000L
                )
            )
        )

        val encoded = cbor.encodeToByteArray(original)
        val decoded = cbor.decodeFromByteArray<PixelConfig>(encoded)

        assertEquals(original, decoded)
        assertEquals(55.7558, decoded.lastLocations["AA:BB:CC:DD:EE:FF"]!!.latitude, 0.00001)
        assertEquals("Л 85% · П 80% · К 60%", decoded.lastLocations["AA:BB:CC:DD:EE:FF"]!!.batterySummary)
        assertEquals(64, decoded.lastCaseBatteries["AA:BB:CC:DD:EE:FF"]!!.level)
        assertTrue(decoded.lastCaseBatteries["AA:BB:CC:DD:EE:FF"]!!.charging)
    }

    @Test
    fun listeningPresets_haveUniqueIdsAndValidModes() {
        val presets = ListeningPreset.entries
        val ids = presets.map { it.id }
        assertEquals(presets.size, ids.toSet().size)
        presets.forEach { preset ->
            assertTrue("Mode ${preset.listeningMode} out of range", preset.listeningMode in 1..4)
            preset.adaptiveStrength?.let { strength ->
                assertTrue("Adaptive strength $strength out of range", strength in 0..100)
            }
        }
    }

    @Test
    fun defaultAppRules_haveUniquePackagesAndValidModes() {
        val rules = defaultAppRules()
        assertTrue(rules.isNotEmpty())
        assertEquals(rules.size, rules.map { it.packageName }.toSet().size)
        rules.forEach { rule ->
            assertTrue(rule.listeningMode in 1..4)
            assertTrue(rule.appLabel.isNotBlank())
        }
    }

    @Test
    fun lowestBudBattery_prefersBudsOverCaseAndFiltersInvalidZeroes() {
        val mixed = setOf(
            sampleBattery(BatteryComponent.LEFT, 0, BatteryStatus.DISCONNECTED),
            sampleBattery(BatteryComponent.RIGHT, 42, BatteryStatus.NOT_CHARGING),
            sampleBattery(BatteryComponent.CASE, 10, BatteryStatus.NOT_CHARGING)
        )
        val (level, charging) = AirPodsRuntimeHub.lowestBudBattery(mixed)
        assertEquals(42, level)
        assertFalse(charging)

        val onlyCase = setOf(
            sampleBattery(BatteryComponent.LEFT, 0, BatteryStatus.DISCONNECTED),
            sampleBattery(BatteryComponent.CASE, 77, BatteryStatus.CHARGING)
        )
        val (caseLevel, caseCharging) = AirPodsRuntimeHub.lowestBudBattery(onlyCase)
        assertEquals(77, caseLevel)
        assertTrue(caseCharging)

        val empty = setOf(
            sampleBattery(BatteryComponent.LEFT, 0, BatteryStatus.DISCONNECTED),
            sampleBattery(BatteryComponent.RIGHT, 0, BatteryStatus.DISCONNECTED)
        )
        val (noneLevel, noneCharging) = AirPodsRuntimeHub.lowestBudBattery(empty)
        assertNull(noneLevel)
        assertFalse(noneCharging)

        // Cached non-zero level with DISCONNECTED status must still be ignored
        val disconnectedWithStaleLevel = setOf(
            sampleBattery(BatteryComponent.LEFT, 55, BatteryStatus.DISCONNECTED),
            sampleBattery(BatteryComponent.RIGHT, 88, BatteryStatus.NOT_CHARGING),
            sampleBattery(BatteryComponent.CASE, 90, BatteryStatus.CHARGING)
        )
        val (liveLevel, liveCharging) = AirPodsRuntimeHub.lowestBudBattery(disconnectedWithStaleLevel)
        assertEquals(88, liveLevel)
        assertFalse(liveCharging)
    }

    @Test
    fun overlayBackgroundColor_cborRoundTrip_succeedsForAllSubtypes() {
        val variants: List<OverlayBackgroundColor> = listOf(
            OverlayBackgroundColor.Default(OverlayType.Island),
            OverlayBackgroundColor.Default(OverlayType.ProximityCard),
            OverlayBackgroundColor.Surface,
            OverlayBackgroundColor.SurfaceContainer,
            OverlayBackgroundColor.Custom(0xFF1A2B3CL)
        )
        variants.forEach { bg ->
            val island = IslandSettings(
                compactBackgroundColor = bg,
                expandedBackgroundColor = bg
            )
            val decodedIsland = cbor.decodeFromByteArray<IslandSettings>(cbor.encodeToByteArray(island))
            assertEquals(island, decodedIsland)

            val card = ProximityCardSettings(backgroundColor = bg)
            val decodedCard = cbor.decodeFromByteArray<ProximityCardSettings>(cbor.encodeToByteArray(card))
            assertEquals(card, decodedCard)
        }
    }

    @Test
    fun defaultAppRules_useLocaleNeutralAppLabels() {
        val rules = defaultAppRules()
        rules.forEach { rule ->
            val hasCyrillic = rule.appLabel.any { it in '\u0400'..'\u04FF' }
            assertFalse("Default rule ${rule.packageName} should stay locale-neutral", hasCyrillic)
        }
        assertEquals(AirPodsModel.AIRPODS_PRO_3, AirPodsModel.fromModelNumber("A3063"))
    }

    @Test
    fun renamePacket_matchesAppleAapLittleEndianFormatForAsciiAndUtf8() {
        val ascii = RenamePacket.create("AirPods")
        // Header 04 00 04 00 1A 00 + Payload 01 07 00 'A' 'i' 'r' 'P' 'o' 'd' 's'
        val expectedAsciiPayload = byteArrayOf(0x01, 0x07, 0x00) + "AirPods".toByteArray(Charsets.UTF_8)
        assertTrue(expectedAsciiPayload.contentEquals(ascii.payload))
        assertEquals(0x1A.toByte(), ascii.rawPacket[4])
        assertEquals(0x00.toByte(), ascii.rawPacket[5])
        assertEquals(0x01.toByte(), ascii.rawPacket[6])
        assertEquals(0x07.toByte(), ascii.rawPacket[7])
        assertEquals(0x00.toByte(), ascii.rawPacket[8])

        // Cyrillic UTF-8 is 2 bytes per char: length must be byte count, not char count
        val ru = RenamePacket.create("Уши")
        val ruBytes = "Уши".toByteArray(Charsets.UTF_8)
        assertEquals(6, ruBytes.size)
        val expectedRuPayload = byteArrayOf(0x01, 0x06, 0x00) + ruBytes
        assertTrue(expectedRuPayload.contentEquals(ru.payload))

        // Long Cyrillic string (> 255 bytes) must truncate cleanly on UTF-8 boundary (254 bytes, not 255)
        val longRu = RenamePacket.create("А".repeat(140))
        val encodedLen = longRu.payload[1].toInt() and 0xFF
        assertEquals(254, encodedLen)
        assertEquals(3 + 254, longRu.payload.size)
        val decoded = String(longRu.payload.copyOfRange(3, longRu.payload.size), Charsets.UTF_8)
        assertEquals("А".repeat(127), decoded)
    }

    @Test
    fun headRateEstimator_separatesYesAndNoUnderRotatedAirPodsPro3Imu() {
        fun motion(tsMs: Long, omega: List<Float>, gravity: List<Float>) = AppleMotionReport(
            version = 5,
            flags = 0,
            sensorTimestampUs = tsMs.toULong() * 1000UL,
            quaternion = listOf(0.1f, 0.2f, 0.3f, 0.927f),
            rotationRate = omega,
            biasCovariance = listOf(0f, 0f, 0f),
            auxiliaryStatus = null,
            gyroBias = null,
            userAcceleration = listOf(0f, 0f, 0f),
            filteredAcceleration = gravity,
            quiescentNoise = 0f,
            quiescentMode = 0,
            sequence = 1,
            pitchDegrees = 0f,
            yawDegrees = 0f,
            dropped = false
        )

        // Rotated IMU where gravity is mostly along Z (the exact orientation that broke hardcoded rz/0.78x+0.62y)
        val gPro3 = listOf(0.15f, -0.25f, 0.9565f)
        val est = HeadRateEstimator()
        // Prime gravity at rest
        est.update(motion(1000L, listOf(0f, 0f, 0f), gPro3))

        // 1. Shake head "NO" (angular velocity parallel to gravity gPro3)
        val shakeLeft = est.update(motion(1040L, gPro3.map { it * 1.8f }, gPro3))
        val shakeRight = est.update(motion(1240L, gPro3.map { it * -1.8f }, gPro3))
        assertTrue("Expected positive yaw for left shake, got ${shakeLeft.yawRate}", shakeLeft.yawRate > 1.6f)
        assertTrue("Expected negative yaw for right shake, got ${shakeRight.yawRate}", shakeRight.yawRate < -1.6f)
        assertTrue("Pitch leakage during No shake should be near 0, got ${shakeLeft.pitchRate}", kotlin.math.abs(shakeLeft.pitchRate) < 0.1f)

        // 2. Pause then Nod "YES" (angular velocity perpendicular to gravity gPro3)
        // Vector orthogonal to (0.15, -0.25, 0.9565): (0.8575, 0.5145, 0.0) -> dot = 0.15*0.8575 - 0.25*0.5145 = 0.0
        val pitchAxis = listOf(0.8575f, 0.5145f, 0f)
        est.update(motion(2000L, listOf(0f, 0f, 0f), gPro3))
        val nodDown = est.update(motion(2040L, pitchAxis.map { it * 1.6f }, gPro3))
        val nodUp = est.update(motion(2240L, pitchAxis.map { it * -1.6f }, gPro3))
        assertTrue("Expected strong positive pitch for nod down, got ${nodDown.pitchRate}", nodDown.pitchRate > 1.4f)
        assertTrue("Expected strong negative pitch for nod up, got ${nodUp.pitchRate}", nodUp.pitchRate < -1.4f)
        assertTrue("Yaw leakage during Yes nod should be near 0, got ${nodDown.yawRate}", kotlin.math.abs(nodDown.yawRate) < 0.1f)

        // 3. Smooth nod ramp-up after >650ms pause along an orthogonal horizontal axis (tests re-lock fix)
        val orthoAxis = listOf(0.5145f * 0.9565f, -0.8575f * 0.9565f, -0.3001f)
        val oLen = kotlin.math.sqrt(orthoAxis[0] * orthoAxis[0] + orthoAxis[1] * orthoAxis[1] + orthoAxis[2] * orthoAxis[2])
        val orthoUnit = orthoAxis.map { it / oLen }
        est.update(motion(3100L, orthoUnit.map { it * 0.32f }, gPro3))
        val rampPeak = est.update(motion(3140L, orthoUnit.map { it * 1.5f }, gPro3))
        assertTrue("Smooth ramp-up must still re-lock pitch axis, got ${rampPeak.pitchRate}", rampPeak.pitchRate > 1.3f)

        // 4. Primary bud hot-swap flip (dot < 0.70) must snap gravity immediately
        val gSwapped = listOf(-0.78f, 0.62f, 0.0f)
        val afterSwapShake = est.update(motion(3200L, gSwapped.map { it * 1.7f }, gSwapped))
        assertTrue("After bud swap, shake around new gravity must read as yaw, got ${afterSwapShake.yawRate}", afterSwapShake.yawRate > 1.5f)
        assertTrue("Monotonic sampleId must advance", afterSwapShake.sampleId > rampPeak.sampleId)

        // 5. Quaternion fallback when filteredAcceleration is zero
        val quatEst = HeadRateEstimator()
        // q = (0, sin(45°), 0, cos(45°)) -> world Z in sensor frame is (-1, 0, 0)
        val q90Y = listOf(0f, 0.7071068f, 0f, 0.7071068f)
        val quatShake = quatEst.update(
            motion(4000L, listOf(-1.5f, 0f, 0f), listOf(0f, 0f, 0f)).copy(quaternion = q90Y)
        )
        assertTrue("Quaternion fallback should measure yaw along (-1,0,0), got ${quatShake.yawRate}", quatShake.yawRate > 1.3f)
    }

    @Test
    fun listeningModeConfigs_defaultsAndTogglesSafelyWhenFirmwareOmits0x1A() {
        // AirPods Pro 3 default cycle when 0x1A has not been pushed yet -> Transp (0x04) + Adaptive (0x08) + ANC (0x02)
        val defaultPro3 = AppleDevice.resolveListeningModeConfigs(raw = 0, supportsAdaptive = true)
        assertEquals(0x0E, defaultPro3)

        // Legacy ANC-only buds default -> Transp (0x04) + ANC (0x02)
        assertEquals(0x06, AppleDevice.resolveListeningModeConfigs(raw = 0, supportsAdaptive = false))

        // Explicit firmware mask must be respected verbatim
        assertEquals(0x07, AppleDevice.resolveListeningModeConfigs(raw = 0x07, supportsAdaptive = true))

        // Unchecking Adaptive from default 0x0E yields 0x06 (Transparency + ANC), NOT single-bit corruption
        val withoutAdaptive = AppleDevice.computeToggledListeningMode(defaultPro3, 0x08)
        assertEquals(0x06, withoutAdaptive)

        // Cannot drop below 2 modes when toggling ANC off from 0x06
        assertEquals(0x06, AppleDevice.computeToggledListeningMode(withoutAdaptive, 0x02))

        // Re-enabling Adaptive restores 0x0E
        assertEquals(0x0E, AppleDevice.computeToggledListeningMode(withoutAdaptive, 0x08))
    }
}
