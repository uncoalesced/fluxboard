// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Authenticated encryption (AES-256-GCM) boundary for [BloomMemoryVault].
 *
 * Keeps Android Keystore access behind an interface so on-device saves are hardware-backed while
 * JVM unit tests can exercise real AES-256-GCM encryption, tamper rejection, and legacy migration
 * without needing a Robolectric Keystore stub.
 */
interface BloomVaultCipher {
    fun isAvailable(): Boolean

    /** Encrypts [plaintext] with [aad], returning `(iv12, ciphertextWithGcmTag)`. */
    fun encrypt(
        plaintext: ByteArray,
        aad: ByteArray,
    ): Pair<ByteArray, ByteArray>?

    /** Decrypts [ciphertextWithGcmTag] using [iv] and [aad]; returns null on auth failure. */
    fun decrypt(
        iv: ByteArray,
        ciphertextWithGcmTag: ByteArray,
        aad: ByteArray,
    ): ByteArray?
}

internal object AndroidKeyStoreVaultCipher : BloomVaultCipher {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "fluxboard_bloom_vault_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128

    override fun isAvailable(): Boolean = getOrCreateKey() != null

    override fun encrypt(
        plaintext: ByteArray,
        aad: ByteArray,
    ): Pair<ByteArray, ByteArray>? {
        val key = getOrCreateKey() ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(aad)
            val encrypted = cipher.doFinal(plaintext)
            cipher.iv to encrypted
        }.getOrNull()
    }

    override fun decrypt(
        iv: ByteArray,
        ciphertextWithGcmTag: ByteArray,
        aad: ByteArray,
    ): ByteArray? {
        val key = getOrCreateKey() ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(ciphertextWithGcmTag)
        }.getOrNull()
    }

    private fun getOrCreateKey(): SecretKey? =
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (ks.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
                val generator =
                    KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec =
                    KeyGenParameterSpec
                        .Builder(
                            KEY_ALIAS,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                generator.init(spec)
                generator.generateKey()
            }
        }.getOrNull()
}
