// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceModelStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun testManifest(
        tinyBytes: ByteArray,
        baseBytes: ByteArray,
        tokensBytes: ByteArray,
    ): VoiceModelManifest =
        VoiceModelManifest(
            schemaVersion = 1,
            baseUrl = VoiceModelManifest.ALLOWED_MODELS_BASE_URL,
            vad =
                VoiceVadSpec(
                    "silero-vad-v5",
                    "voice/silero_vad_v5.onnx",
                    10,
                    "0".repeat(64),
                    "MIT",
                ),
            models =
                listOf(
                    VoiceModelSpec(
                        id = VoiceModelManifest.MODEL_ID_TINY,
                        displayName = "Tiny",
                        tier = ChipClass.CLASS_A,
                        architecture = VoiceModelArchitecture.MOONSHINE_V2,
                        languageTag = "en",
                        diskBytes = (tinyBytes.size + tokensBytes.size).toLong(),
                        estimatedRuntimeRamMb = 140,
                        supportsDialects = setOf("en-US"),
                        license = "MIT",
                        deviceVerified = false,
                        files =
                            listOf(
                                ModelFileSpec(
                                    "encoder_model.ort",
                                    "moonshine-tiny-en-encoder_model.ort",
                                    tinyBytes.size.toLong(),
                                    sha256(tinyBytes),
                                ),
                                ModelFileSpec(
                                    "tokens.txt",
                                    "moonshine-tiny-en-tokens.txt",
                                    tokensBytes.size.toLong(),
                                    sha256(tokensBytes),
                                ),
                            ),
                    ),
                    VoiceModelSpec(
                        id = VoiceModelManifest.MODEL_ID_BASE,
                        displayName = "Base",
                        tier = ChipClass.CLASS_B,
                        architecture = VoiceModelArchitecture.MOONSHINE_V2,
                        languageTag = "en",
                        diskBytes = (baseBytes.size + tokensBytes.size).toLong(),
                        estimatedRuntimeRamMb = 290,
                        supportsDialects = setOf("en-US"),
                        license = "MIT",
                        deviceVerified = false,
                        files =
                            listOf(
                                ModelFileSpec(
                                    "encoder_model.ort",
                                    "moonshine-base-en-encoder_model.ort",
                                    baseBytes.size.toLong(),
                                    sha256(baseBytes),
                                ),
                                ModelFileSpec(
                                    "tokens.txt",
                                    "moonshine-base-en-tokens.txt",
                                    tokensBytes.size.toLong(),
                                    sha256(tokensBytes),
                                ),
                            ),
                    ),
                ),
        )

    @Test
    fun `promoteFromStaging verifies sha256 reconciles tamper and protects activeModelId`() {
        val root = tempFolder.newFolder("voice_models")
        val store = VoiceModelStore(root)
        val tinyEnc = "tiny-encoder-payload".toByteArray()
        val baseEnc = "base-encoder-payload-larger".toByteArray()
        val tokens = "tok\n".toByteArray()
        val manifest = testManifest(tinyEnc, baseEnc, tokens)
        val tinySpec = manifest.findModel(VoiceModelManifest.MODEL_ID_TINY)!!

        // Tampered staging file must fail promotion
        val badStage = tempFolder.newFolder("bad_stage")
        File(badStage, "encoder_model.ort").writeBytes("corrupted".toByteArray())
        File(badStage, "tokens.txt").writeBytes(tokens)
        assertTrue(store.promoteFromStaging(tinySpec, badStage).isFailure)
        assertFalse(store.isModelInstalled(manifest, tinySpec.id))

        // Valid staging promotes atomically and registers installed record
        val goodStage = tempFolder.newFolder("good_stage")
        File(goodStage, "encoder_model.ort").writeBytes(tinyEnc)
        File(goodStage, "tokens.txt").writeBytes(tokens)
        assertTrue(store.promoteFromStaging(tinySpec, goodStage).isSuccess)
        assertTrue(store.isModelInstalled(manifest, tinySpec.id))

        // Active model cannot be deleted while in use
        store.activeModelId = tinySpec.id
        assertFalse(store.deleteModel(tinySpec.id))
        store.activeModelId = null

        // Tampered installed file is caught and pruned on reconciliation
        File(store.modelDir(tinySpec.id), "encoder_model.ort").writeBytes("x".toByteArray())
        assertEquals(emptySet<String>(), store.installedModelIds(manifest))

        // Re-promote clean and verify deleteModel works when inactive
        val cleanStage = tempFolder.newFolder("clean_stage")
        File(cleanStage, "encoder_model.ort").writeBytes(tinyEnc)
        File(cleanStage, "tokens.txt").writeBytes(tokens)
        assertTrue(store.promoteFromStaging(tinySpec, cleanStage).isSuccess)
        assertTrue(store.deleteModel(tinySpec.id))
        assertFalse(store.isModelInstalled(manifest, tinySpec.id))
    }

    @Test
    fun `findMatchingSpec disambiguates tiny vs base sharing identical localNames by size`() {
        val root = tempFolder.newFolder("voice_models_disambiguate")
        val store = VoiceModelStore(root)
        val tinyEnc = "tiny-encoder".toByteArray()
        val baseEnc = "base-encoder-with-more-bytes".toByteArray()
        val tokens = "tok\n".toByteArray()
        val manifest = testManifest(tinyEnc, baseEnc, tokens)

        val baseSelected =
            listOf(
                VoiceModelStore.SelectedFile("encoder_model.ort", baseEnc.size.toLong()),
                VoiceModelStore.SelectedFile("tokens.txt", tokens.size.toLong()),
            )
        val matched = store.findMatchingSpec(manifest, baseSelected)
        assertEquals(VoiceModelManifest.MODEL_ID_BASE, matched?.id)
    }
}
