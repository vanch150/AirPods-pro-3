package me.kavishdevar.librepods.pixel

import me.kavishdevar.librepods.services.bluetooth.AdbKey
import me.kavishdevar.librepods.services.bluetooth.AdbMessage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey

class AdbProtocolTest {
    @Test
    fun `a message is read the way it was written`() {
        val bytes = AdbMessage(AdbMessage.CONNECT, 0x01000001, 4096, "host::\u0000".toByteArray()).toBytes()
        assertEquals("CNXN", bytes.copyOf(4).decodeToString())
        val message = AdbMessage.read(bytes.inputStream())
        assertEquals(AdbMessage.CONNECT, message.command)
        assertEquals(0x01000001, message.arg0)
        assertEquals(4096, message.arg1)
        assertArrayEquals("host::\u0000".toByteArray(), message.data)
    }

    @Test
    fun `something else on the port is not taken for adb`() {
        assertThrows(IOException::class.java) { AdbMessage.read("HTTP/1.1 400 Bad Request\r\n\r\n".byteInputStream()) }
    }

    @Test
    fun `the public key has the numbers adb checks with`() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public as RSAPublicKey
        val buffer = ByteBuffer.wrap(AdbKey.encode(key)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(524, buffer.capacity())
        assertEquals(64, buffer.getInt())
        val inverse = buffer.getInt()
        val modulus = ByteArray(256).also(buffer::get)
        val square = ByteArray(256).also(buffer::get)
        assertEquals(65537, buffer.getInt())
        assertEquals(-1, inverse * key.modulus.toInt())
        assertEquals(key.modulus, BigInteger(1, modulus.reversedArray()))
        assertEquals(BigInteger.TWO.pow(4096).mod(key.modulus), BigInteger(1, square.reversedArray()))
    }
}
