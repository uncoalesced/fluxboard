// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.transfer.crypto.CryptoManager
import com.uncoalesced.stickykeys.transfer.pairing.NetworkDiscoveryManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingManager
import com.uncoalesced.stickykeys.transfer.pairing.PairingToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * The real server and client, one JVM, two phones.
 *
 * Each phone has its own object graph and its own data directory. Sharing one CryptoManager
 * would let the receiver's fresh key replace the sender's; sharing one cacheDir would let the
 * receiver's scratch sweep delete the sender's payload mid-send.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class TransferLoopbackTest {
    @get:Rule
    val folder = TemporaryFolder()

    private inner class Phone(
        name: String,
    ) {
        val dataDir: File = folder.newFolder(name)
        val context: Context =
            object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
                override fun getDataDir() = this@Phone.dataDir

                override fun getFilesDir() = File(dataDir, "files").apply { mkdirs() }

                override fun getCacheDir() = File(dataDir, "cache").apply { mkdirs() }

                override fun getDatabasePath(name: String) =
                    File(dataDir, "databases/$name").also { it.parentFile?.mkdirs() }
            }

        // Stub the test network to loopback so the sender and receiver stay on one JVM.
        private val crypto = CryptoManager()
        private val networkDiscovery =
            mock(NetworkDiscoveryManager::class.java).also {
                `when`(it.getLocalIpAddress()).thenReturn("127.0.0.1")
            }
        private val pairing = PairingManager(crypto, networkDiscovery)
        val packager = MigrationPackager(context) { true }
        val server = MigrationServer(pairing, crypto, packager)
        val client = MigrationClient(pairing, crypto, packager)

        fun file(relative: String) = File(dataDir, relative)
    }

    private fun senderWithData(): Phone =
        Phone("sender").apply {
            val db = context.getDatabasePath("stickykeys_db")
            SQLiteDatabase.openOrCreateDatabase(db, null).use {
                it.execSQL("CREATE TABLE stickers (id TEXT)")
                it.execSQL("INSERT INTO stickers VALUES ('s1')")
            }
            file("shared_prefs").mkdirs()
            file("shared_prefs/keyboard_preferences.xml").writeText("<map />")
            file("files/stickers").mkdirs()
            file("files/stickers/s1.sticker").writeBytes(ByteArray(4096) { it.toByte() })
        }

    /** Runs a send and a receive; [route] may point the receiver somewhere else first. */
    private fun transfer(
        sender: Phone,
        receiver: Phone,
        route: (String) -> String = { it },
    ) = runBlocking {
        val serving = launch(Dispatchers.IO) { sender.server.startServer(includeClipboard = true) }
        val waiting =
            withTimeout(10_000) {
                sender.server.state.first { it is MigrationServerState.WaitingForConnection }
            } as MigrationServerState.WaitingForConnection
        withTimeout(30_000) { receiver.client.startTransfer(route(waiting.pairingToken)) }
        sender.server.stopServer()
        serving.join()
    }

    @Test
    fun `a transfer stages the data and the next start puts it in place`() {
        val sender = senderWithData()
        val receiver = Phone("receiver")

        transfer(sender, receiver)

        assertEquals(MigrationClientState.Success, receiver.client.state.value)
        assertTrue(receiver.file("files/${StagedRestore.MARKER}").exists())
        // Nothing live is replaced until the next start.
        assertFalse(receiver.file("files/stickers/s1.sticker").exists())

        StagedRestore.apply(receiver.dataDir, receiver.context.filesDir)

        assertEquals(
            sender.file("files/stickers/s1.sticker").readBytes().toList(),
            receiver.file("files/stickers/s1.sticker").readBytes().toList(),
        )
        assertEquals("<map />", receiver.file("shared_prefs/keyboard_preferences.xml").readText())
        val restored = receiver.file("databases/stickykeys_db").path
        SQLiteDatabase.openDatabase(restored, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT id FROM stickers", null).use {
                assertTrue(it.moveToFirst())
                assertEquals("s1", it.getString(0))
            }
        }
    }

    @Test
    fun `one changed ciphertext byte fails the receive and stages nothing`() {
        val sender = senderWithData()
        val receiver = Phone("receiver")

        transfer(sender, receiver) { token ->
            val parsed = PairingToken.fromJsonString(token)!!
            // 12-byte IV and 8-byte length come first; flip a byte well inside the ciphertext.
            val proxy = flippingProxy(targetPort = parsed.port, flipAt = 20L + 100)
            parsed.copy(port = proxy.localPort).toJsonString()
        }

        assertTrue(receiver.client.state.value is MigrationClientState.Error)
        assertFalse(receiver.file("files/${StagedRestore.MARKER}").exists())
        assertFalse(receiver.file("files/${StagedRestore.STAGING_DIR}").exists())
    }

    @Test
    fun `rogue client with wrong secret is rejected while authorized receiver succeeds`() {
        val sender = senderWithData()
        val rogue = Phone("rogue")
        val victim = Phone("victim")
        runBlocking {
            val serving =
                launch(Dispatchers.IO) {
                    sender.server.startServer(includeClipboard = true)
                }
            val waiting =
                withTimeout(10_000) {
                    sender.server.state.first { it is MigrationServerState.WaitingForConnection }
                } as MigrationServerState.WaitingForConnection
            assertTrue(waiting.includeClipboard)
            val parsed = PairingToken.fromJsonString(waiting.pairingToken)!!
            val badToken = parsed.copy(authSecret = "AAAA").toJsonString()
            withTimeout(10_000) { rogue.client.startTransfer(badToken) }
            assertTrue(rogue.client.state.value is MigrationClientState.Error)

            withTimeout(30_000) { victim.client.startTransfer(waiting.pairingToken) }
            assertEquals(MigrationClientState.Success, victim.client.state.value)
            sender.server.stopServer()
            serving.join()
        }
    }

    /** Forwards one connection to [targetPort], inverting the byte at [flipAt] on the way back. */
    private fun flippingProxy(
        targetPort: Int,
        flipAt: Long,
    ): ServerSocket {
        val listener = ServerSocket(0)
        thread(isDaemon = true) {
            listener.accept().use { downstream ->
                Socket("127.0.0.1", targetPort).use { upstream ->
                    thread(isDaemon = true) {
                        runCatching {
                            downstream.getInputStream().copyTo(upstream.getOutputStream())
                        }
                    }
                    runCatching {
                        val input = upstream.getInputStream()
                        val out = downstream.getOutputStream()
                        val buffer = ByteArray(4096)
                        var position = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            val index = flipAt - position
                            if (index in 0 until n) {
                                val i = index.toInt()
                                buffer[i] = (buffer[i].toInt() xor 1).toByte()
                            }
                            position += n
                            out.write(buffer, 0, n)
                        }
                        downstream.shutdownOutput()
                    }
                }
            }
            listener.close()
        }
        return listener
    }
}
