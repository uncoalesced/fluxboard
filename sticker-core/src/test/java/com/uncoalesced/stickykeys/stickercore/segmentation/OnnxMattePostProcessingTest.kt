// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.segmentation

import com.uncoalesced.stickykeys.nativecore.StickerFxNative
import com.uncoalesced.stickykeys.nativecore.StickerFxParams
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnnxMattePostProcessingTest {
    @Test
    fun `computeLetterbox handles landscape portrait square and degenerate sizes`() {
        val landscape = OnnxSubjectSegmenter.computeLetterbox(1600, 800, 320, 320)
        assertEquals(320, landscape.contentWidth)
        assertEquals(160, landscape.contentHeight)
        assertEquals(0, landscape.padX)
        assertEquals(80, landscape.padY)

        val portrait = OnnxSubjectSegmenter.computeLetterbox(800, 1600, 320, 320)
        assertEquals(160, portrait.contentWidth)
        assertEquals(320, portrait.contentHeight)
        assertEquals(80, portrait.padX)
        assertEquals(0, portrait.padY)

        val square = OnnxSubjectSegmenter.computeLetterbox(512, 512, 320, 320)
        assertEquals(320, square.contentWidth)
        assertEquals(320, square.contentHeight)
        assertEquals(0, square.padX)
        assertEquals(0, square.padY)

        val nonSquareDst = OnnxSubjectSegmenter.computeLetterbox(1000, 500, 320, 240)
        assertEquals(320, nonSquareDst.contentWidth)
        assertEquals(160, nonSquareDst.contentHeight)
        assertEquals(0, nonSquareDst.padX)
        assertEquals(40, nonSquareDst.padY)

        val zeroSrc = OnnxSubjectSegmenter.computeLetterbox(0, 0, 320, 320)
        assertTrue(zeroSrc.contentWidth in 1..320)
        assertTrue(zeroSrc.contentHeight in 1..320)
    }

    @Test
    fun `postProcessMatte clamps extreme sigmoid logits and handles empty input`() {
        val extreme =
            floatArrayOf(
                Float.NEGATIVE_INFINITY,
                -200f,
                -88f,
                0f,
                88f,
                200f,
                Float.POSITIVE_INFINITY,
            )
        val sig =
            OnnxSubjectSegmenter.postProcessMatte(
                raw = extreme,
                applySigmoid = true,
                minMaxNormalize = false,
            )
        assertTrue(sig.all { it.isFinite() && it in 0f..1f })
        assertTrue(sig[0] < 1e-6f)
        assertEquals(0.5f, sig[3], 1e-5f)
        assertTrue(sig[6] > 0.99999f)

        val sigNorm =
            OnnxSubjectSegmenter.postProcessMatte(
                raw = floatArrayOf(-5f, 0f, 5f),
                applySigmoid = true,
                minMaxNormalize = true,
            )
        assertEquals(0f, sigNorm[0], 1e-5f)
        assertEquals(1f, sigNorm[2], 1e-5f)
        assertEquals(0.5f, sigNorm[1], 1e-3f)

        val clamped =
            OnnxSubjectSegmenter.postProcessMatte(
                raw = floatArrayOf(-0.4f, 0.35f, 1.8f),
                applySigmoid = false,
                minMaxNormalize = false,
            )
        assertEquals(0f, clamped[0], 1e-6f)
        assertEquals(0.35f, clamped[1], 1e-6f)
        assertEquals(1f, clamped[2], 1e-6f)

        val empty =
            OnnxSubjectSegmenter.postProcessMatte(
                raw = FloatArray(0),
                applySigmoid = true,
                minMaxNormalize = true,
            )
        assertEquals(0, empty.size)
    }

    @Test
    fun `postProcessMatte sanitizes NaN and infinities without corrupting minMaxNormalize`() {
        val mixed =
            floatArrayOf(
                Float.NaN,
                Float.NEGATIVE_INFINITY,
                2f,
                6f,
                10f,
                Float.POSITIVE_INFINITY,
            )
        val norm =
            OnnxSubjectSegmenter.postProcessMatte(
                raw = mixed,
                applySigmoid = false,
                minMaxNormalize = true,
            )
        assertEquals(0f, norm[0], 1e-6f)
        assertEquals(0f, norm[1], 1e-6f)
        assertEquals(0f, norm[2], 1e-5f)
        assertEquals(0.5f, norm[3], 1e-5f)
        assertEquals(1f, norm[4], 1e-5f)
        assertEquals(1f, norm[5], 1e-6f)

        val allNonFinite =
            OnnxSubjectSegmenter.postProcessMatte(
                raw = floatArrayOf(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY),
                applySigmoid = false,
                minMaxNormalize = true,
            )
        assertEquals(0f, allNonFinite[0], 1e-6f)
        assertEquals(0f, allNonFinite[1], 1e-6f)
        assertEquals(1f, allNonFinite[2], 1e-6f)
    }

    @Test
    fun `unletterboxAndResizeAlpha interpolates landscape content and ignores padding`() {
        // 4x4 matte with horizontal foreground band centered vertically (rows 1 and 2).
        val lb = OnnxSubjectSegmenter.computeLetterbox(4, 2, 4, 4)
        val matte =
            floatArrayOf(
                0f,
                0f,
                0f,
                0f,
                0f,
                0.5f,
                1f,
                1.5f,
                0f,
                0.5f,
                1f,
                1.5f,
                0f,
                0f,
                0f,
                0f,
            )
        val alpha =
            OnnxSubjectSegmenter.unletterboxAndResizeAlpha(
                matte = matte,
                matteWidth = 4,
                matteHeight = 4,
                letterbox = lb,
                outWidth = 4,
                outHeight = 2,
            )
        assertEquals(8, alpha.size)
        assertEquals(0, alpha[0].toInt() and 0xFF)
        assertEquals(128, alpha[1].toInt() and 0xFF)
        assertEquals(255, alpha[2].toInt() and 0xFF)
        assertEquals(255, alpha[3].toInt() and 0xFF)
        assertEquals(0, alpha[4].toInt() and 0xFF)
        assertEquals(255, alpha[7].toInt() and 0xFF)

        val single =
            OnnxSubjectSegmenter.unletterboxAndResizeAlpha(
                matte = floatArrayOf(0.5f),
                matteWidth = 1,
                matteHeight = 1,
                letterbox = OnnxSubjectSegmenter.computeLetterbox(1, 1, 1, 1),
                outWidth = 1,
                outHeight = 1,
            )
        assertEquals(1, single.size)
        assertEquals(128, single[0].toInt() and 0xFF)
    }

    @Test
    fun `unletterboxAndResizeAlpha interpolates midpoints smoothly across odd dimensions`() {
        val lb = OnnxSubjectSegmenter.computeLetterbox(3, 1, 3, 1)
        val matte = floatArrayOf(0f, 1f, 0f)
        val alpha =
            OnnxSubjectSegmenter.unletterboxAndResizeAlpha(
                matte = matte,
                matteWidth = 3,
                matteHeight = 1,
                letterbox = lb,
                outWidth = 5,
                outHeight = 1,
            )
        val values = alpha.map { it.toInt() and 0xFF }
        assertEquals(0, values[0])
        assertTrue(values[1] in 120..135)
        assertEquals(255, values[2])
        assertTrue(values[3] in 120..135)
        assertEquals(0, values[4])
    }

    @Test
    fun `boxBlurAlpha softens step edges handles edge pixels and preserves uniform fields`() {
        val uniform = ByteArray(16) { 200.toByte() }
        val blurredUniform = OnnxSubjectSegmenter.boxBlurAlpha(uniform, 4, 4, radius = 1)
        assertArrayEquals(uniform, blurredUniform)

        val unchanged = OnnxSubjectSegmenter.boxBlurAlpha(uniform, 4, 4, radius = 0)
        assertTrue(unchanged === uniform)

        val zeroDims = OnnxSubjectSegmenter.boxBlurAlpha(ByteArray(0), 0, 4, radius = 1)
        assertEquals(0, zeroDims.size)

        // 5x5 image with sharp center pixel.
        val impulse = ByteArray(25)
        impulse[12] = 255.toByte()
        val r1 = OnnxSubjectSegmenter.boxBlurAlpha(impulse, 5, 5, radius = 1)
        val r1Center = r1[12].toInt() and 0xFF
        val r1Neighbor = r1[13].toInt() and 0xFF
        val r1Corner = r1[0].toInt() and 0xFF
        assertTrue(r1Center in 20..40)
        assertTrue(r1Neighbor in 20..40)
        assertEquals(0, r1Corner)

        val r2 = OnnxSubjectSegmenter.boxBlurAlpha(impulse, 5, 5, radius = 2)
        assertTrue((r2[0].toInt() and 0xFF) > 0)
    }

    @Test
    fun `stickerFxNative falls back safely on JVM without loaded native library`() {
        val params =
            StickerFxParams(
                applySigmoid = true,
                minMaxNormalize = true,
                defringeEnabled = true,
                autoCropEnabled = true,
                maxSidePx = 512,
            )
        val packed = params.toPackedIntArray()
        assertEquals(18, packed.size)
        assertEquals(0b1111, packed[6])
        assertEquals(512, packed[17])

        assertNull(StickerFxNative.abiVersion())
        assertNull(
            StickerFxNative.processCutout(
                sourceRgba = intArrayOf(0xFFFFFFFF.toInt()),
                srcWidth = 1,
                srcHeight = 1,
                rawMatte = floatArrayOf(1f),
                matteWidth = 1,
                matteHeight = 1,
                params = params,
            ),
        )
        assertNull(
            StickerFxNative.processCutout(
                sourceRgba = IntArray(0),
                srcWidth = 0,
                srcHeight = 1,
                rawMatte = null,
                matteWidth = 0,
                matteHeight = 0,
                params = params,
            ),
        )
        // Int overflow guard: 65536 * 65536 wraps to 0 as Int, must still fail via Long check.
        assertNull(
            StickerFxNative.processCutout(
                sourceRgba = IntArray(0),
                srcWidth = 65536,
                srcHeight = 65536,
                rawMatte = null,
                matteWidth = 0,
                matteHeight = 0,
                params = params,
            ),
        )
    }

    @Test
    fun `segmentation models helpers and equality contracts`() {
        assertEquals(SegmentationTier.FAST, SegmentationTier.fromStored(null))
        assertEquals(SegmentationTier.BALANCED, SegmentationTier.fromStored("balanced"))
        assertEquals(SegmentationTier.STUDIO, SegmentationTier.fromStored("STUDIO"))
        assertEquals(SegmentationTier.FAST, SegmentationTier.fromStored("unknown"))

        assertEquals("4.5 MB", formatModelSizeMb((4.5 * 1024 * 1024).toLong()))
        assertEquals("42 MB", formatModelSizeMb(42L * 1024 * 1024))

        val specA =
            SegmentationTensorSpec(
                inputName = "in",
                inputShape = listOf(1, 3, 2, 2),
                inputWidth = 2,
                inputHeight = 2,
                inputLayout = "NCHW",
                inputDtype = "float32",
                colorOrder = "RGB",
                rescaleFactor = 1f,
                mean = floatArrayOf(0f, 0f, 0f),
                std = floatArrayOf(1f, 1f, 1f),
                outputName = "out",
                outputShape = listOf(1, 1, 2, 2),
                outputDtype = "float32",
                applySigmoid = false,
                minMaxNormalize = true,
            )
        val specB = specA.copy(mean = floatArrayOf(0f, 0f, 0f), std = floatArrayOf(1f, 1f, 1f))
        val specC = specA.copy(mean = floatArrayOf(0.5f, 0f, 0f))
        assertEquals(specA, specB)
        assertEquals(specA.hashCode(), specB.hashCode())
        assertNotEquals(specA, specC)
    }

    @Test
    fun `computeDownscaledDimensions preserves small images and scales large ones to max side`() {
        assertEquals(320 to 240, OnnxSubjectSegmenter.computeDownscaledDimensions(320, 240, 512))
        assertEquals(512 to 512, OnnxSubjectSegmenter.computeDownscaledDimensions(512, 512, 512))
        assertEquals(512 to 384, OnnxSubjectSegmenter.computeDownscaledDimensions(4000, 3000, 512))
        assertEquals(384 to 512, OnnxSubjectSegmenter.computeDownscaledDimensions(3000, 4000, 512))
        assertEquals(512 to 1, OnnxSubjectSegmenter.computeDownscaledDimensions(10_000, 1, 512))
    }
}
