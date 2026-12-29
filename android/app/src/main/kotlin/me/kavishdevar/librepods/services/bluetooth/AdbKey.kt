package me.kavishdevar.librepods.services.bluetooth

import android.annotation.SuppressLint
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager
import javax.security.auth.x500.X500Principal

/** The key by which the phone recognises this app when it asks for debugging. It never leaves the Android Keystore. */
internal class AdbKey private constructor(private val key: PrivateKey, private val certificate: X509Certificate) {
    /** The answer to the question of adb whether this is a key it knows. */
    fun sign(token: ByteArray): ByteArray = Signature.getInstance("NONEwithRSA").run {
        initSign(key)
        update(SHA1_PREFIX + token)
        sign()
    }

    fun publicKey(): ByteArray = "${Base64.getEncoder().encodeToString(encode(certificate.publicKey as RSAPublicKey))} PixelPods\u0000".toByteArray()

    fun sslContext(): SSLContext = SSLContext.getInstance("TLSv1.3").apply {
        init(arrayOf(Keys()), arrayOf(ThisPhone), SecureRandom())
    }

    private inner class Keys : X509ExtendedKeyManager() {
        override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
        override fun chooseEngineClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
        override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
        override fun getCertificateChain(alias: String?) = arrayOf(certificate)
        override fun getPrivateKey(alias: String?) = key
        override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        override fun getServerAliases(type: String?, issuers: Array<out Principal>?): Array<String>? = null
    }

    /** The other end is this phone itself, reached without a network. Its certificate is made anew and signed by nobody. */
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private object ThisPhone : X509ExtendedTrustManager() {
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?, socket: Socket?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?, engine: SSLEngine?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?, socket: Socket?) = Unit
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?, engine: SSLEngine?) = Unit
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {
        private const val ALIAS = "adb"
        private const val STORE = "AndroidKeyStore"
        private const val BITS = 2048

        /** Says that the 20 bytes after it are a SHA-1 sum. */
        private val SHA1_PREFIX = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)

        @Synchronized
        fun get(): AdbKey {
            val store = KeyStore.getInstance(STORE).apply { load(null) }
            if (!store.containsAlias(ALIAS)) create()
            return AdbKey(store.getKey(ALIAS, null) as PrivateKey, store.getCertificate(ALIAS) as X509Certificate)
        }

        private fun create() {
            val purposes = KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            val spec = KeyGenParameterSpec.Builder(ALIAS, purposes)
                .setKeySize(BITS)
                .setCertificateSubject(X500Principal("CN=PixelPods"))
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                // TLS pads by itself and needs the bare operation
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(false)
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, STORE).apply { initialize(spec) }.generateKeyPair()
        }

        /** The way adb writes a public key: sizes and numbers it needs for a quick check, the lowest byte first. */
        fun encode(key: RSAPublicKey): ByteArray {
            val word = BigInteger.ONE.shiftLeft(32)
            val bytes = BITS / 8
            return ByteBuffer.allocate(4 + 4 + bytes + bytes + 4).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(bytes / 4)
                .putInt(word.subtract(key.modulus.modInverse(word)).toInt())
                .put(littleEndian(key.modulus, bytes))
                .put(littleEndian(BigInteger.ONE.shiftLeft(BITS * 2).mod(key.modulus), bytes))
                .putInt(key.publicExponent.toInt())
                .array()
        }

        private fun littleEndian(number: BigInteger, size: Int): ByteArray =
            number.toByteArray().reversedArray().copyOf(size)
    }
}
