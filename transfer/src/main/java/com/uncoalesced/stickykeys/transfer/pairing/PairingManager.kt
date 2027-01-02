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

        /**
         * Generates a new pairing token string to be displayed as a QR code.
         * @param port The bound ServerSocket port.
         */
        fun generatePairingToken(port: Int): String {
            val ip =
                networkDiscoveryManager.getLocalIpAddress()
                    ?: throw IllegalStateException("Connect to Wi-Fi to transfer")
            val publicKey = cryptoManager.generateEphemeralKeyPair()
            val secretBytes = ByteArray(CryptoManager.AUTH_SECRET_BYTES)
            SecureRandom().nextBytes(secretBytes)
            val authSecret =
                try {
                    Base64.encodeToString(secretBytes, Base64.NO_WRAP)
                } finally {
                    secretBytes.fill(0)
                }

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
         * Parses and checks a scanned QR token. The key is derived later, in MigrationClient,
         * because the ML-KEM ciphertext only arrives once the two phones are connected.
         */
        fun verifyAndAcceptToken(tokenString: String): Result<PairingToken> {
            val token =
                PairingToken.fromJsonString(tokenString)
                    ?: return Result.failure(IllegalArgumentException("Invalid QR Code format"))

            val authSecret = token.authSecret
            if (token.version != PairingToken.VERSION || authSecret == null) {
                return Result.failure(
                    IllegalStateException("Update FluxBoard on both phones, then try again"),
                )
            }

            val decodedSecretLen =
                runCatching { Base64.decode(authSecret, Base64.NO_WRAP).size }.getOrNull()
            if (decodedSecretLen != CryptoManager.AUTH_SECRET_BYTES) {
                return Result.failure(IllegalArgumentException("Invalid pairing secret"))
            }

            if (System.currentTimeMillis() - token.timestamp > TOKEN_EXPIRY_MS) {
                return Result.failure(IllegalStateException("Pairing code has expired"))
            }

            return Result.success(token)
        }
    }
