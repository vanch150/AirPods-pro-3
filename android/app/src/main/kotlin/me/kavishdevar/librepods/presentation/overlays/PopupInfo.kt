package me.kavishdevar.librepods.presentation.overlays

import android.content.Context
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.devices.AirPodsSpecs
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.pixel.MaterialCapsule

private fun name(context: Context, device: AppleDevice) =
    device.metadata.value.name.ifBlank { context.getString(R.string.find_unknown_airpods) }

fun islandInfo(context: Context, device: AppleDevice): IslandInfo {
    val state = device.state.value
    fun control(id: ControlCommandIdentifier) = state.controlStates[id]?.getOrNull(0)?.toInt()
    return IslandInfo(
        name = name(context, device),
        image = AirPodsSpecs.getSpec(device.metadata.value.model).primaryImageRes,
        battery = MaterialCapsule.budsBattery(state.battery),
        listeningMode = control(ControlCommandIdentifier.LISTENING_MODE) ?: 3,
        offAllowed = control(ControlCommandIdentifier.ALLOW_OFF_OPTION) == 1,
        adaptiveStrength = control(ControlCommandIdentifier.AUTO_ANC_STRENGTH) ?: 50
    )
}

fun caseCardInfo(context: Context, device: AppleDevice): CaseCardInfo {
    val spec = AirPodsSpecs.getSpec(device.metadata.value.model)
    return CaseCardInfo(
        name = name(context, device),
        budsImage = spec.primaryImageRes,
        caseImage = spec.caseImageRes,
        batteries = device.state.value.battery,
        connected = device.connectionState.value == ConnectionState.CONNECTED
    )
}
