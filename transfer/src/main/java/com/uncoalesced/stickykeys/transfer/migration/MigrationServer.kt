// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import android.util.Base64
import com.uncoalesced.stickykeys.transfer.crypto.CryptoManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

sealed interface MigrationServerState {
    data object Idle : MigrationServerState

    data class WaitingForConnection(
        val pairingToken: String,
        val includeClipboard: Boolean = false,
        val includeLearnedDictionary: Boolean = true,
    ) : MigrationServerState

    /**
     * A receiver proved knowledge of the QR pairing secret. The sender must visually confirm the
     * 6-digit Short Authentication String before any local data is packaged or transmitted.
     */
    data class AwaitingConfirmation(
        val verificationCode: String,
    ) : MigrationServerState

    data object PackagingData : MigrationServerState

    data class Transferring(
        val progress: Float,
    ) : MigrationServerState

    data object Success : MigrationServerState

    data class Error(
        val message: String,
    ) : MigrationServerState
}

@Singleton
class MigrationServer
    @Inject
    constructor(
        private val pairingManager: PairingManager,
        private val cryptoManager: CryptoManager,
        private val packager: MigrationPackager,
    ) {
        private val _state = MutableStateFlow<MigrationServerState>(MigrationServerState.Idle)
        val state: StateFlow<MigrationServerState> = _state.asStateFlow()

        @Volatile
        private var serverSocket: ServerSocket? = null

        /**
         * Set by [stopServer] before it closes the socket. Closing the socket is how a blocked
         * `accept()` is woken, so the exception that follows is the stop working, not a fault.
         * Without this the catch below overwrote the Idle that [stopServer] had just set with
         * "Socket closed", and the next visit to the transfer controls showed that error instead
         * of the Send and Receive buttons.
         */
        @Volatile
        private var stopRequested = false

        @Volatile
        private var pendingConfirmation: CompletableDeferred<Boolean>? = null

        /** Approves the connected receiver once the user confirms the 6-digit SAS code. */
        fun approveTransfer() {
            pendingConfirmation?.complete(true)
        }

        /** Rejects the connected receiver and aborts before packaging any data. */
        fun rejectTransfer() {
            pendingConfirmation?.complete(false)
        }

        suspend fun startServer(
            includeClipboard: Boolean,
            includeLearnedDictionary: Boolean = true,
        ) = withContext(Dispatchers.IO) {
            stopRequested = false
            try {
                packager.purgeScratchFiles()
                serverSocket = ServerSocket(0).apply { soTimeout = ACCEPT_TIMEOUT_MS }
                val port = serverSocket!!.localPort
                val tokenString = pairingManager.generatePairingToken(port)
                val expectedSecret = PairingToken.fromJsonString(tokenString)?.authSecret
                _state.value =
                    MigrationServerState.WaitingForConnection(
                        pairingToken = tokenString,
                        includeClipboard = includeClipboard,
                        includeLearnedDictionary = includeLearnedDictionary,
                    )

                // Bounded accept loop: rejects unauthenticated LAN probes without opening
                // the bundle or dropping the QR session before the intended receiver scans.
                val deadlineMs = System.currentTimeMillis() + ACCEPT_TIMEOUT_MS
                var authenticatedSocket: Socket? = null
                var receiverPubKey: String? = null
                var receiverKemKey: String? = null
                while (authenticatedSocket == null) {
                    val remainingMs = (deadlineMs - System.currentTimeMillis()).toInt()
                    if (remainingMs <= 0) {
                        throw java.net.SocketTimeoutException("Accept timed out")
                    }
                    serverSocket?.soTimeout = remainingMs
                    val candidate =
                        serverSocket!!.accept().apply {
                            soTimeout = READ_TIMEOUT_MS
                        }
                    val dataIn = DataInputStream(candidate.getInputStream())
                    val candidatePubKey = runCatching { dataIn.readUTF() }.getOrNull()
                    // An older receiver sends its MAC here instead: wrong size, dropped now
                    // rather than after a third read times out.
                    val candidateKemKey =
                        runCatching { dataIn.readUTF() }
                            .getOrNull()
                            ?.takeIf { isKemPublicKey(it) }
                    val clientMac =
                        candidateKemKey?.let { runCatching { dataIn.readUTF() }.getOrNull() }
                    val macMatches =
                        expectedSecret != null &&
                            candidatePubKey != null &&
                            clientMac != null &&
                            MessageDigest.isEqual(
                                clientMac.toByteArray(Charsets.UTF_8),
                                PairingToken
                                    .computeHmacBase64(
                                        expectedSecret,
                                        "$candidatePubKey|$candidateKemKey",
                                    ).toByteArray(Charsets.UTF_8),
                            )
                    if (!macMatches) {
                        runCatching { candidate.close() }
                        continue
                    }
                    authenticatedSocket = candidate
                    receiverPubKey = candidatePubKey
                    receiverKemKey = candidateKemKey
                }

                val pubKey = receiverPubKey!!
                val kemKey = receiverKemKey!!
                val senderPubKey = checkNotNull(cryptoManager.getMyPublicKey())
                authenticatedSocket.use { socket ->
                    // Require explicit sender-side confirmation before packaging or sending
                    // any data, so a shoulder-surfer who photographs the QR code cannot
                    // silently exfiltrate local data over shared Wi-Fi.
                    val verificationCode =
                        CryptoManager.computeVerificationCode(
                            listOf(senderPubKey, pubKey, kemKey),
                        )
                    val confirmation = CompletableDeferred<Boolean>()
                    pendingConfirmation = confirmation
                    _state.value = MigrationServerState.AwaitingConfirmation(verificationCode)
                    val approved =
                        try {
                            withTimeoutOrNull(CONFIRMATION_TIMEOUT_MS) {
                                confirmation.await()
                            } ?: false
                        } finally {
                            pendingConfirmation = null
                        }
                    if (!approved) {
                        if (stopRequested) return@withContext
                        throw IllegalStateException("Transfer declined on sending device")
                    }

                    _state.value = MigrationServerState.PackagingData

                    val dataOut = DataOutputStream(socket.getOutputStream())

                    // 2. Derive the hybrid session key
                    val kem = cryptoManager.encapsulate(kemKey)
                    val secret =
                        CryptoManager.deriveSessionKey(
                            kemSecret = kem.secret,
                            ecdhSecret = cryptoManager.computeSharedSecret(pubKey),
                            authSecretBase64 = checkNotNull(expectedSecret),
                            transcript =
                                listOf(
                                    senderPubKey,
                                    pubKey,
                                    kemKey,
                                    Base64.encodeToString(kem.encapsulation, Base64.NO_WRAP),
                                ),
                        )
                    val secretKey = SecretKeySpec(secret, "AES")

                    // 3. Package Data to Temp File
                    val zipFile =
                        packager.packageDataToTempFile(
                            includeClipboard = includeClipboard,
                            includeLearnedDictionary = includeLearnedDictionary,
                        )

                    // 4. Setup GCM Cipher. Its tag rejects any changed byte, so no separate
                    // checksum.
                    val iv = ByteArray(12)
                    SecureRandom().nextBytes(iv)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))

                    // 5. Send Metadata
                    dataOut.write(kem.encapsulation)
                    dataOut.write(iv)
                    dataOut.writeLong(zipFile.length())
                    dataOut.flush()

                    // 6. Send Encrypted Data
                    try {
                        val cipherOut = CipherOutputStream(socket.getOutputStream(), cipher)
                        zipFile.inputStream().use { fileIn ->
                            val buffer = ByteArray(8192)
                            var totalRead = 0L
                            val fileLength = zipFile.length().toFloat()
                            var lastProgress = -1f
                            var lastEmitMs = 0L
                            var bytesRead: Int

                            while (fileIn.read(buffer).also { bytesRead = it } != -1) {
                                cipherOut.write(buffer, 0, bytesRead)
                                totalRead += bytesRead
                                if (fileLength > 0) {
                                    val progress = (totalRead / fileLength).coerceAtMost(1f)
                                    val nowMs = System.nanoTime() / 1_000_000L
                                    if (
                                        shouldEmitProgress(
                                            lastProgress = lastProgress,
                                            lastEmitMs = lastEmitMs,
                                            newProgress = progress,
                                            nowMs = nowMs,
                                        )
                                    ) {
                                        lastProgress = progress
                                        lastEmitMs = nowMs
                                        _state.value =
                                            MigrationServerState.Transferring(progress)
                                    }
                                }
                            }
                        }
                        cipherOut.close() // GCM flushes auth tag here
                    } finally {
                        // Holds the same plaintext data as the receiving side's copy: it must
                        // not survive a send that threw partway through.
                        zipFile.delete()
                    }
                }
                serverSocket?.close()

                _state.value = MigrationServerState.Success
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!stopRequested) {
                    _state.value = MigrationServerState.Error(e.message ?: "Server Error")
                }
            } finally {
                pendingConfirmation?.complete(false)
                pendingConfirmation = null
                cryptoManager.clearEphemeralKeys()
                runCatching { serverSocket?.close() }
                serverSocket = null
            }
        }

        private fun isKemPublicKey(base64: String): Boolean =
            runCatching { Base64.decode(base64, Base64.NO_WRAP).size }.getOrNull() ==
                CryptoManager.KEM_PUBLIC_KEY_BYTES

        fun stopServer() {
            stopRequested = true
            pendingConfirmation?.complete(false)
            try {
                serverSocket?.close()
            } catch (e: Exception) {
            }
            _state.value = MigrationServerState.Idle
        }

        private companion object {
            /** The pairing token's own lifetime: after it, no receiver can use the code anyway. */
            const val ACCEPT_TIMEOUT_MS = 5 * 60 * 1000

            const val CONFIRMATION_TIMEOUT_MS = 60_000L

            const val READ_TIMEOUT_MS = 30_000
        }
    }
