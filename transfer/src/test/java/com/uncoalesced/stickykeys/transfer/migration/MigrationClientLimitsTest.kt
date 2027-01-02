// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.transfer.crypto.CryptoManager
import com.uncoalesced.stickykeys.transfer.pairing.NetworkDiscoveryManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingToken
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.ServerSocket
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class MigrationClientLimitsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun newClient(name: String): Triple<MigrationClient, File, File> {
        val dataDir = folder.newFolder(name)
        val context: Context =
            object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
                override fun getDataDir() = dataDir

                override fun getFilesDir() = File(dataDir, "files").apply { mkdirs() }

                override fun getCacheDir() = File(dataDir, "cache").apply { mkdirs() }
            }
        val crypto = CryptoManager()
        val pairing = PairingManager(crypto, mock(NetworkDiscoveryManager::class.java))
        val packager = MigrationPackager(context) { true }
        val client = MigrationClient(pairing, crypto, packager)
        return Triple(client, dataDir, context.filesDir)
    }

    private fun fakeServer(
        declaredLength: Long,
        streamBytes: Int,
    ): ServerSocket {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket ->
                    val dataIn = DataInputStream(socket.getInputStream())
                    // Consume client public keys + HMAC proof.
                    dataIn.readUTF()
                    val kemKey = dataIn.readUTF()
                    dataIn.readUTF()

                    val dataOut = DataOutputStream(socket.getOutputStream())
                    dataOut.write(CryptoManager().encapsulate(kemKey).encapsulation)
                    dataOut.write(ByteArray(12))
                    dataOut.writeLong(declaredLength)
                    dataOut.flush()
                    if (streamBytes > 0) {
                        val chunk = ByteArray(4096)
                        var remaining = streamBytes
                        while (remaining > 0) {
                            val toWrite = minOf(chunk.size, remaining)
                            dataOut.write(chunk, 0, toWrite)
                            remaining -= toWrite
                        }
                        dataOut.flush()
                    }
                }
            }
            runCatching { server.close() }
        }
        return server
    }

    @Test
    fun `shouldEmitProgress throttles below 1 percent and 50 ms`() {
        assertTrue(shouldEmitProgress(lastProgress = -1f, lastEmitMs = 0L, 0.001f, 100L))
        assertFalse(shouldEmitProgress(lastProgress = 0.10f, lastEmitMs = 100L, 0.105f, 120L))
        assertTrue(shouldEmitProgress(lastProgress = 0.10f, lastEmitMs = 100L, 0.11f, 110L))
        assertTrue(shouldEmitProgress(lastProgress = 0.10f, lastEmitMs = 100L, 0.102f, 150L))
        assertTrue(shouldEmitProgress(lastProgress = 0.999f, lastEmitMs = 100L, 1.0f, 105L))
    }

    @Test
    fun `client rejects declared length above maxEncryptedBytes`() =
        runBlocking {
            val (client, _, filesDir) = newClient("declared-limit")
            client.maxEncryptedBytes = 1024L
            val server = fakeServer(declaredLength = 2048L, streamBytes = 0)
            val serverPublicKey = CryptoManager().generateEphemeralKeyPair()
            val token =
                PairingToken(
                    publicKeyBase64 = serverPublicKey,
                    ip = "127.0.0.1",
                    port = server.localPort,
                    timestamp = System.currentTimeMillis(),
                    authSecret =
                        android.util.Base64.encodeToString(
                            ByteArray(CryptoManager.AUTH_SECRET_BYTES) { 1 },
                            android.util.Base64.NO_WRAP,
                        ),
                ).toJsonString()

            withTimeout(10_000) {
                client.startTransfer(token)
            }

            val state = client.state.value
            assertTrue("Expected error state, got $state", state is MigrationClientState.Error)
            assertEquals(
                "Transfer exceeds maximum allowed size",
                (state as MigrationClientState.Error).message,
            )
            assertFalse(File(filesDir, StagedRestore.MARKER).exists())
        }

    @Test
    fun `client stops reading when streamed bytes exceed maxEncryptedBytes`() =
        runBlocking {
            val (client, _, filesDir) = newClient("stream-limit")
            client.maxEncryptedBytes = 1024L
            val server = fakeServer(declaredLength = 512L, streamBytes = 8192)
            val serverPublicKey = CryptoManager().generateEphemeralKeyPair()
            val token =
                PairingToken(
                    publicKeyBase64 = serverPublicKey,
                    ip = "127.0.0.1",
                    port = server.localPort,
                    timestamp = System.currentTimeMillis(),
                    authSecret =
                        android.util.Base64.encodeToString(
                            ByteArray(CryptoManager.AUTH_SECRET_BYTES) { 1 },
                            android.util.Base64.NO_WRAP,
                        ),
                ).toJsonString()

            withTimeout(10_000) {
                client.startTransfer(token)
            }

            val state = client.state.value
            assertTrue("Expected error state, got $state", state is MigrationClientState.Error)
            assertEquals(
                "Transfer exceeds maximum allowed size",
                (state as MigrationClientState.Error).message,
            )
            assertFalse(File(filesDir, StagedRestore.MARKER).exists())
        }
}
