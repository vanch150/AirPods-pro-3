package me.kavishdevar.librepods.pixel

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import me.kavishdevar.librepods.core.devices.AppleSettings
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatterySource
import me.kavishdevar.librepods.core.devices.BatteryStatus
import me.kavishdevar.librepods.database.Converters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MaterialCapsuleTest {
    private fun battery(component: BatteryComponent, level: Int) =
        Battery(component, level, BatteryStatus.NOT_CHARGING, BatterySource.entries.first(), 0L)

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
