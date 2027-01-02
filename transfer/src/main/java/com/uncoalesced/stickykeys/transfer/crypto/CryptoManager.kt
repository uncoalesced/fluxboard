// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.crypto

import android.util.Base64
import org.bouncycastle.crypto.SecretWithEncapsulation
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.generators.MLKEMKeyPairGenerator
import org.bouncycastle.crypto.kems.MLKEMExtractor
import org.bouncycastle.crypto.kems.MLKEMGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.MLKEMKeyGenerationParameters
import org.bouncycastle.crypto.params.MLKEMParameters
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.KeyAgreement
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ephemeral hybrid key exchange: P-256 ECDH plus ML-KEM-768 (FIPS 203). The session key needs
 * both, so breaking it takes a break of each; ECDH alone falls to a quantum computer.
 *
 * One instance per process. PairingManager makes the key and MigrationServer/Client use it;
 * as separate copies the server computed the secret on one that had no key, so every send
 * failed with "Ephemeral key pair not generated yet".
 */
@Singleton
class CryptoManager
    @Inject
    constructor() {
        private var keyPair: KeyPair? = null
        private var kemPrivateKey: MLKEMPrivateKeyParameters? = null

        /**
         * Generates an ephemeral ECDH key pair (secp256r1) and returns the public key as a Base64 string.
         */
        fun generateEphemeralKeyPair(): String {
            val keyPairGenerator = KeyPairGenerator.getInstance("EC")
            keyPairGenerator.initialize(ECGenParameterSpec("secp256r1"))
            val kp = keyPairGenerator.generateKeyPair()
            keyPair = kp

            return Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
        }

        /**
         * Derives a shared secret (256-bit AES-compatible key) given the peer's Base64 public key.
         */
        fun computeSharedSecret(peerPublicKeyBase64: String): ByteArray {
            val kp = keyPair ?: throw IllegalStateException("Ephemeral key pair not generated yet.")

            val peerKeyBytes = Base64.decode(peerPublicKeyBase64, Base64.NO_WRAP)
            val keyFactory = KeyFactory.getInstance("EC")
            val peerPublicKey = keyFactory.generatePublic(X509EncodedKeySpec(peerKeyBytes))

            val keyAgreement = KeyAgreement.getInstance("ECDH")
            keyAgreement.init(kp.private)
            keyAgreement.doPhase(peerPublicKey, true)

            val secret = keyAgreement.generateSecret()

            // Hash the secret with SHA-256 to ensure a uniform 256-bit key for AES
            return try {
                val digest = MessageDigest.getInstance("SHA-256")
                digest.digest(secret)
            } finally {
                secret.fill(0)
            }
        }

        fun getMyPublicKey(): String? =
            keyPair?.let {
                Base64.encodeToString(it.public.encoded, Base64.NO_WRAP)
            }

        /**
         * Drops ephemeral ECDH and ML-KEM private keys from memory once a transfer finishes or
         * fails, so they do not linger in the singleton across the lifetime of the IME process.
         */
        fun clearEphemeralKeys() {
            keyPair = null
            kemPrivateKey = null
        }

        /** Receiver side: a fresh ML-KEM key pair. Returns the public key as Base64. */
        fun generateKemKeyPair(): String {
            val generator = MLKEMKeyPairGenerator()
            generator.init(
                MLKEMKeyGenerationParameters(SecureRandom(), MLKEMParameters.ml_kem_768),
            )
            val pair = generator.generateKeyPair()
            kemPrivateKey = pair.private as MLKEMPrivateKeyParameters
            val publicKey = (pair.public as MLKEMPublicKeyParameters).encoded
            return Base64.encodeToString(publicKey, Base64.NO_WRAP)
        }

        /** Sender side: a new secret sealed to the receiver's ML-KEM public key. */
        fun encapsulate(peerKemPublicKeyBase64: String): SecretWithEncapsulation {
            val encoded = Base64.decode(peerKemPublicKeyBase64, Base64.NO_WRAP)
            val publicKey = MLKEMPublicKeyParameters(MLKEMParameters.ml_kem_768, encoded)
            return MLKEMGenerator(SecureRandom()).generateEncapsulated(publicKey)
        }

        /**
         * Receiver side. A changed ciphertext does not throw here: ML-KEM returns an unrelated
         * secret, and the GCM tag check fails on the key derived from it.
         */
        fun decapsulate(ciphertext: ByteArray): ByteArray {
            val key = kemPrivateKey ?: throw IllegalStateException("ML-KEM key pair not generated")
            return MLKEMExtractor(key).extractSecret(ciphertext)
        }

        companion object {
            const val KEM_PUBLIC_KEY_BYTES = 1184
            const val KEM_CIPHERTEXT_BYTES = 1088
            const val AUTH_SECRET_BYTES = 32

            /**
             * 6-digit Short Authentication String (SAS) derived from the public handshake
             * transcript so the sender can confirm the intended receiver before packaging data.
             */
            fun computeVerificationCode(transcript: List<String>): String {
                val digest =
                    MessageDigest
                        .getInstance("SHA-256")
                        .digest(
                            ("FluxBoard SAS v2|" + transcript.joinToString("|"))
                                .toByteArray(Charsets.UTF_8),
                        )
                val value =
                    ((digest[0].toInt() and 0xFF) shl 24) or
                        ((digest[1].toInt() and 0xFF) shl 16) or
                        ((digest[2].toInt() and 0xFF) shl 8) or
                        (digest[3].toInt() and 0xFF)
                val sixDigits = (value.toLong() and 0xFFFFFFFFL) % 1_000_000L
                return "%06d".format(sixDigits)
            }

            /**
             * HKDF-SHA256 over both shared secrets and the QR secret. [transcript] is every public
             * value of this exchange, so both ends must have seen the same ones.
             */
            fun deriveSessionKey(
                kemSecret: ByteArray,
                ecdhSecret: ByteArray,
                authSecretBase64: String,
                transcript: List<String>,
            ): ByteArray {
                val authSecret = Base64.decode(authSecretBase64, Base64.NO_WRAP)
                require(authSecret.size == AUTH_SECRET_BYTES) {
                    "Pairing auth secret must be $AUTH_SECRET_BYTES bytes"
                }
                val ikm = kemSecret + ecdhSecret + authSecret
                return try {
                    val transcriptHash =
                        MessageDigest
                            .getInstance("SHA-256")
                            .digest(transcript.joinToString("|").toByteArray(Charsets.UTF_8))
                    val hkdf = HKDFBytesGenerator(SHA256Digest())
                    hkdf.init(
                        HKDFParameters(
                            ikm,
                            null,
                            "FluxBoard transfer v2".toByteArray(Charsets.UTF_8) + transcriptHash,
                        ),
                    )
                    ByteArray(32).also { hkdf.generateBytes(it, 0, it.size) }
                } finally {
                    authSecret.fill(0)
                    ikm.fill(0)
                }
            }
        }
    }
