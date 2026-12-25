package me.kavishdevar.librepods.data.app

import kotlinx.serialization.Serializable

@Serializable
data class ProximityCardSettings(
    val width: Float = 1040f,
    val height: Float = 1140f,

    val borderRadius: Float = 88f,
    val borderWidth: Float = 0f,

    val backgroundColor: OverlayBackgroundColor = OverlayBackgroundColor.Default(OverlayType.ProximityCard),
    val backgroundAlpha: Float = 0.96f,

    val showConnectButton: Boolean = true,

    val batteryStyle: OverlayBatteryStyle = OverlayBatteryStyle.CIRCLE_TEXT,

    val offsetY: Float = 44f,

    val centerOnTablet: Boolean = true,

    val useVideo: Boolean = false,

    val requireBothBudsInCase: Boolean = true,

    val showCloseButton: Boolean = true
)
