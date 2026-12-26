package me.kavishdevar.librepods.core.devices

import kotlinx.serialization.Serializable
import me.kavishdevar.librepods.core.data.apple.DeviceColor

@Serializable
data class AppleMetadata(
    override val name: String = "",

    val model: AirPodsModel = AirPodsModel.UNKNOWN,
    val modelName: String = "",
    val modelNumber: String = "",
    val manufacturer: String = "",

    val serialNumber: String = "",
    val leftSerialNumber: String = "",
    val rightSerialNumber: String = "",

    val version1: String = "",
    val version2: String = "",
    val version3: String = "",

    val hardwareRevision: String = "",
    val updaterIdentifier: String = "",

    val color: DeviceColor = DeviceColor.Unknown
): DeviceMetadata {
    /** "8B39" -> 8, "10A123" -> 10, "" -> null */
    val firmwareMajor: Int?
        get() = version3.takeWhile { it.isDigit() }.toIntOrNull()

    override val iconName: String
        get() = AirPodsSpecs.getSpec(model).genericIconName
}
