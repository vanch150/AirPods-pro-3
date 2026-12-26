package me.kavishdevar.librepods.data.app

import kotlinx.serialization.Serializable

@Serializable
data class IslandSettings(
    val enableExpanded: Boolean = true,
    val keepCompactVisible: Boolean = false,

    val showListeningModeControl: Boolean = false,

    /** Show the third-party Material Capsule instead of our island */
    val showInMaterialCapsule: Boolean = false,

    val expandedHeight: Float = 320f,
    val expandedWidth: Float = 960f,
    val expandedBorderRadius: Float = 88f,
    val expandedBorderWidth: Float = 0f,
    val expandedBackgroundColor: OverlayBackgroundColor = OverlayBackgroundColor.Default(OverlayType.Island),
    val expandedBackgroundAlpha: Float = 0.96f,
    val expandedUseMonochrome: Boolean = false,
    val expandedOpenAppOnTap: Boolean = false,
    val expandedBatteryStyle: OverlayBatteryStyle = OverlayBatteryStyle.CIRCLE_TEXT,

    val fontSize: Float = 20f,

    val compactHeight: Float = 96f,
    val compactWidth: Float = 420f,
    val compactBorderRadius: Float = 100f,
    val compactBorderWidth: Float = 1f,
    val compactBackgroundColor: OverlayBackgroundColor = OverlayBackgroundColor.Default(OverlayType.Island),
    val compactBackgroundAlpha: Float = 1f,
    val compactUseMonochrome: Boolean = false,
    val compactOpenAppOnTap: Boolean = true,
    val compactBatteryStyle: OverlayBatteryStyle = OverlayBatteryStyle.CIRCLE,

    val offsetY: Float = 26f,
    val offsetX: Float = 0f
)
