package me.kavishdevar.librepods.core.bluetooth.aacp.types

import me.kavishdevar.librepods.core.data.StemPressBud
import me.kavishdevar.librepods.core.data.StemPressType

sealed interface AppleEvent {
    data class StemPress(
        val pressType: StemPressType,
        val bud: StemPressBud
    ): AppleEvent

    data class ShowNearbyUi(
        val sender: String
    ): AppleEvent

    data class OwnershipToFalseRequest(
        val sender: String,
        val reverseTapped: Boolean
    ): AppleEvent

}
