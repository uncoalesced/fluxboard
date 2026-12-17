// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class StickerTransferServiceTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `receiveSticker fails on tampered AES-GCM ciphertext and deletes output file`() =
        runBlocking {
            val aesKey = ByteArray(16) { (it + 1).toByte() }
            val iv = ByteArray(12) { (it + 7).toByte() }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(aesKey, "AES"),
                GCMParameterSpec(128, iv),
            )
            val sealed = cipher.doFinal("sticker-payload".toByteArray())
            // Flip one ciphertext byte to invalidate the GCM authentication tag.
            sealed[0] = (sealed[0].toInt() xor 0xFF).toByte()

            val payload =
                ByteArrayOutputStream()
                    .apply {
                        write(iv)
                        write(1) // protocol version byte
                        write(sealed)
                    }.toByteArray()

            val linkManager = mock(LinkSharingManager::class.java)
            `when`(linkManager.connectToLink("https://relay.invalid/s")).thenReturn(
                ReceiveContext(
                    inputStream = ByteArrayInputStream(payload),
                    outputStream = ByteArrayOutputStream(),
                    aesKey = aesKey,
                ),
            )

            val service = StickerTransferService(linkManager, mock(RelayClient::class.java))
            val outFile = tempFolder.newFile("received.webp")
            val result =
                runCatching {
                    service.receiveSticker("https://relay.invalid/s", outFile)
                }
            assertTrue(result.isFailure)
            assertFalse("Tampered file must be deleted", outFile.exists())
        }
}
