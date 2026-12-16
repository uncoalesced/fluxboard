// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import com.uncoalesced.stickykeys.transfer.crypto.CryptoManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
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
                    val token = pairingManager.generatePairingToken(port)
                    _state.value = MigrationServerState.WaitingForConnection(token)

                    // Bounded, so a port scanner or a stray connection that takes the one accept()
                    // fails the send instead of leaving both phones waiting with no way out.
                    val socket = serverSocket!!.accept().apply { soTimeout = READ_TIMEOUT_MS }
                    _state.value = MigrationServerState.PackagingData

                    val dataIn = DataInputStream(socket.getInputStream())
                    val dataOut = DataOutputStream(socket.getOutputStream())

                    // 1. Read Receiver's Public Key
                    val receiverPubKey = dataIn.readUTF()

                    // 2. Derive Shared Secret
                    val secret = cryptoManager.computeSharedSecret(receiverPubKey)
                    val secretKey = SecretKeySpec(secret, "AES")

                    // 3. Package Data to Temp File
                    val zipFile = packager.packageDataToTempFile(includeClipboard)

                    // 4. Setup GCM Cipher. Its tag rejects any changed byte, so no separate checksum.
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
                            var bytesRead: Int

                            while (fileIn.read(buffer).also { bytesRead = it } != -1) {
                                cipherOut.write(buffer, 0, bytesRead)
                                totalRead += bytesRead
                                if (fileLength > 0) {
                                    _state.value =
                                        MigrationServerState.Transferring(totalRead / fileLength)
                                }
                            }
                        }
                        cipherOut.close() // GCM flushes auth tag here
                        socket.close()
                        serverSocket?.close()
                    } finally {
                        // Holds the same plaintext data as the receiving side's copy: it must not
                        // survive a send that threw partway through.
                        zipFile.delete()
                    }

                    _state.value = MigrationServerState.Success
                } catch (e: Exception) {
                    if (!stopRequested) {
                        _state.value = MigrationServerState.Error(e.message ?: "Server Error")
                    }
                    serverSocket?.close()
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
