// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import com.uncoalesced.stickykeys.stickercore.domain.repository.StickerRepository
import com.uncoalesced.stickykeys.stickercore.editor.CropAspectPreset
import com.uncoalesced.stickykeys.stickercore.editor.CropShapeMask
import com.uncoalesced.stickykeys.stickercore.editor.FilterAdjustments
import com.uncoalesced.stickykeys.stickercore.editor.NormalizedCropRect
import com.uncoalesced.stickykeys.stickercore.editor.OutlineShadowConfig
import com.uncoalesced.stickykeys.stickercore.editor.StickerFilterPreset
import com.uncoalesced.stickykeys.stickercore.editor.StickerTextOverlay
import com.uncoalesced.stickykeys.stickercore.segmentation.OnnxSubjectSegmenter
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationDownloadBridge
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelStore
import com.uncoalesced.stickykeys.ui.components.decodeBitmap
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StickerStudioViewModelTest {
    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var context: Context
    private lateinit var repository: StickerRepository
    private lateinit var store: SegmentationModelStore
    private lateinit var segmenter: OnnxSubjectSegmenter
    private lateinit var downloadBridge: SegmentationDownloadBridge

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        repository = mockk(relaxed = true)
        store = mockk(relaxed = true)
        segmenter = mockk(relaxed = true)
        downloadBridge = mockk(relaxed = true)
        every { segmenter.loadManifest() } throws
            IllegalStateException("skip manifest in unit test")
        mockkStatic(BITMAP_LOADING)
    }

    @After
    fun tearDown() {
        unmockkStatic(BITMAP_LOADING)
        Dispatchers.resetMain()
    }

    private fun createViewModel(): StickerStudioViewModel =
        StickerStudioViewModel(
            context = context,
            repository = repository,
            store = store,
            segmenter = segmenter,
            downloadBridge = downloadBridge,
            ioDispatcher = testDispatcher,
        )

    private fun createQuadrantBitmap(
        width: Int = 8,
        height: Int = 4,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val color =
                    when {
                        x < width / 2 && y < height / 2 -> Color.RED
                        x >= width / 2 && y < height / 2 -> Color.GREEN
                        x < width / 2 && y >= height / 2 -> Color.BLUE
                        else -> Color.YELLOW
                    }
                bmp.setPixel(x, y, color)
            }
        }
        return bmp
    }

    @Test
    fun `applyCrop fits aspect against transformed dimensions and matches rotate plus flip`() {
        every { any<Context>().decodeBitmap("file:///quad.png", any()) } returns
            createQuadrantBitmap(8, 4)
        val vm = createViewModel()
        vm.loadFromUri("file:///quad.png")

        vm.applyCrop(
            rect = NormalizedCropRect.FULL,
            aspectPreset = CropAspectPreset.RATIO_4_3,
            shapeMask = CropShapeMask.RECT,
            rotationDegrees = 90,
            flipHorizontal = true,
            flipVertical = false,
        )

        val cropped = vm.workingBitmap.value
        assertNotNull(cropped)
        assertEquals(4, cropped!!.width)
        assertEquals(3, cropped.height)

        vm.undo()
        vm.applyCrop(
            rect = NormalizedCropRect.FULL,
            aspectPreset = CropAspectPreset.FREEFORM,
            shapeMask = CropShapeMask.RECT,
            rotationDegrees = 90,
            flipHorizontal = true,
            flipVertical = false,
        )

        val fullTransformed = vm.workingBitmap.value!!
        assertEquals(4, fullTransformed.width)
        assertEquals(8, fullTransformed.height)
        assertEquals(Color.RED, fullTransformed.getPixel(0, 0))
        assertEquals(Color.BLUE, fullTransformed.getPixel(fullTransformed.width - 1, 0))
        assertEquals(Color.GREEN, fullTransformed.getPixel(0, fullTransformed.height - 1))
        assertEquals(
            Color.YELLOW,
            fullTransformed.getPixel(fullTransformed.width - 1, fullTransformed.height - 1),
        )
    }

    @Test
    fun `applyBrushStrokes erases and restores pixels from original`() {
        val solid = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        solid.eraseColor(Color.RED)
        every { any<Context>().decodeBitmap("file:///solid.png", any()) } returns solid
        val vm = createViewModel()
        vm.loadFromUri("file:///solid.png")

        var committed = false
        vm.applyBrushStrokes(
            listOf(
                StudioBrushStroke(
                    points = listOf(0f to 10f, 20f to 10f),
                    widthPx = 8f,
                    isRestore = false,
                    softness = 0f,
                ),
            ),
        ) {
            committed = true
        }
        assertTrue(committed)
        val erased = vm.workingBitmap.value!!
        assertEquals(0, Color.alpha(erased.getPixel(10, 10)))
        assertEquals(Color.RED, erased.getPixel(0, 0))

        vm.applyBrushStrokes(
            listOf(
                StudioBrushStroke(
                    points = listOf(0f to 10f, 20f to 10f),
                    widthPx = 8f,
                    isRestore = true,
                    softness = 0f,
                ),
            ),
        )
        val restored = vm.workingBitmap.value!!
        assertEquals(255, Color.alpha(restored.getPixel(10, 10)))
        assertEquals(Color.RED, restored.getPixel(10, 10))
    }

    @Test
    fun `undo and redo traverse history and new edits drop stale redo branch`() {
        every { any<Context>().decodeBitmap("file:///hist.png", any()) } returns
            createQuadrantBitmap(16, 8)
        val vm = createViewModel()
        vm.loadFromUri("file:///hist.png")

        assertFalse(vm.canUndo.value)
        assertFalse(vm.canRedo.value)

        vm.applyCrop(
            rect = NormalizedCropRect.FULL,
            aspectPreset = CropAspectPreset.FREEFORM,
            shapeMask = CropShapeMask.RECT,
            rotationDegrees = 90,
            flipHorizontal = false,
            flipVertical = false,
        )
        assertEquals(8 to 16, vm.workingBitmap.value!!.let { it.width to it.height })
        assertTrue(vm.canUndo.value)
        assertFalse(vm.canRedo.value)

        vm.applyCrop(
            rect = NormalizedCropRect(0f, 0f, 0.5f, 0.5f),
            aspectPreset = CropAspectPreset.FREEFORM,
            shapeMask = CropShapeMask.RECT,
            rotationDegrees = 0,
            flipHorizontal = false,
            flipVertical = false,
        )
        assertEquals(4 to 8, vm.workingBitmap.value!!.let { it.width to it.height })

        vm.undo()
        assertEquals(8 to 16, vm.workingBitmap.value!!.let { it.width to it.height })
        assertTrue(vm.canUndo.value)
        assertTrue(vm.canRedo.value)

        vm.undo()
        assertEquals(16 to 8, vm.workingBitmap.value!!.let { it.width to it.height })
        assertFalse(vm.canUndo.value)
        assertTrue(vm.canRedo.value)

        vm.redo()
        assertEquals(8 to 16, vm.workingBitmap.value!!.let { it.width to it.height })
        assertTrue(vm.canUndo.value)
        assertTrue(vm.canRedo.value)

        vm.applyFilter(FilterAdjustments(preset = StickerFilterPreset.WARM, brightness = 0.2f))
        assertFalse(vm.canRedo.value)
    }

    @Test
    fun `concurrent saveSticker blocks mutating actions and protects snapshot from undo recycle`() {
        every { any<Context>().decodeBitmap("file:///save.png", any()) } returns
            createQuadrantBitmap(16, 16)
        val vm = createViewModel()
        vm.loadFromUri("file:///save.png")

        vm.applyCrop(
            rect = NormalizedCropRect(0f, 0f, 0.5f, 1f),
            aspectPreset = CropAspectPreset.FREEFORM,
            shapeMask = CropShapeMask.RECT,
            rotationDegrees = 0,
            flipHorizontal = false,
            flipVertical = false,
        )
        val preSaveBitmap = vm.workingBitmap.value!!
        assertEquals(8, preSaveBitmap.width)

        val saveGate = CompletableDeferred<Unit>()
        coEvery { repository.saveSticker(any(), any(), any()) } coAnswers {
            saveGate.await()
            mockk<Sticker>(relaxed = true)
        }

        var completed = false
        var failedMsg: String? = null
        vm.saveSticker(
            overwrite = false,
            onComplete = { completed = true },
            onFailure = { failedMsg = it },
        )

        assertTrue(vm.isSaving.value)

        // Mutating operations during active save must be ignored.
        vm.undo()
        vm.redo()
        vm.applyCrop(
            rect = NormalizedCropRect.FULL,
            aspectPreset = CropAspectPreset.FREEFORM,
            shapeMask = CropShapeMask.RECT,
            rotationDegrees = 90,
            flipHorizontal = false,
            flipVertical = false,
        )
        vm.applyBrushStrokes(listOf(StudioBrushStroke(listOf(1f to 1f), 8f, false, 0f)))
        vm.applyOutlineShadow(OutlineShadowConfig(outlineRadiusPx = 6))
        vm.applyText(StickerTextOverlay(text = "Hi"))
        vm.applyFilter(FilterAdjustments(brightness = 0.2f))
        vm.revertToOriginal()

        assertEquals(8, vm.workingBitmap.value!!.width)
        assertTrue(vm.canUndo.value)
        assertFalse(completed)

        saveGate.complete(Unit)

        assertFalse(vm.isSaving.value)
        assertTrue(completed)
        assertEquals(null, failedMsg)
        assertFalse(vm.workingBitmap.value!!.isRecycled)

        // Undo works cleanly after save completes.
        vm.undo()
        assertEquals(16, vm.workingBitmap.value!!.width)
        coVerify(exactly = 1) { repository.saveSticker(any(), any(), any()) }
    }

    @Test
    fun `saveSticker resets isSaving before invoking onFailure when repository throws`() {
        every { any<Context>().decodeBitmap("file:///fail.png", any()) } returns
            createQuadrantBitmap(12, 12)
        val vm = createViewModel()
        vm.loadFromUri("file:///fail.png")

        coEvery { repository.saveSticker(any(), any(), any()) } throws
            IllegalStateException("disk full")

        var observedSavingDuringCallback = true
        var failureMessage: String? = null
        vm.saveSticker(
            overwrite = false,
            onComplete = {},
            onFailure = { msg ->
                observedSavingDuringCallback = vm.isSaving.value
                failureMessage = msg
            },
        )

        assertFalse(observedSavingDuringCallback)
        assertFalse(vm.isSaving.value)
        assertEquals("disk full", failureMessage)
        assertFalse(vm.workingBitmap.value!!.isRecycled)
    }

    private companion object {
        const val BITMAP_LOADING = "com.uncoalesced.stickykeys.ui.components.BitmapLoadingKt"
    }
}
