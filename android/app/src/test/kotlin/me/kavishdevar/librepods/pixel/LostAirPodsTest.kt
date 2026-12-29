package me.kavishdevar.librepods.pixel

import me.kavishdevar.librepods.core.devices.ComponentStatus
import me.kavishdevar.librepods.core.devices.DeviceComponent
import me.kavishdevar.librepods.core.devices.DeviceComponentState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LostAirPodsTest {
    private fun buds(left: ComponentStatus, right: ComponentStatus) = listOf(
        DeviceComponentState(DeviceComponent.LEFT, left),
        DeviceComponentState(DeviceComponent.RIGHT, right)
    )

    @Test
    fun `the next room is not left behind`() {
        assertFalse(LostAirPods.isLeftBehind(distance = 100f, accuracyHere = 10f, accuracyThere = 10f))
        assertTrue(LostAirPods.isLeftBehind(distance = 130f, accuracyHere = 10f, accuracyThere = 10f))
    }

    @Test
    fun `inaccurate positions need a larger distance`() {
        assertFalse(LostAirPods.isLeftBehind(distance = 400f, accuracyHere = 300f, accuracyThere = 150f))
        assertTrue(LostAirPods.isLeftBehind(distance = 500f, accuracyHere = 300f, accuracyThere = 150f))
    }

    @Test
    fun `only both buds in the case are taken along`() {
        assertTrue(LostAirPods.wereInCase(buds(ComponentStatus.IN_CASE, ComponentStatus.IN_CASE)))
        assertFalse(LostAirPods.wereInCase(buds(ComponentStatus.IN_CASE, ComponentStatus.IN_EAR)))
        assertFalse(LostAirPods.wereInCase(emptyList()))
    }
}
