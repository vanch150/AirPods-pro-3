package me.kavishdevar.librepods.data

enum class AirPodsNotifications(val action: String) {
    AIRPODS_CONNECTED("me.kavishdevar.librepods.pixel.AIRPODS_CONNECTED"),
    ANC_DATA("me.kavishdevar.librepods.pixel.ANC_DATA"),
    AIRPODS_DISCONNECTED("me.kavishdevar.librepods.pixel.AIRPODS_DISCONNECTED"),
}
