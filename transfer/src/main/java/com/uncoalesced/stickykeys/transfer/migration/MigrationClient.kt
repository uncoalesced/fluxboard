// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import android.util.Base64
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
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

internal const val MIN_PROGRESS_DELTA = 0.01f
internal const val MIN_PROGRESS_INTERVAL_MS = 50L

internal fun shouldEmitProgress(
    lastProgress: Float,
    lastEmitMs: Long,
    newProgress: Float,
    nowMs: Long,
): Boolean {
    if (lastProgress < 0f) return true
    if (newProgress >= 1f && lastProgress < 1f) return true
    if (newProgress - lastProgress >= MIN_PROGRESS_DELTA - 1e-4f) return true
    return nowMs - lastEmitMs >= MIN_PROGRESS_INTERVAL_MS
}

sealed interface MigrationClientState {
    data object Idle : MigrationClientState

    data object Connecting : MigrationClientState

    /**
     * Handshake sent; waiting for the sending device to confirm the matching 6-digit code.
     */
    data class WaitingForApproval(
        val verificationCode: String,
    ) : MigrationClientState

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

        internal var maxEncryptedBytes: Long = MAX_ENCRYPTED_BYTES

        suspend fun startTransfer(tokenString: String) =
            withContext(Dispatchers.IO) {
                cancelRequested = false
                try {
                    _state.value = MigrationClientState.Connecting
                    packager.purgeScratchFiles()

                    val token = pairingManager.verifyAndAcceptToken(tokenString).getOrThrow()
                    val authSecret = checkNotNull(token.authSecret)
                    // Fresh keys for every receive: one CryptoManager serves the whole process.
                    val myPublicKey = cryptoManager.generateEphemeralKeyPair()
                    val myKemKey = cryptoManager.generateKemKeyPair()

                    val targetAddress = parseAllowedLocalAddress(token.ip)
                    val socket = Socket().also { this@MigrationClient.socket = it }
                    socket.connect(InetSocketAddress(targetAddress, token.port), CONNECT_TIMEOUT_MS)
                    // The sender packages the library after accepting, before its first reply.
                    socket.soTimeout = FIRST_REPLY_TIMEOUT_MS
                    val dataOut = DataOutputStream(socket.getOutputStream())
                    val dataIn = DataInputStream(socket.getInputStream())

                    // 1. Send our public keys and prove knowledge of the QR pairing secret.
                    dataOut.writeUTF(myPublicKey)
                    dataOut.writeUTF(myKemKey)
                    dataOut.writeUTF(
                        PairingToken.computeHmacBase64(authSecret, "$myPublicKey|$myKemKey"),
                    )
                    dataOut.flush()

                    val verificationCode =
                        CryptoManager.computeVerificationCode(
                            listOf(token.publicKeyBase64, myPublicKey, myKemKey),
                        )
                    _state.value = MigrationClientState.WaitingForApproval(verificationCode)

                    // 2. Read Metadata
                    val kemCiphertext = ByteArray(CryptoManager.KEM_CIPHERTEXT_BYTES)
                    dataIn.readFully(kemCiphertext)
                    val iv = ByteArray(12)
                    dataIn.readFully(iv)
                    val fileLength = dataIn.readLong()
                    val sizeCap = maxEncryptedBytes
                    if (fileLength < 0L || fileLength > sizeCap) {
                        throw IllegalStateException("Transfer exceeds maximum allowed size")
                    }
                    socket.soTimeout = READ_TIMEOUT_MS

                    // 3. Setup GCM Cipher
                    val secret =
                        CryptoManager.deriveSessionKey(
                            kemSecret = cryptoManager.decapsulate(kemCiphertext),
                            ecdhSecret = cryptoManager.computeSharedSecret(token.publicKeyBase64),
                            authSecretBase64 = authSecret,
                            transcript =
                                listOf(
                                    token.publicKeyBase64,
                                    myPublicKey,
                                    myKemKey,
                                    Base64.encodeToString(kemCiphertext, Base64.NO_WRAP),
                                ),
                        )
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
                            var lastProgress = -1f
                            var lastEmitMs = 0L
                            var bytesRead: Int
                            while (dataIn.read(buffer).also { bytesRead = it } != -1) {
                                totalRead += bytesRead
                                if (totalRead > sizeCap) {
                                    throw IllegalStateException(
                                        "Transfer exceeds maximum allowed size",
                                    )
                                }
                                cipher.update(buffer, 0, bytesRead)?.let { fileOut.write(it) }
                                if (fileLength > 0) {
                                    val progress =
                                        (totalRead.toFloat() / fileLength).coerceAtMost(1f)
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
                                        _state.value = MigrationClientState.Transferring(progress)
                                    }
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
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!cancelRequested) {
                        _state.value = MigrationClientState.Error(e.message ?: "Transfer Error")
                    }
                } finally {
                    cryptoManager.clearEphemeralKeys()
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

        internal companion object {
            const val MAX_ENCRYPTED_BYTES = MigrationPackager.MAX_UNCOMPRESSED_BYTES + 16L
            private const val CONNECT_TIMEOUT_MS = 5_000
            private const val FIRST_REPLY_TIMEOUT_MS = 10 * 60 * 1000
            private const val READ_TIMEOUT_MS = 30_000

            internal fun parseAllowedLocalAddress(ip: String): InetAddress {
                if (!isNumericIpLiteral(ip)) {
                    throw IllegalArgumentException(
                        "Transfer address must be a numeric local IP address",
                    )
                }
                val address =
                    runCatching { InetAddress.getByName(ip) }.getOrElse {
                        throw IllegalArgumentException("Invalid transfer IP address: $ip", it)
                    }
                if (
                    !address.isSiteLocalAddress &&
                    !address.isLinkLocalAddress &&
                    !address.isLoopbackAddress
                ) {
                    throw IllegalArgumentException(
                        "Transfer address must be on the local network",
                    )
                }
                return address
            }

            private fun isNumericIpLiteral(ip: String): Boolean {
                if (ip.isEmpty()) return false
                if (':' in ip) {
                    val host = ip.substringBefore('%')
                    val zone = if ('%' in ip) ip.substringAfter('%') else null
                    val validHost =
                        host.isNotEmpty() &&
                            host.all { ch ->
                                ch in '0'..'9' ||
                                    ch in 'a'..'f' ||
                                    ch in 'A'..'F' ||
                                    ch == ':' ||
                                    ch == '.'
                            }
                    val validZone =
                        zone == null ||
                            (
                                zone.isNotEmpty() &&
                                    zone.all { ch ->
                                        ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.'
                                    }
                            )
                    return validHost && validZone
                }
                val parts = ip.split('.')
                return parts.size == 4 &&
                    parts.all { part ->
                        part.length in 1..3 &&
                            part.all { it in '0'..'9' } &&
                            (part.toIntOrNull() ?: -1) in 0..255
                    }
            }
        }
    }
