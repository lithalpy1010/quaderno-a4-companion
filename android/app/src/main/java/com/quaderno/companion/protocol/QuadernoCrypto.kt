package com.quaderno.companion.protocol

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure JVM/Android implementation of the Sony Digital Paper / Fujitsu Quaderno Gen 2
 * pairing & authentication cryptography (matches dpt-rp1-py byte-for-byte).
 */
object QuadernoCrypto {
    private val random = SecureRandom()

    // RFC 3526 Group 14 (2048-bit MODP Diffie-Hellman prime)
    val DH_PRIME: BigInteger = BigInteger(
        "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD1" +
            "29024E088A67CC74020BBEA63B139B22514A08798E3404DD" +
            "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245" +
            "E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
            "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3D" +
            "C2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F" +
            "83655D23DCA3AD961C62F356208552BB9ED529077096966D" +
            "670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B" +
            "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9" +
            "DE2BCBF6955817183995497CEA956AE515D2261898FA0510" +
            "15728E5A8AACAA68FFFFFFFFFFFFFFFF",
        16
    )
    val DH_GENERATOR: BigInteger = BigInteger.valueOf(2L)

    fun randomBytes(len: Int): ByteArray = ByteArray(len).also { random.nextBytes(it) }

    fun generateDhPrivateKey(): BigInteger {
        val bytes = randomBytes(32)
        return BigInteger(1, bytes)
    }

    fun dhPublicKey(privateKey: BigInteger): BigInteger =
        DH_GENERATOR.modPow(privateKey, DH_PRIME)

    fun dhSharedSecret(otherPublicKey: BigInteger, privateKey: BigInteger): BigInteger {
        require(otherPublicKey >= BigInteger.TWO && otherPublicKey <= DH_PRIME.subtract(BigInteger.TWO)) {
            "Invalid Diffie-Hellman public key from device"
        }
        return otherPublicKey.modPow(privateKey, DH_PRIME)
    }

