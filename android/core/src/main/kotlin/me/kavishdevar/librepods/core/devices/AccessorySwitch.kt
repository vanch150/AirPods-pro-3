package me.kavishdevar.librepods.core.devices

private const val SWITCH_ON: Byte = 0x01
private const val SWITCH_OFF: Byte = 0x02

/**
 * On/off settings live both in this app and in the AirPods, where any other connected device can change
 * them. The choice made here wins: returns the value to send so the AirPods follow it, or null when
 * they already do, have not reported anything, or the user never touched the switch.
 */
fun switchValueToSend(saved: Boolean?, reported: Byte?): Byte? {
    if (saved == null || reported == null) return null
    val wanted = if (saved) SWITCH_ON else SWITCH_OFF
    return if (reported == wanted) null else wanted
}
