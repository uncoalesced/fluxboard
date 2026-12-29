// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import com.uncoalesced.stickykeys.transfer.crypto.CryptoManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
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

        suspend fun startServer(includeClipboard: Boolean) =
            withContext(Dispatchers.IO) {
                stopRequested = false
                try {
                    packager.purgeScratchFiles()
                    serverSocket = ServerSocket(0).apply { soTimeout = ACCEPT_TIMEOUT_MS }
                    val port = serverSocket!!.localPort
                    val tokenString = pairingManager.generatePairingToken(port)
                    val expectedSecret = PairingToken.fromJsonString(tokenString)?.authSecret
                    _state.value =
                        MigrationServerState.WaitingForConnection(tokenString, includeClipboard)

                    // Bounded accept loop: rejects unauthenticated LAN probes without opening
                    // the bundle or dropping the QR session before the intended receiver scans.
                    val deadlineMs = System.currentTimeMillis() + ACCEPT_TIMEOUT_MS
                    var authenticatedSocket: Socket? = null
                    var receiverPubKey: String? = null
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
                        if (candidatePubKey == null) {
                            runCatching { candidate.close() }
                            continue
                        }
                        if (expectedSecret != null) {
                            val clientMac = runCatching { dataIn.readUTF() }.getOrNull()
                            val expectedMac =
                                PairingToken.computeHmacBase64(expectedSecret, candidatePubKey)
                            val macMatches =
                                clientMac != null &&
                                    MessageDigest.isEqual(
                                        clientMac.toByteArray(Charsets.UTF_8),
                                        expectedMac.toByteArray(Charsets.UTF_8),
                                    )
                            if (!macMatches) {
                                runCatching { candidate.close() }
                                continue
                            }
                        }
                        authenticatedSocket = candidate
                        receiverPubKey = candidatePubKey
                    }

                    val pubKey = receiverPubKey!!
                    authenticatedSocket.use { socket ->
                        _state.value = MigrationServerState.PackagingData

                        val dataOut = DataOutputStream(socket.getOutputStream())

                        // 2. Derive Shared Secret
                        val secret = cryptoManager.computeSharedSecret(pubKey)
                        val secretKey = SecretKeySpec(secret, "AES")

                        // 3. Package Data to Temp File
                        val zipFile = packager.packageDataToTempFile(includeClipboard)

                        // 4. Setup GCM Cipher. Its tag rejects any changed byte, so no separate
                        // checksum.
                        val iv = ByteArray(12)
                        SecureRandom().nextBytes(iv)
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))

                        // 5. Send Metadata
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
                    runCatching { serverSocket?.close() }
                    serverSocket = null
                }
            }

        fun stopServer() {
            stopRequested = true
            try {
                serverSocket?.close()
            } catch (e: Exception) {
            }
            _state.value = MigrationServerState.Idle
        }

        private companion object {
            /** The pairing token's own lifetime: after it, no receiver can use the code anyway. */
            const val ACCEPT_TIMEOUT_MS = 5 * 60 * 1000

            const val READ_TIMEOUT_MS = 30_000
        }
    }
