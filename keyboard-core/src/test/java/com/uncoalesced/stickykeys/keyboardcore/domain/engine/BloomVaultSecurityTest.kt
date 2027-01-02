// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import com.uncoalesced.stickykeys.keyboardcore.data.local.entity.PersonalWordEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class BloomVaultSecurityTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        BloomMemoryVault.cipherOverride = null
        BloomMemoryVault.forgetCachedState()
    }

    private fun testAes256GcmCipher(): BloomVaultCipher {
        val keyBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val key = SecretKeySpec(keyBytes, "AES")
        return object : BloomVaultCipher {
            override fun isAvailable(): Boolean = true

            override fun encrypt(
                plaintext: ByteArray,
                aad: ByteArray,
            ): Pair<ByteArray, ByteArray> {
                val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
                cipher.updateAAD(aad)
                return iv to cipher.doFinal(plaintext)
            }

            override fun decrypt(
                iv: ByteArray,
                ciphertextWithGcmTag: ByteArray,
                aad: ByteArray,
            ): ByteArray? =
                runCatching {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                    cipher.updateAAD(aad)
                    cipher.doFinal(ciphertextWithGcmTag)
                }.getOrNull()
        }
    }

    @Test
    fun `encrypted BME4 vault hides confidential learned words on disk and round-trips cleanly`() {
        BloomMemoryVault.cipherOverride = testAes256GcmCipher()
        val vaultFile = File(tempFolder.root, "bloom_user_memory.bin")
        val secretWord = "hunter2ConfidentialVaultToken"

        BloomMemoryVault.save(
            file = vaultFile,
            glideOffsets = FloatArray(52),
            tapOffsets = FloatArray(52),
            unigrams = listOf(PersonalWordEntity(secretWord, 9, 1_700_000_000L)),
            bigrams = emptyList(),
        )

        val rawBytes = vaultFile.readBytes()
        assertFalse(
            "Encrypted vault must never contain plaintext learned words",
            String(rawBytes, Charsets.ISO_8859_1).contains(secretWord),
        )
        assertEquals(
            "Encrypted (AES-256-GCM / BME4)",
            BloomMemoryVault.inspectVaultFormat(vaultFile),
        )

        val loaded = BloomMemoryVault.load(vaultFile)
        assertNotNull(loaded)
        assertEquals(secretWord, loaded!!.unigrams.single().word)
    }

    @Test
    fun `single bit flip in encrypted BME4 vault is rejected by GCM tag`() {
        BloomMemoryVault.cipherOverride = testAes256GcmCipher()
        val vaultFile = File(tempFolder.root, "bloom_user_memory.bin")

        BloomMemoryVault.save(
            file = vaultFile,
            glideOffsets = FloatArray(52),
            tapOffsets = FloatArray(52),
            unigrams = listOf(PersonalWordEntity("confidential", 3, 1_700_000_000L)),
            bigrams = emptyList(),
        )

        val tampered = vaultFile.readBytes()
        tampered[tampered.size - 5] = (tampered[tampered.size - 5].toInt() xor 1).toByte()
        vaultFile.writeBytes(tampered)

        assertNull(BloomMemoryVault.load(vaultFile))
    }

    @Test
    fun `legacy plaintext BMEM vault loads and migrates to encrypted BME4 on save`() {
        val vaultFile = File(tempFolder.root, "bloom_user_memory.bin")
        val legacyDisabled =
            object : BloomVaultCipher {
                override fun isAvailable(): Boolean = false

                override fun encrypt(
                    plaintext: ByteArray,
                    aad: ByteArray,
                ): Pair<ByteArray, ByteArray>? = null

                override fun decrypt(
                    iv: ByteArray,
                    ciphertextWithGcmTag: ByteArray,
                    aad: ByteArray,
                ): ByteArray? = null
            }

        BloomMemoryVault.cipherOverride = legacyDisabled
        BloomMemoryVault.save(
            file = vaultFile,
            glideOffsets = FloatArray(52),
            tapOffsets = FloatArray(52),
            unigrams = listOf(PersonalWordEntity("migratedWord", 4, 1_700_000_000L)),
            bigrams = emptyList(),
        )
        assertEquals("Legacy plaintext (BMEM)", BloomMemoryVault.inspectVaultFormat(vaultFile))

        BloomMemoryVault.cipherOverride = testAes256GcmCipher()
        val loaded = BloomMemoryVault.load(vaultFile)
        assertNotNull(loaded)
        assertEquals("migratedWord", loaded!!.unigrams.single().word)

        BloomMemoryVault.save(
            file = vaultFile,
            glideOffsets = loaded.glideOffsets,
            tapOffsets = loaded.tapOffsets,
            unigrams = loaded.unigrams,
            bigrams = loaded.bigrams,
        )
        assertEquals(
            "Encrypted (AES-256-GCM / BME4)",
            BloomMemoryVault.inspectVaultFormat(vaultFile),
        )
        assertFalse(String(vaultFile.readBytes(), Charsets.ISO_8859_1).contains("migratedWord"))
    }

    @Test
    fun `oversized vault file above 4 MB cap is rejected before reading`() {
        val vaultFile = File(tempFolder.root, "oversized_vault.bin")
        vaultFile.writeBytes(ByteArray((BloomMemoryVault.MAX_VAULT_BYTES + 1024L).toInt()))

        assertTrue(vaultFile.length() > BloomMemoryVault.MAX_VAULT_BYTES)
        assertNull(BloomMemoryVault.load(vaultFile))
    }
}
