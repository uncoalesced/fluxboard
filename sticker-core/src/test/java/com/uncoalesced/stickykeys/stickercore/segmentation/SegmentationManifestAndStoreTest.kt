// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.segmentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SegmentationManifestAndStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parses real segmentation manifest with exact tensor metadata`() {
        val manifestFile = File("src/main/assets/segmentation_manifest.json")
        assertTrue("Manifest asset should exist at ${manifestFile.path}", manifestFile.isFile)
        val manifest = SegmentationManifestLoader.parse(manifestFile.readText(Charsets.UTF_8))

        assertEquals(1, manifest.schemaVersion)
        assertEquals(SegmentationManifest.ALLOWED_MODELS_BASE_URL, manifest.baseUrl)
        assertEquals(3, manifest.models.size)

        val fast = manifest.findByTier(SegmentationTier.FAST)
        assertNotNull(fast)
        assertEquals("seg-fast", fast!!.id)
        assertEquals("input.1", fast.tensor.inputName)
        assertEquals("1959", fast.tensor.outputName)
        assertEquals(320, fast.tensor.inputWidth)
        assertFalse(fast.tensor.applySigmoid)
        assertTrue(fast.tensor.minMaxNormalize)
        assertEquals(1f / 255f, fast.tensor.rescaleFactor, 1e-6f)

        val balanced = manifest.findByTier(SegmentationTier.BALANCED)
        assertNotNull(balanced)
        assertEquals("seg-balanced", balanced!!.id)
        assertEquals(1024, balanced.tensor.inputWidth)
        assertEquals(1f, balanced.tensor.rescaleFactor, 1e-6f)
        assertEquals(128f, balanced.tensor.mean[0], 1e-4f)
        assertEquals(256f, balanced.tensor.std[0], 1e-4f)
        assertFalse(balanced.tensor.applySigmoid)
        assertTrue(balanced.tensor.minMaxNormalize)

        val studio = manifest.findByTier(SegmentationTier.STUDIO)
        assertNotNull(studio)
        assertEquals("seg-studio", studio!!.id)
        assertEquals(512, studio.tensor.inputWidth)
        assertTrue(studio.tensor.applySigmoid)
        assertFalse(studio.tensor.minMaxNormalize)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects manifest with non-pinned baseUrl`() {
        val json =
            """
            {
              "schemaVersion": 1,
              "baseUrl": "https://evil.example/models/",
              "models": []
            }
            """.trimIndent()
        SegmentationManifestLoader.parse(json)
    }

    @Test
    fun `store promotes verifies resolves and deletes model atomically`() {
        val root = tempFolder.newFolder("segmentation_models")
        val store = SegmentationModelStore(modelsRootDir = root)
        val payload = "onnx-test-payload".toByteArray(Charsets.UTF_8)
        val stageDir = store.stagingDir("seg-fast").apply { mkdirs() }
        val stagedFile = File(stageDir, "u2netp.onnx").apply { writeBytes(payload) }
        val sha = SegmentationModelStore.sha256Hex(stagedFile)

        val spec =
            SegmentationModelSpec(
                id = "seg-fast",
                displayName = "Fast Test",
                tier = SegmentationTier.FAST,
                chipClass = "CLASS_A",
                architecture = SegmentationArchitecture.U2NETP,
                diskBytes = payload.size.toLong(),
                estimatedRuntimeRamMb = 45,
                license = "Apache-2.0",
                copyrightNotice = "",
                sourceUrl = "",
                deviceVerified = false,
                tensor =
                    SegmentationTensorSpec(
                        inputName = "input.1",
                        inputShape = listOf(1, 3, 4, 4),
                        inputWidth = 4,
                        inputHeight = 4,
                        inputLayout = "NCHW",
                        inputDtype = "float32",
                        colorOrder = "RGB",
                        rescaleFactor = 1f / 255f,
                        mean = floatArrayOf(0.485f, 0.456f, 0.406f),
                        std = floatArrayOf(0.229f, 0.224f, 0.225f),
                        outputName = "1959",
                        outputShape = listOf(1, 1, 4, 4),
                        outputDtype = "float32",
                        applySigmoid = false,
                        minMaxNormalize = true,
                    ),
                files =
                    listOf(
                        SegmentationFileSpec(
                            localName = "u2netp.onnx",
                            releaseAssetName = "u2netp.onnx",
                            sizeBytes = payload.size.toLong(),
                            sha256 = sha,
                        ),
                    ),
            )
        val manifest =
            SegmentationManifest(
                schemaVersion = 1,
                baseUrl = SegmentationManifest.ALLOWED_MODELS_BASE_URL,
                models = listOf(spec),
            )

        assertNull(store.resolveInstalledModel(manifest))
        assertTrue(store.promoteFromStaging(spec, stageDir).isSuccess)
        assertTrue(store.isModelInstalled(manifest, spec.id))
        assertEquals(spec.id, store.resolveInstalledModel(manifest)?.id)

        // Mtime drift on a valid file must re-verify SHA-256 and preserve the installed model.
        val installedFile = store.modelFile(spec)
        installedFile.setLastModified(installedFile.lastModified() - 60_000L)
        assertTrue(
            "Valid model with shifted mtime must stay installed",
            store.isModelInstalled(manifest, spec.id),
        )

        // Corrupting the installed file causes reconciliation to drop it.
        installedFile.writeBytes("corrupted".toByteArray())
        assertFalse(store.isModelInstalled(manifest, spec.id))
        assertNull(store.resolveInstalledModel(manifest))

        // Re-promote then delete cleanly.
        val restage = store.stagingDir("seg-fast").apply { mkdirs() }
        File(restage, "u2netp.onnx").writeBytes(payload)
        assertTrue(store.promoteFromStaging(spec, restage).isSuccess)
        assertTrue(store.deleteModel(spec.id))
        assertFalse(store.isModelInstalled(manifest, spec.id))
    }

    @Test
    fun `promote rejects mismatched SHA-256`() {
        val root = tempFolder.newFolder("segmentation_models_bad_hash")
        val store = SegmentationModelStore(modelsRootDir = root)
        val payload = "tampered".toByteArray(Charsets.UTF_8)
        val stageDir = store.stagingDir("seg-fast").apply { mkdirs() }
        File(stageDir, "u2netp.onnx").writeBytes(payload)

        val spec =
            SegmentationModelSpec(
                id = "seg-fast",
                displayName = "Fast Test",
                tier = SegmentationTier.FAST,
                chipClass = "CLASS_A",
                architecture = SegmentationArchitecture.U2NETP,
                diskBytes = payload.size.toLong(),
                estimatedRuntimeRamMb = 45,
                license = "Apache-2.0",
                copyrightNotice = "",
                sourceUrl = "",
                deviceVerified = false,
                tensor =
                    SegmentationTensorSpec(
                        inputName = "input.1",
                        inputShape = listOf(1, 3, 4, 4),
                        inputWidth = 4,
                        inputHeight = 4,
                        inputLayout = "NCHW",
                        inputDtype = "float32",
                        colorOrder = "RGB",
                        rescaleFactor = 1f / 255f,
                        mean = floatArrayOf(0f, 0f, 0f),
                        std = floatArrayOf(1f, 1f, 1f),
                        outputName = "1959",
                        outputShape = listOf(1, 1, 4, 4),
                        outputDtype = "float32",
                        applySigmoid = false,
                        minMaxNormalize = true,
                    ),
                files =
                    listOf(
                        SegmentationFileSpec(
                            localName = "u2netp.onnx",
                            releaseAssetName = "u2netp.onnx",
                            sizeBytes = payload.size.toLong(),
                            sha256 = "0".repeat(64),
                        ),
                    ),
            )

        assertTrue(store.promoteFromStaging(spec, stageDir).isFailure)
    }

    @Test
    fun `postProcessMatte applies sigmoid and minMaxNormalize correctly`() {
        val logits = floatArrayOf(-10f, 0f, 10f)
        val sig =
            OnnxSubjectSegmenter.postProcessMatte(
                raw = logits,
                applySigmoid = true,
                minMaxNormalize = false,
            )
        assertTrue(sig[0] < 0.001f)
        assertEquals(0.5f, sig[1], 1e-4f)
        assertTrue(sig[2] > 0.999f)

        val rawRange = floatArrayOf(2f, 6f, 10f)
        val norm =
            OnnxSubjectSegmenter.postProcessMatte(
                raw = rawRange,
                applySigmoid = false,
                minMaxNormalize = true,
            )
        assertEquals(0f, norm[0], 1e-5f)
        assertEquals(0.5f, norm[1], 1e-5f)
        assertEquals(1f, norm[2], 1e-5f)

        val flat =
            OnnxSubjectSegmenter.postProcessMatte(
                raw = floatArrayOf(3f, 3f, 3f),
                applySigmoid = false,
                minMaxNormalize = true,
            )
        assertEquals(0f, flat[0], 1e-5f)
    }

    @Test
    fun `letterbox and unletterbox preserve aspect ratio`() {
        val lb = OnnxSubjectSegmenter.computeLetterbox(100, 200, 320, 320)
        assertEquals(160, lb.contentWidth)
        assertEquals(320, lb.contentHeight)
        assertEquals(80, lb.padX)
        assertEquals(0, lb.padY)

        // Build a 4x4 matte whose centered 2-column strip is 1.0 and letterbox borders are 0.0.
        val smallLb = OnnxSubjectSegmenter.computeLetterbox(2, 4, 4, 4)
        val matte =
            floatArrayOf(
                0f,
                1f,
                1f,
                0f,
                0f,
                1f,
                1f,
                0f,
                0f,
                1f,
                1f,
                0f,
                0f,
                1f,
                1f,
                0f,
            )
        val alpha =
            OnnxSubjectSegmenter.unletterboxAndResizeAlpha(
                matte = matte,
                matteWidth = 4,
                matteHeight = 4,
                letterbox = smallLb,
                outWidth = 2,
                outHeight = 4,
            )
        assertTrue(alpha.all { (it.toInt() and 0xFF) == 255 })
    }
}
