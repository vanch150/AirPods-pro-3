package me.kavishdevar.librepods.pixel

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import me.kavishdevar.librepods.core.devices.AppleSettings
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatterySource
import me.kavishdevar.librepods.core.devices.BatteryStatus
import me.kavishdevar.librepods.data.app.IslandSettings
import me.kavishdevar.librepods.database.Converters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MaterialCapsuleTest {
    private fun battery(component: BatteryComponent, level: Int, timestamp: Long = 0L) =
        Battery(component, level, BatteryStatus.NOT_CHARGING, BatterySource.entries.first(), timestamp)

    @Test
    fun `lowest bud is shown and the case is ignored`() {
        assertEquals(
            60,
            MaterialCapsule.budsBattery(
                listOf(
                    battery(BatteryComponent.LEFT, 80),
                    battery(BatteryComponent.RIGHT, 60),
                    battery(BatteryComponent.CASE, 10)
                )
            )
        )
    }

    @Test
    fun `unknown bud level is not shown as zero`() {
        assertEquals(
            75,
            MaterialCapsule.budsBattery(
                listOf(battery(BatteryComponent.LEFT, 0), battery(BatteryComponent.RIGHT, 75))
            )
        )
        assertNull(MaterialCapsule.budsBattery(listOf(battery(BatteryComponent.CASE, 90))))
        assertNull(MaterialCapsule.budsBattery(emptyList()))
    }

    /** What an older version, without the newer fields, has stored. */
    @Serializable
    private data class OldSettings(
        val showIslandPopup: Boolean,
        val showBottomSheetPopup: Boolean,
        val hrmAlertThreshold: Int
    )

    @Test
    fun `level from before the connection is not used`() {
        val old = listOf(battery(BatteryComponent.LEFT, 20, timestamp = 100), battery(BatteryComponent.RIGHT, 30, timestamp = 100))
        assertNull(MaterialCapsule.budsBattery(old, sinceMs = 200))
        assertEquals(90, MaterialCapsule.budsBattery(old + battery(BatteryComponent.LEFT, 90, timestamp = 250), sinceMs = 200))
    }

    @Test
    fun `disconnected cached bud does not override active bud level`() {
        val disconnectedLeft = Battery(
            BatteryComponent.LEFT, 25, BatteryStatus.DISCONNECTED, BatterySource.AACP, timestamp = 100L
        )
        val activeRight = battery(BatteryComponent.RIGHT, 85, timestamp = 100L)
        assertEquals(85, MaterialCapsule.budsBattery(listOf(disconnectedLeft, activeRight)))
        // If both buds are disconnected, still falls back to cached non-zero level
        assertEquals(25, MaterialCapsule.budsBattery(listOf(disconnectedLeft)))
    }

    @Serializable
    private sealed interface OldColor {
        @Serializable
        data class Default(val overlayType: String) : OldColor
    }

    /** With the sizes and colours that can no longer be set. */
    @Serializable
    private data class OldIslandSettings(
        val enableExpanded: Boolean,
        val offsetY: Float,
        val expandedBackgroundColor: OldColor,
        val showListeningModeControl: Boolean
    )

    @Test
    fun `island settings saved by an older version survive the update`() {
        val bytes = Converters.cbor.encodeToByteArray(OldIslandSettings(false, 40f, OldColor.Default("Island"), true))
        assertEquals(
            IslandSettings(enableExpanded = false, showListeningModeControl = true),
            Converters.cbor.decodeFromByteArray<IslandSettings>(bytes)
        )
    }

    @Test
    fun `settings saved by an older version survive the update`() {
        val bytes = Converters.cbor.encodeToByteArray(
            OldSettings(showIslandPopup = true, showBottomSheetPopup = false, hrmAlertThreshold = 170)
        )
        val settings = Converters.cbor.decodeFromByteArray<AppleSettings>(bytes)
        assertEquals(
            AppleSettings(showIslandPopup = true, showBottomSheetPopup = false, hrmAlertThreshold = 170),
            settings
        )
    }
}
