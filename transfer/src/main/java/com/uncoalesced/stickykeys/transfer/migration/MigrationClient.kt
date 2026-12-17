// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import com.uncoalesced.stickykeys.transfer.crypto.CryptoManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

sealed interface MigrationClientState {
    data object Idle : MigrationClientState

    data object Connecting : MigrationClientState

    data class Transferring(
        val progress: Float,
    ) : MigrationClientState

    data object Extracting : MigrationClientState

    data object Success : MigrationClientState

    data class Error(
        val message: String,
    ) : MigrationClientState
}

@Singleton
class MigrationClient
    @Inject
    constructor(
        private val pairingManager: PairingManager,
        private val cryptoManager: CryptoManager,
        private val packager: MigrationPackager,
    ) {
        private val _state = MutableStateFlow<MigrationClientState>(MigrationClientState.Idle)
        val state: StateFlow<MigrationClientState> = _state.asStateFlow()

        /** Closed by [reset]: a blocked read only stops when its socket does. */
        @Volatile
        private var socket: Socket? = null

        /** Set by [reset] so a cancel is neither reported as an error nor staged afterwards. */
        @Volatile
        private var cancelRequested = false

        suspend fun startTransfer(tokenString: String) =
            withContext(Dispatchers.IO) {
                cancelRequested = false
                try {
                    _state.value = MigrationClientState.Connecting
                    packager.purgeScratchFiles()

                    // This verifies expiry and derives the shared secret implicitly if valid
                    val verifyResult = pairingManager.verifyAndAcceptToken(tokenString)
                    if (verifyResult.isFailure) {
                        throw verifyResult.exceptionOrNull() ?: Exception("Invalid token")
                    }

                    val token = PairingToken.fromJsonString(tokenString)!!
                    val myPublicKey =
                        cryptoManager.getMyPublicKey()
                            ?: throw IllegalStateException("Key pair missing")
                    val secret =
                        pairingManager.getSharedSecret()
                            ?: throw IllegalStateException("Shared secret missing")

                    val socket = Socket().also { this@MigrationClient.socket = it }
                    socket.connect(InetSocketAddress(token.ip, token.port), CONNECT_TIMEOUT_MS)
                    // The sender packages the library after accepting, before its first reply.
                    socket.soTimeout = FIRST_REPLY_TIMEOUT_MS
                    val dataOut = DataOutputStream(socket.getOutputStream())
                    val dataIn = DataInputStream(socket.getInputStream())

                    // 1. Send our public key and prove knowledge of the QR pairing secret.
                    dataOut.writeUTF(myPublicKey)
                    token.authSecret?.let { secretBase64 ->
                        dataOut.writeUTF(
                            PairingToken.computeHmacBase64(secretBase64, myPublicKey),
                        )
                    }
                    dataOut.flush()

                    // 2. Read Metadata
                    val iv = ByteArray(12)
                    dataIn.readFully(iv)
                    val fileLength = dataIn.readLong()
                    socket.soTimeout = READ_TIMEOUT_MS

                    // 3. Setup GCM Cipher
                    val secretKey = SecretKeySpec(secret, "AES")
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))

                    // 4. Download and Decrypt. doFinal checks the GCM tag and throws on any changed
                    // byte; CipherInputStream would hide that failure behind an IOException or,
                    // on some versions, swallow it.

                    // The payload lands decrypted, so it goes to private app storage rather than
                    // the shared temp directory, and it is deleted on every exit from here --
                    // not only on the two paths that happen to succeed.
                    val tempZip = packager.createScratchFile("receive.zip")
                    try {
                        tempZip.outputStream().use { fileOut ->
                            val buffer = ByteArray(8192)
                            var totalRead = 0L
                            var bytesRead: Int
                            while (dataIn.read(buffer).also { bytesRead = it } != -1) {
                                cipher.update(buffer, 0, bytesRead)?.let { fileOut.write(it) }
                                totalRead += bytesRead
                                if (fileLength > 0) {
                                    _state.value =
                                        MigrationClientState.Transferring(
                                            (totalRead.toFloat() / fileLength).coerceAtMost(1f),
                                        )
                                }
                            }
                            fileOut.write(cipher.doFinal())
                        }
                        socket.close()

                        _state.value = MigrationClientState.Extracting
                        tempZip.inputStream().use { fileIn ->
                            packager.extractDataFromStream(fileIn)
                        }
                        if (cancelRequested) return@withContext
                        packager.markRestorePending()
                    } finally {
                        tempZip.delete()
                    }

                    _state.value = MigrationClientState.Success
                } catch (e: Exception) {
                    if (!cancelRequested) {
                        _state.value = MigrationClientState.Error(e.message ?: "Transfer Error")
                    }
                } finally {
                    // Closed on every exit, including a failed tag check or a timeout.
                    try {
                        socket?.close()
                    } catch (e: Exception) {
                    }
                    socket = null
                }
            }

        fun reset() {
            cancelRequested = true
            try {
                socket?.close()
            } catch (e: Exception) {
            }
            _state.value = MigrationClientState.Idle
        }

        private companion object {
            const val CONNECT_TIMEOUT_MS = 5_000
            const val FIRST_REPLY_TIMEOUT_MS = 10 * 60 * 1000
            const val READ_TIMEOUT_MS = 30_000
        }
    }
