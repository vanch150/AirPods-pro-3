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
    /**
     * Parses the major firmware branch from [version3]:
     * - Marketing strings: "8B39" -> 8, "9B47" -> 9, "10A123" -> 10, "8.1.2" -> 8
     * - Apple's packed 24-bit numeric codes (major << 20 | ...): "8454688" (0x810220 = 8B34) -> 8,
     *   "9503472" (0x9102F0 = 9B47) -> 9, "10487728" (0xA007B0 = 10A123) -> 10
     * - Empty/unparseable -> null
     */
    val firmwareMajor: Int?
        get() {
            val raw = version3.trim()
            if (raw.isEmpty()) return null
            val digits = raw.takeWhile { it.isDigit() }
            if (digits.isEmpty()) return null
            if (digits.length < raw.length) {
                return digits.toIntOrNull()?.takeIf { it in 1..99 }
            }
            val numeric = digits.toLongOrNull() ?: return null
            return when {
                numeric in 1L..99L -> numeric.toInt()
                numeric >= 0x100000L -> (numeric shr 20).toInt().takeIf { it in 1..99 }
                else -> digits.first().digitToIntOrNull()
            }
        }

    override val iconName: String
        get() = AirPodsSpecs.getSpec(model).genericIconName
}