    /** Convert positive BigInteger to fixed-length unsigned big-endian byte array. */
    fun toFixedBytes(value: BigInteger, length: Int): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(length)
        if (raw.size == length) {
            System.arraycopy(raw, 0, out, 0, length)
        } else if (raw.size > length) {
            // Strip leading 0x00 sign byte(s)
            System.arraycopy(raw, raw.size - length, out, 0, length)
        } else {
            System.arraycopy(raw, 0, out, length - raw.size, raw.size)
        }
        return out
    }

    fun hmacSha256(key: ByteArray, vararg chunks: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        for (chunk in chunks) {
            mac.update(chunk)
        }
        return mac.doFinal()
    }

    /**
     * RFC 2898 PBKDF2-HMAC-SHA256 accepting raw binary passphrase bytes (NOT char[] UTF-8!).
     * Matches Python pbkdf2.PBKDF2(passphrase=zz_bytes, salt=..., iterations=10000, digestmodule=SHA256).
     */
    fun pbkdf2HmacSha256(
        passwordBytes: ByteArray,
        salt: ByteArray,
        iterations: Int,
        dkLen: Int
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(passwordBytes, "HmacSHA256"))
        val hLen = 32
        val blocks = (dkLen + hLen - 1) / hLen
        val out = ByteArrayOutputStream(blocks * hLen)

        for (blockIndex in 1..blocks) {
            val intBlock = byteArrayOf(
                (blockIndex ushr 24).toByte(),
                (blockIndex ushr 16).toByte(),
                (blockIndex ushr 8).toByte(),
                blockIndex.toByte()
            )
            mac.reset()
            mac.update(salt)
            mac.update(intBlock)
            var u = mac.doFinal()
            val t = u.copyOf()
            for (i in 1 until iterations) {
                mac.reset()
                u = mac.doFinal(u)
                for (j in t.indices) {
                    t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
                }
            }
            out.write(t)
        }
        return out.toByteArray().copyOf(dkLen)
    }

    /** Sony/Quaderno key-wrap: AES-128-CBC(PKCS7(data || HMAC(authKey, data)[0..7]), keyWrapKey, iv) || iv */
    fun wrap(data: ByteArray, authKey: ByteArray, keyWrapKey: ByteArray): ByteArray {
        val kwa = hmacSha256(authKey, data).copyOf(8)
        val iv = randomBytes(16)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyWrapKey, "AES"), IvParameterSpec(iv))
        val encrypted = cipher.doFinal(data + kwa)
        return encrypted + iv
    }

    /** Sony/Quaderno key-unwrap verifying trailing 8-byte HMAC tag. */
    fun unwrap(wrapped: ByteArray, authKey: ByteArray, keyWrapKey: ByteArray): ByteArray {
        require(wrapped.size > 16) { "Wrapped payload too short" }
        val iv = wrapped.copyOfRange(wrapped.size - 16, wrapped.size)
        val ciphertext = wrapped.copyOfRange(0, wrapped.size - 16)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyWrapKey, "AES"), IvParameterSpec(iv))
        val plain = cipher.doFinal(ciphertext)
        require(plain.size >= 8) { "Unwrapped payload too short" }
        val data = plain.copyOfRange(0, plain.size - 8)
        val kwa = plain.copyOfRange(plain.size - 8, plain.size)
        val expectedKwa = hmacSha256(authKey, data).copyOf(8)
        require(kwa.contentEquals(expectedKwa)) { "Unwrapped HMAC verification failed" }
        return data
    }

    fun generateRsa2048KeyPair(): KeyPair {
        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(2048, random)
        return gen.generateKeyPair()
    }

    fun encodePublicKeyPem(publicKey: PublicKey): String =
        formatPem("PUBLIC KEY", publicKey.encoded)

    fun encodePrivateKeyPem(privateKey: PrivateKey): String =
        formatPem("PRIVATE KEY", privateKey.encoded)

    fun parsePrivateKeyPem(pem: String): PrivateKey {
        val base64Body = pem
            .replace("-----BEGIN PRIVATE KEY-----", "")
            .replace("-----END PRIVATE KEY-----", "")
            .replace("-----BEGIN RSA PRIVATE KEY-----", "")
            .replace("-----END RSA PRIVATE KEY-----", "")
            .replace("\\s+".toRegex(), "")
        val decoded = Base64.getDecoder().decode(base64Body)
        val kf = KeyFactory.getInstance("RSA")
        return if (pem.contains("BEGIN RSA PRIVATE KEY")) {
            // Wrap PKCS#1 RSAPrivateKey DER inside PKCS#8 PrivateKeyInfo envelope
            kf.generatePrivate(PKCS8EncodedKeySpec(wrapPkcs1ToPkcs8(decoded)))
        } else {
            kf.generatePrivate(PKCS8EncodedKeySpec(decoded))
        }
    }

    fun signNonceSha256Rsa(nonce: String, privateKeyPem: String): String {
        val privateKey = parsePrivateKeyPem(privateKeyPem)
        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(privateKey)
        sig.update(nonce.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(sig.sign())
    }

    fun b64Encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    fun b64Decode(str: String): ByteArray = Base64.getDecoder().decode(str)

    private fun formatPem(type: String, der: ByteArray): String {
        val b64 = Base64.getEncoder().encodeToString(der)
        val lines = b64.chunked(64).joinToString("\n")
        return "-----BEGIN $type-----\n$lines\n-----END $type-----"
    }

    /** Minimal ASN.1 DER wrapper converting PKCS#1 RSAPrivateKey bytes to PKCS#8. */
    private fun wrapPkcs1ToPkcs8(pkcs1: ByteArray): ByteArray {
        val version = byteArrayOf(0x02, 0x01, 0x00)
        // AlgorithmIdentifier: SEQUENCE { rsaEncryption OID, NULL }
        val algId = byteArrayOf(
            0x30, 0x0D,
            0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01,
            0x05, 0x00
        )
        val octetStr = byteArrayOf(0x04) + encodeDerLength(pkcs1.size) + pkcs1
        val inner = version + algId + octetStr
        return byteArrayOf(0x30) + encodeDerLength(inner.size) + inner
    }

    private fun encodeDerLength(len: Int): ByteArray = when {
        len < 0x80 -> byteArrayOf(len.toByte())
        len < 0x100 -> byteArrayOf(0x81.toByte(), len.toByte())
        else -> byteArrayOf(0x82.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte())
    }
}
