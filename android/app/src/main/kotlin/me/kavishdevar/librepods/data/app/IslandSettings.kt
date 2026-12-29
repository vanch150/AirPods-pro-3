package me.kavishdevar.librepods.data.app

import kotlinx.serialization.Serializable

@Serializable
data class IslandSettings(
    val enableExpanded: Boolean = true,
    val keepCompactVisible: Boolean = false,

    val showListeningModeControl: Boolean = false,

    /** Show the third-party Material Capsule instead of our island */
    val showInMaterialCapsule: Boolean = false
)
