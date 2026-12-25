package me.kavishdevar.librepods.pixel

import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatterySource
import me.kavishdevar.librepods.core.devices.BatteryStatus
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
            appRules = defaultAppRules()
        )

        val encoded = cbor.encodeToByteArray(original)
        val decoded = cbor.decodeFromByteArray<PixelConfig>(encoded)

        assertEquals(original, decoded)
        assertEquals(55.7558, decoded.lastLocations["AA:BB:CC:DD:EE:FF"]!!.latitude, 0.00001)
        assertEquals("Л 85% · П 80% · К 60%", decoded.lastLocations["AA:BB:CC:DD:EE:FF"]!!.batterySummary)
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
    }
}
