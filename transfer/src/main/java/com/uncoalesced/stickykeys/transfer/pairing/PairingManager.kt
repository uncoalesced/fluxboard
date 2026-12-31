// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.pairing

import android.util.Base64
import com.uncoalesced.stickykeys.transfer.crypto.CryptoManager
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PairingManager
    @Inject
    constructor(
        private val cryptoManager: CryptoManager,
        private val networkDiscoveryManager: NetworkDiscoveryManager,
    ) {
        companion object {
            // Pairing codes expire after 5 minutes
            private const val TOKEN_EXPIRY_MS = 5 * 60 * 1000L
        }

        private var sharedSecret: ByteArray? = null

        /**
         * Generates a new pairing token string to be displayed as a QR code.
         * @param port The bound ServerSocket port.
         */
        fun generatePairingToken(port: Int): String {
            val ip =
                networkDiscoveryManager.getLocalIpAddress()
                    ?: throw IllegalStateException("Connect to Wi-Fi to transfer")
            val publicKey = cryptoManager.generateEphemeralKeyPair()
            val secretBytes = ByteArray(16)
            SecureRandom().nextBytes(secretBytes)
            val authSecret = Base64.encodeToString(secretBytes, Base64.NO_WRAP)

            val token =
                PairingToken(
                    publicKeyBase64 = publicKey,
                    ip = ip,
                    port = port,
                    timestamp = System.currentTimeMillis(),
                    authSecret = authSecret,
                )
            return token.toJsonString()
        }

        /**
         * Parses and verifies a scanned QR token. If valid and not expired, derives the shared secret.
         */
        fun verifyAndAcceptToken(tokenString: String): Result<Unit> {
            val token =
                PairingToken.fromJsonString(tokenString)
                    ?: return Result.failure(IllegalArgumentException("Invalid QR Code format"))

            val now = System.currentTimeMillis()
            if (now - token.timestamp > TOKEN_EXPIRY_MS) {
                return Result.failure(IllegalStateException("Pairing code has expired"))
            }

            // Derive shared secret
            return try {
                // A fresh key for every receive. With one CryptoManager per process, a phone that
                // once sent would otherwise reuse that old key here.
                cryptoManager.generateEphemeralKeyPair()

                sharedSecret = cryptoManager.computeSharedSecret(token.publicKeyBase64)
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        fun getSharedSecret(): ByteArray? = sharedSecret
    }
