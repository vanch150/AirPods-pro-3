package me.kavishdevar.librepods.services.bluetooth

import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

/** One message of the protocol of adb, see packages/modules/adb/protocol.txt in Android. */
internal class AdbMessage(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray = ByteArray(0)) {
    fun toBytes(): ByteArray = ByteBuffer.allocate(HEADER + data.size).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(command).putInt(arg0).putInt(arg1).putInt(data.size)
        .putInt(data.sumOf { it.toInt() and 0xFF })
        .putInt(command.inv())
        .put(data)
        .array()

    companion object {
        const val HEADER = 24
        const val MAX_DATA = 256 * 1024

        const val CONNECT = 0x4e584e43
        const val AUTH = 0x48545541
        const val START_TLS = 0x534c5453
        const val OPEN = 0x4e45504f
        const val OKAY = 0x59414b4f
        const val WRITE = 0x45545257
        const val CLOSE = 0x45534c43

        fun read(input: InputStream): AdbMessage {
            val stream = DataInputStream(input)
            val header = ByteBuffer.wrap(ByteArray(HEADER).also { stream.readFully(it) }).order(ByteOrder.LITTLE_ENDIAN)
            val command = header.getInt()
            val arg0 = header.getInt()
            val arg1 = header.getInt()
            val size = header.getInt()
            header.getInt()
            if (header.getInt() != command.inv() || size !in 0..MAX_DATA) throw IOException("This is not adb")
            return AdbMessage(command, arg0, arg1, ByteArray(size).also { stream.readFully(it) })
        }
    }
}

/** The phone does not know the key of this app. */
internal class AdbRefusedException(cause: Throwable? = null) : IOException("adb refused the key", cause)

/** The app debugging its own phone, the way a computer does it over a cable. */
internal class AdbConnection private constructor(private var socket: Socket) : Closeable {
    private var input: InputStream = socket.getInputStream()
    private var output: OutputStream = socket.getOutputStream()

    private fun send(command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
        output.write(AdbMessage(command, arg0, arg1, data).toBytes())
        output.flush()
    }

    private fun send(command: Int, arg0: Int, arg1: Int, text: String) = send(command, arg0, arg1, "$text\u0000".toByteArray())

    private fun greet(key: AdbKey, mayAsk: Boolean) {
        send(AdbMessage.CONNECT, VERSION, AdbMessage.MAX_DATA, "host::")
        var signed = false
        while (true) {
            val message = AdbMessage.read(input)
            when (message.command) {
                AdbMessage.CONNECT -> return
                AdbMessage.START_TLS -> return encrypt(key)
                AdbMessage.AUTH if !signed -> {
                    signed = true
                    send(AdbMessage.AUTH, AUTH_SIGNATURE, 0, key.sign(message.data))
                }
                AdbMessage.AUTH if mayAsk -> {
                    // Now Android asks the user
                    socket.soTimeout = ANSWER_MS
                    send(AdbMessage.AUTH, AUTH_PUBLIC_KEY, 0, key.publicKey())
                    if (AdbMessage.read(input).command != AdbMessage.CONNECT) throw AdbRefusedException()
                    socket.soTimeout = TIMEOUT_MS
                    return
                }
                else -> throw AdbRefusedException()
            }
        }
    }

    private fun encrypt(key: AdbKey) {
        send(AdbMessage.START_TLS, TLS_VERSION, 0)
        val secure = key.sslContext().socketFactory.createSocket(socket, HOST, socket.port, true) as SSLSocket
        try {
            secure.startHandshake()
            socket = secure
            input = secure.inputStream
            output = secure.outputStream
            if (AdbMessage.read(input).command != AdbMessage.CONNECT) throw AdbRefusedException()
        } catch (e: SSLException) {
            throw AdbRefusedException(e)
        } catch (e: EOFException) {
            throw AdbRefusedException(e)
        }
    }

    /** Runs [command] and returns what it has printed. Without a terminal, whose end would take a process left behind with it. */
    fun shell(command: String): String = open("shell,raw:$command")

    /** Debugging goes back to the cable. Ends this connection. */
    fun closePort() {
        try {
            open("usb:")
        } catch (_: IOException) {
            // It restarts at once
        }
    }

    private fun open(service: String): String {
        send(AdbMessage.OPEN, STREAM, 0, service)
        val printed = StringBuilder()
        while (true) {
            val message = AdbMessage.read(input)
            when (message.command) {
                AdbMessage.WRITE -> {
                    printed.append(message.data.decodeToString())
                    send(AdbMessage.OKAY, STREAM, message.arg0)
                }
                AdbMessage.CLOSE -> return printed.toString()
            }
        }
    }

    override fun close() {
        try {
            socket.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        private const val HOST = "127.0.0.1"
        private const val VERSION = 0x01000001
        private const val TLS_VERSION = 0x01000000
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_PUBLIC_KEY = 3
        private const val STREAM = 1
        private const val TIMEOUT_MS = 15_000
        private const val ANSWER_MS = 90_000

        /** With [mayAsk] Android asks the user about a key it does not know, otherwise it is refused. */
        fun open(port: Int, key: AdbKey, mayAsk: Boolean = false): AdbConnection {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.soTimeout = TIMEOUT_MS
                socket.connect(InetSocketAddress(HOST, port), TIMEOUT_MS)
                return AdbConnection(socket).apply { greet(key, mayAsk) }
            } catch (e: Exception) {
                socket.close()
                throw e
            }
        }
    }
}
