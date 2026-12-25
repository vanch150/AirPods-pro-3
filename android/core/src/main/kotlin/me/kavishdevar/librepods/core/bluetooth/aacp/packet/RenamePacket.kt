package me.kavishdevar.librepods.core.bluetooth.aacp.packet

import me.kavishdevar.librepods.core.bluetooth.aacp.types.MessageOpcode
import me.kavishdevar.librepods.core.devices.PacketDestination

data class RenamePacket(
    val name: String,
    override val destination: PacketDestination = PacketDestination.DEVICE,
): AACPPacket {
    override val type: AACPPacketType = AACPPacketType.MESSAGE
    override val service: Byte = 0x04

    override val opcode = MessageOpcode.RENAME

    private val nameBytes: ByteArray = name.toByteArray(Charsets.UTF_8).let { bytes ->
        if (bytes.size <= 255) {
            bytes
        } else {
            // Back up to a valid UTF-8 codepoint boundary so multi-byte chars are never split
            var end = 255
            while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
            bytes.copyOf(end)
        }
    }

    // Apple AAP format: 04 00 04 00 1A 00 01 [lenLo] [lenHi] [utf8Bytes]
    override val payload: ByteArray = byteArrayOf(
        0x01,
        (nameBytes.size and 0xFF).toByte(),
        ((nameBytes.size shr 8) and 0xFF).toByte()
    ) + nameBytes

    companion object {
        fun create(
            name: String,
            destination: PacketDestination = PacketDestination.DEVICE
        ): RenamePacket {
            return RenamePacket(
                name = name,
                destination = destination,
            )
        }
    }
}
