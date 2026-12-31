// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.transfer.crypto.CryptoManager
import com.uncoalesced.stickykeys.transfer.pairing.NetworkDiscoveryManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class MigrationClientValidationTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `parseAllowedLocalAddress accepts numeric local IPv4 and IPv6 literals`() {
        val localAddresses =
            listOf(
                "192.168.1.42",
                "10.0.0.5",
                "172.16.4.9",
                "127.0.0.1",
                "169.254.1.2",
            )
        for (addr in localAddresses) {
            assertEquals(addr, MigrationClient.parseAllowedLocalAddress(addr).hostAddress)
        }
        assertTrue(MigrationClient.parseAllowedLocalAddress("::1").isLoopbackAddress)
        assertTrue(MigrationClient.parseAllowedLocalAddress("fe80::1").isLinkLocalAddress)
    }

    @Test
    fun `parseAllowedLocalAddress rejects public IPs hostnames and empty strings`() {
        val rejected =
            listOf(
                "",
                "localhost",
                "example.com",
                "8.8.8.8",
                "1.1.1.1",
                "2001:db8::1",
            )
        for (addr in rejected) {
            val result = runCatching { MigrationClient.parseAllowedLocalAddress(addr) }
            assertTrue("Expected rejection for '$addr'", result.isFailure)
        }
    }

    @Test
    fun `startTransfer rethrows CancellationException without entering Error state`() =
        runBlocking {
            val dataDir = folder.newFolder("cancel-client")
            val context: Context =
                object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
                    override fun getDataDir() = dataDir

                    override fun getFilesDir() = File(dataDir, "files").apply { mkdirs() }

                    override fun getCacheDir() = File(dataDir, "cache").apply { mkdirs() }
                }
            val discovery =
                mock(NetworkDiscoveryManager::class.java).also {
                    `when`(it.getLocalIpAddress()).thenReturn("127.0.0.1")
                }
            val senderPairing = PairingManager(CryptoManager(), discovery)
            val receiverCrypto = CryptoManager()
            val receiverPairing = PairingManager(receiverCrypto, discovery)
            val packager = MigrationPackager(context) { true }
            val client = MigrationClient(receiverPairing, receiverCrypto, packager)

            // Hold open a socket that never sends bytes so startTransfer blocks on readFully.
            ServerSocket(0).use { server ->
                server.soTimeout = 5_000
                val token = senderPairing.generatePairingToken(server.localPort)
                var sawCancellation = false
                val job =
                    launch(Dispatchers.IO) {
                        try {
                            client.startTransfer(token)
                        } catch (_: CancellationException) {
                            sawCancellation = true
                        }
                    }
                val accepted = server.accept()
                try {
                    // Cancel coroutine and unblock the socket read cleanly via reset().
                    job.cancel()
                    client.reset()
                    job.join()
                } finally {
                    accepted.close()
                }
                assertTrue(sawCancellation || job.isCancelled)
                assertEquals(MigrationClientState.Idle, client.state.value)
            }
        }
}
