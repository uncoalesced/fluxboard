// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class CryptoManagerTest {
    @Test
    fun `ephemeral key pair generates a valid base64 public key`() {
        val cryptoManager = CryptoManager()
        val publicKey = cryptoManager.generateEphemeralKeyPair()

        assertNotNull("Public key should not be null", publicKey)
        assert(publicKey.isNotEmpty()) { "Public key should not be empty" }
        // Verify it's valid base64 by decoding it (Base64.decode is tested by Robolectric)
        val decoded = android.util.Base64.decode(publicKey, android.util.Base64.NO_WRAP)
        assert(decoded.isNotEmpty()) { "Decoded bytes should not be empty" }
    }

    @Test
    fun `computeSharedSecret computes identical secrets for both parties`() {
        val alice = CryptoManager()
        val bob = CryptoManager()

        val alicePubKey = alice.generateEphemeralKeyPair()
        val bobPubKey = bob.generateEphemeralKeyPair()

        val aliceSecret = alice.computeSharedSecret(bobPubKey)
        val bobSecret = bob.computeSharedSecret(alicePubKey)

        assertNotNull(aliceSecret)
        assertNotNull(bobSecret)
        assert(aliceSecret.size == 32) { "Secret should be 256 bits (32 bytes)" }
        assertArrayEquals("Derived secrets should match", aliceSecret, bobSecret)
    }

    @Test
    fun `computeSharedSecret throws if key pair not generated`() {
        val cryptoManager = CryptoManager()
        val dummyPubKey = "dummy"

        assertThrows(IllegalStateException::class.java) {
            cryptoManager.computeSharedSecret(dummyPubKey)
        }
    }

    @Test
    fun `ML-KEM-768 gives both ends the same secret at the FIPS 203 sizes`() {
        val receiver = CryptoManager()
        val publicKey = receiver.generateKemKeyPair()

        val sent = CryptoManager().encapsulate(publicKey)

        val decoded = android.util.Base64.decode(publicKey, android.util.Base64.NO_WRAP)
        assertEquals(CryptoManager.KEM_PUBLIC_KEY_BYTES, decoded.size)
        assertEquals(CryptoManager.KEM_CIPHERTEXT_BYTES, sent.encapsulation.size)
        assertArrayEquals(sent.secret, receiver.decapsulate(sent.encapsulation))

        val tampered = sent.encapsulation.clone()
        tampered[0] = (tampered[0].toInt() xor 1).toByte()
        assertFalse(sent.secret.contentEquals(receiver.decapsulate(tampered)))
    }

    @Test
    fun `session key changes when any input changes`() {
        val authA =
            android.util.Base64.encodeToString(
                ByteArray(CryptoManager.AUTH_SECRET_BYTES) { 1 },
                android.util.Base64.NO_WRAP,
            )
        val authB =
            android.util.Base64.encodeToString(
                ByteArray(CryptoManager.AUTH_SECRET_BYTES) { 2 },
                android.util.Base64.NO_WRAP,
            )

        fun key(
            kem: Int = 1,
            ecdh: Int = 2,
            auth: String = authA,
            transcript: String = "a",
        ) = CryptoManager
            .deriveSessionKey(
                ByteArray(32) { kem.toByte() },
                ByteArray(32) { ecdh.toByte() },
                auth,
                listOf(transcript),
            ).toList()

        assertEquals(key(), key())
        assertEquals(32, key().size)
        val changed =
            listOf(key(kem = 9), key(ecdh = 9), key(auth = authB), key(transcript = "b"))
        changed.forEach { assertNotEquals(key(), it) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `deriveSessionKey rejects short authSecret`() {
        CryptoManager.deriveSessionKey(
            kemSecret = ByteArray(32),
            ecdhSecret = ByteArray(32),
            authSecretBase64 = "AQIDBA==",
            transcript = listOf("a"),
        )
    }

    @Test
    fun `clearEphemeralKeys drops ECDH and ML-KEM private keys`() {
        val crypto = CryptoManager()
        crypto.generateEphemeralKeyPair()
        val kemPub = crypto.generateKemKeyPair()
        val enc = CryptoManager().encapsulate(kemPub)

        crypto.clearEphemeralKeys()

        assertEquals(null, crypto.getMyPublicKey())
        val decapsulateFailed =
            runCatching { crypto.decapsulate(enc.encapsulation) }.isFailure
        assertEquals(true, decapsulateFailed)
    }

    @Test
    fun `computeVerificationCode is deterministic 6-digit SAS`() {
        val code1 = CryptoManager.computeVerificationCode(listOf("pkA", "pkB", "kemB"))
        val code2 = CryptoManager.computeVerificationCode(listOf("pkA", "pkB", "kemB"))
        val code3 = CryptoManager.computeVerificationCode(listOf("pkA", "pkC", "kemB"))

        assertEquals(6, code1.length)
        assertEquals(true, code1.all { it.isDigit() })
        assertEquals(code1, code2)
        assertNotEquals(code1, code3)
    }
}
