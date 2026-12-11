package com.quaderno.companion

import com.quaderno.companion.converter.WebToPdfConverter
import com.quaderno.companion.protocol.QuadernoCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.Signature
import java.util.Base64

class QuadernoCryptoTest {

    @Test
    fun pbkdf2BinaryPassphraseMatchesPythonDptRp1Py() {
        val pw = ByteArray(32) { i -> (128 + i).toByte() }
        val salt = "quaderno-test-salt".toByteArray(Charsets.UTF_8)
        val dk = QuadernoCrypto.pbkdf2HmacSha256(pw, salt, iterations = 100, dkLen = 48)
        val actualHex = dk.joinToString("") { "%02x".format(it) }
        assertEquals(
            "2856f1af1a60363d9690d4271ca01b86f4913135d57ffbb1a0cbc143a41c548d579a9924d495b825d806d50f3ec4a430",
            actualHex
        )
    }

    @Test
    fun diffieHellmanGroup14SharedSecretAgreement() {
        val privA = QuadernoCrypto.generateDhPrivateKey()
        val privB = QuadernoCrypto.generateDhPrivateKey()
        val pubA = QuadernoCrypto.dhPublicKey(privA)
        val pubB = QuadernoCrypto.dhPublicKey(privB)

        val sharedAB = QuadernoCrypto.dhSharedSecret(pubB, privA)
        val sharedBA = QuadernoCrypto.dhSharedSecret(pubA, privB)
        assertEquals(sharedAB, sharedBA)
        assertEquals(256, QuadernoCrypto.toFixedBytes(sharedAB, 256).size)
    }

    @Test
    fun wrapAndUnwrapRoundTrip() {
        val authKey = QuadernoCrypto.randomBytes(32)
        val keyWrapKey = QuadernoCrypto.randomBytes(16)
        val secret = "quaderno-client-id-and-public-key-payload".toByteArray(Charsets.UTF_8)

        val wrapped = QuadernoCrypto.wrap(secret, authKey, keyWrapKey)
        val unwrapped = QuadernoCrypto.unwrap(wrapped, authKey, keyWrapKey)
        assertArrayEquals(secret, unwrapped)
    }

    @Test
    fun rsa2048PemAndNonceSigningVerifies() {
        val kp = QuadernoCrypto.generateRsa2048KeyPair()
        val privPem = QuadernoCrypto.encodePrivateKeyPem(kp.private)
        val pubPem = QuadernoCrypto.encodePublicKeyPem(kp.public)
        assertTrue(pubPem.startsWith("-----BEGIN PUBLIC KEY-----"))
        assertTrue(privPem.startsWith("-----BEGIN PRIVATE KEY-----"))

        val nonce = "test-quaderno-nonce-123456"
        val sigB64 = QuadernoCrypto.signNonceSha256Rsa(nonce, privPem)
        val sigBytes = Base64.getDecoder().decode(sigB64)

        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(kp.public)
        verifier.update(nonce.toByteArray(Charsets.UTF_8))
        assertTrue(verifier.verify(sigBytes))
    }

    @Test
    fun extractFirstUrlFromChromeShareText() {
        val shared = "很棒的文章分享 https://example.com/articles/quaderno-gen2?lang=zh 推薦看看"
        assertEquals("https://example.com/articles/quaderno-gen2?lang=zh", WebToPdfConverter.extractFirstUrl(shared))
    }
}
