package app.speedstrip.car

import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/**
 * The app's ADB identity: a 2048-bit RSA key, stored as PEM PKCS#8 in `adbkey` (the same file the
 * previous version wrote, so a key the head unit already trusts keeps working).
 */
class AdbKeys(private val privateKey: PrivateKey, val publicKey: RSAPublicKey) {

    /** AUTH(RSAPUBLICKEY) payload: base64 of the 524-byte mincrypt key, a host id and a NUL. */
    val publicKeyPayload: ByteArray =
        (Base64.getEncoder().encodeToString(mincryptBytes(publicKey)) + " speedstrip@dilink\u0000")
            .toByteArray(Charsets.UTF_8)

    /** Answers adbd's AUTH token: PKCS#1 v1.5 signature over the SHA-1 DigestInfo prefix + token. */
    fun sign(token: ByteArray): ByteArray {
        val signature = Signature.getInstance("NONEwithRSA")
        signature.initSign(privateKey)
        signature.update(SHA1_DIGEST_INFO)
        signature.update(token)
        return signature.sign()
    }

    companion object {
        private val SHA1_DIGEST_INFO = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
        )
        private const val KEY_WORDS = 64 // 2048 bits

        fun loadOrCreate(dir: File): AdbKeys {
            val file = File(dir, "adbkey")
            if (!file.exists()) {
                dir.mkdirs()
                val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(KEY_WORDS * 32) }.genKeyPair()
                val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(pair.private.encoded)
                file.writeText("-----BEGIN PRIVATE KEY-----\n$body\n-----END PRIVATE KEY-----\n")
            }
            val der = file.readText()
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replace(Regex("\\s+"), "")
            val factory = KeyFactory.getInstance("RSA")
            val private = factory.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(der)))
            val crt = private as RSAPrivateCrtKey
            val public = factory.generatePublic(RSAPublicKeySpec(crt.modulus, crt.publicExponent)) as RSAPublicKey
            return AdbKeys(private, public)
        }

        /**
         * Android's mincrypt RSAPublicKey struct, little-endian:
         * len (words) | n0inv = -1/n[0] mod 2^32 | n[64] | rr[64] = R^2 mod n (R = 2^2048) | exponent.
         */
        fun mincryptBytes(key: RSAPublicKey): ByteArray {
            val r32 = BigInteger.ONE.shiftLeft(32)
            var n = key.modulus
            val n0inv = n.mod(r32).modInverse(r32).negate().mod(r32)
            var rr = BigInteger.ONE.shiftLeft(KEY_WORDS * 32 * 2).mod(n)
            val buf = ByteBuffer.allocate(4 + 4 + KEY_WORDS * 4 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(KEY_WORDS)
            buf.putInt(n0inv.toInt())
            repeat(KEY_WORDS) {
                buf.putInt(n.mod(r32).toInt())
                n = n.shiftRight(32)
            }
            repeat(KEY_WORDS) {
                buf.putInt(rr.mod(r32).toInt())
                rr = rr.shiftRight(32)
            }
            buf.putInt(key.publicExponent.toInt())
            return buf.array()
        }
    }
}
