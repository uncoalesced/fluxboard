// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.data.local.AppPreferences
import com.uncoalesced.stickykeys.stickercore.animation.AnimatedStickerConverter
import com.uncoalesced.stickykeys.stickercore.animation.GifSizeEstimator
import com.uncoalesced.stickykeys.stickercore.domain.model.Category
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import com.uncoalesced.stickykeys.stickercore.domain.repository.StickerRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GifMakerViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var repository: FakeStickerRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        context = ApplicationProvider.getApplicationContext()
        clearAppPreferences()
        repository = FakeStickerRepository()
    }

    @After
    fun tearDown() {
        clearAppPreferences()
        Dispatchers.resetMain()
    }

    private fun clearAppPreferences() {
        context
            .getSharedPreferences("app_preferences", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun createViewModel(
        converter: AnimatedStickerConverter = mockk(relaxed = true),
        appPreferences: AppPreferences = AppPreferences(context),
    ) = GifMakerViewModel(
        repository = repository,
        converter = converter,
        appPreferences = appPreferences,
        ioDispatcher = dispatcher,
    )

    @Test
    fun `defaults match GIF maker specification`() {
        val state = createViewModel().uiState.value
        assertEquals(360, state.selectedSizePx)
        assertEquals(12, state.selectedFps)
        assertTrue(state.loopForever)
        assertEquals(listOf(256, 360, 480), GifMakerViewModel.SIZE_OPTIONS)
        assertEquals(listOf(10, 12, 15), GifMakerViewModel.FPS_OPTIONS)
        assertEquals(300L, GifMakerViewModel.MIN_TRIM_DURATION_MS)
        assertEquals(10_000L, GifMakerViewModel.MAX_TRIM_DURATION_MS)
    }

    @Test
    fun `range clamp enforces max 10 seconds and min 300ms within duration`() {
        val tooLong =
            clampTrimRange(
                currentStartMs = 0L,
                currentEndMs = 10_000L,
                requestedStartMs = 0L,
                requestedEndMs = 18_000L,
                totalDurationMs = 20_000L,
            )
        assertEquals(8_000L to 18_000L, tooLong)

        val tooShort =
            clampTrimRange(
                currentStartMs = 1_000L,
                currentEndMs = 2_000L,
                requestedStartMs = 1_000L,
                requestedEndMs = 1_100L,
                totalDurationMs = 5_000L,
            )
        assertEquals(800L to 1_100L, tooShort)

        val outOfBounds =
            clampTrimRange(
                currentStartMs = 0L,
                currentEndMs = 4_000L,
                requestedStartMs = -500L,
                requestedEndMs = 9_000L,
                totalDurationMs = 6_000L,
            )
        assertEquals(0L to 6_000L, outOfBounds)

        val shortVideo =
            clampTrimRange(
                currentStartMs = 0L,
                currentEndMs = 200L,
                requestedStartMs = 50L,
                requestedEndMs = 150L,
                totalDurationMs = 200L,
            )
        assertEquals(0L to 200L, shortVideo)
    }

    @Test
    fun `updateRange updates state with clamped bounds`() {
        val vm = createViewModel()
        vm.seedLoadedVideoForTest(durationMs = 20_000L, width = 1080, height = 1920)

        vm.updateRange(newStartMs = 2_000L, newEndMs = 15_000L)
        assertEquals(5_000L, vm.uiState.value.startMs)
        assertEquals(15_000L, vm.uiState.value.endMs)
        assertEquals(10_000L, vm.uiState.value.selectedDurationMs)

        vm.updateRange(newStartMs = 5_000L, newEndMs = 5_100L)
        assertEquals(300L, vm.uiState.value.selectedDurationMs)
    }

    @Test
    fun `size fps and loop selection update state and estimates`() {
        val vm = createViewModel()
        vm.seedLoadedVideoForTest(
            durationMs = 5_000L,
            width = 1080,
            height = 1920,
            rotationDegrees = 0,
        )

        vm.selectSize(480)
        vm.selectFps(15)
        vm.setLoopForever(false)
        // Invalid values are ignored
        vm.selectSize(999)
        vm.selectFps(60)

        val state = vm.uiState.value
        assertEquals(480, state.selectedSizePx)
        assertEquals(15, state.selectedFps)
        assertFalse(state.loopForever)

        val expectedDims =
            GifSizeEstimator.computeOutputDimensions(
                srcWidth = 1080,
                srcHeight = 1920,
                rotationDegrees = 0,
                maxSidePx = 480,
            )
        assertEquals(expectedDims, state.outputDimensions)
        assertEquals(
            GifSizeEstimator.estimateBytes(
                width = expectedDims.first,
                height = expectedDims.second,
                fps = 15,
                durationMs = 5_000L,
            ),
            state.estimatedBytes,
        )
        assertEquals(75, state.estimatedFrameCount)
    }

    @Test
    fun `saveGif encodes with image_gif and saves sticker to repository`() =
        runTest(dispatcher) {
            var seenFormat: String? = null
            var seenMaxDim: Int? = null
            var seenFps: Int? = null
            var seenLoop: Boolean? = null
            var seenStartMs: Long? = null
            var seenEndMs: Long? = null

            val converter = mockk<AnimatedStickerConverter>()
            val expectedBytes = "GIF89a".toByteArray()
            coEvery {
                converter.convertVideoToAnimatedSticker(
                    context = any(),
                    videoUri = any<Uri>(),
                    startMs = any(),
                    endMs = any(),
                    targetFormat = any(),
                    maxDimensionPx = any(),
                    fps = any(),
                    loopForever = any(),
                    onProgress = any(),
                )
            } answers {
                seenStartMs = arg<Long>(2)
                seenEndMs = arg<Long>(3)
                seenFormat = arg<String>(4)
                seenMaxDim = arg<Int>(5)
                seenFps = arg<Int>(6)
                seenLoop = arg<Boolean>(7)
                val onProgress = arg<(Float) -> Unit>(8)
                onProgress(0.4f)
                onProgress(1f)
                Result.success(expectedBytes)
            }

            val vm = createViewModel(converter)
            vm.seedLoadedVideoForTest(durationMs = 8_000L, width = 720, height = 720)
            vm.updateRange(1_000L, 4_000L)
            vm.selectSize(256)
            vm.selectFps(10)
            vm.setLoopForever(false)

            vm.saveGif(context, "content://video/42")
            advanceUntilIdle()

            assertEquals("image/gif", seenFormat)
            assertEquals(256, seenMaxDim)
            assertEquals(10, seenFps)
            assertEquals(false, seenLoop)
            assertEquals(1_000L, seenStartMs)
            assertEquals(4_000L, seenEndMs)

            assertTrue(vm.uiState.value.isSaved)
            assertFalse(vm.uiState.value.isEncoding)
            assertNull(vm.uiState.value.encodingError)
            assertEquals(1, repository.saved.size)
            val savedEntry = repository.saved.single()
            assertEquals("image/gif", savedEntry.first.mimeType)
            assertEquals(expectedBytes.toList(), savedEntry.second.toList())
            assertNotEquals(expectedBytes.toList(), savedEntry.third.toList())
            assertTrue(savedEntry.third.isEmpty())
        }

    @Test
    fun `saveGif respects image_webp preference and persists image_webp mimeType`() =
        runTest(dispatcher) {
            val prefs = AppPreferences(context)
            prefs.setDefaultExportFormat(AnimatedStickerConverter.FORMAT_WEBP)

            var seenFormat: String? = null
            val converter = mockk<AnimatedStickerConverter>()
            val expectedBytes = "RIFF\u0000\u0000\u0000\u0000WEBPVP8X".toByteArray()
            coEvery {
                converter.convertVideoToAnimatedSticker(
                    context = any(),
                    videoUri = any<Uri>(),
                    startMs = any(),
                    endMs = any(),
                    targetFormat = any(),
                    maxDimensionPx = any(),
                    fps = any(),
                    loopForever = any(),
                    onProgress = any(),
                )
            } answers {
                seenFormat = arg<String>(4)
                Result.success(expectedBytes)
            }

            val vm = createViewModel(converter = converter, appPreferences = prefs)
            assertEquals(AnimatedStickerConverter.FORMAT_WEBP, vm.uiState.value.targetFormat)
            vm.seedLoadedVideoForTest(durationMs = 4_000L, width = 480, height = 480)

            vm.saveGif(context, "content://video/77")
            advanceUntilIdle()

            assertEquals(AnimatedStickerConverter.FORMAT_WEBP, seenFormat)
            assertTrue(vm.uiState.value.isSaved)
            val savedEntry = repository.saved.single()
            assertEquals(AnimatedStickerConverter.FORMAT_WEBP, savedEntry.first.mimeType)
            assertEquals(expectedBytes.toList(), savedEntry.second.toList())
            assertNotEquals(expectedBytes.toList(), savedEntry.third.toList())
        }

    @Test
    fun `unknown export format preference normalizes to image_gif`() {
        val prefs = AppPreferences(context)
        prefs.setDefaultExportFormat("video/mp4")

        val vm = createViewModel(appPreferences = prefs)
        assertEquals(AnimatedStickerConverter.FORMAT_GIF, vm.uiState.value.targetFormat)
    }

    @Test
    fun `thumbnail fallback encodes static webp from decodable output instead of raw bytes`() =
        runTest(dispatcher) {
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            val pngBytes =
                ByteArrayOutputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.toByteArray()
                }
            bitmap.recycle()

            val converter = mockk<AnimatedStickerConverter>()
            coEvery {
                converter.convertVideoToAnimatedSticker(
                    context = any(),
                    videoUri = any<Uri>(),
                    startMs = any(),
                    endMs = any(),
                    targetFormat = any(),
                    maxDimensionPx = any(),
                    fps = any(),
                    loopForever = any(),
                    onProgress = any(),
                )
            } returns Result.success(pngBytes)

            val vm = createViewModel(converter)
            vm.seedLoadedVideoForTest(durationMs = 2_000L, width = 16, height = 16)

            vm.saveGif(context, "content://video/decodable")
            advanceUntilIdle()

            val savedEntry = repository.saved.single()
            val thumbBytes = savedEntry.third
            assertNotEquals(pngBytes.toList(), thumbBytes.toList())
            assertTrue("Expected non-empty re-encoded thumbnail", thumbBytes.isNotEmpty())
            val decodedThumb = BitmapFactory.decodeByteArray(thumbBytes, 0, thumbBytes.size)
            assertNotNull("Expected decodable thumbnail image", decodedThumb)
            assertEquals(256, decodedThumb!!.width)
            assertEquals(256, decodedThumb.height)
            decodedThumb.recycle()
        }

    @Test
    fun `saveGif failure surfaces error without saving sticker`() =
        runTest(dispatcher) {
            val converter = mockk<AnimatedStickerConverter>()
            coEvery {
                converter.convertVideoToAnimatedSticker(
                    context = any(),
                    videoUri = any<Uri>(),
                    startMs = any(),
                    endMs = any(),
                    targetFormat = any(),
                    maxDimensionPx = any(),
                    fps = any(),
                    loopForever = any(),
                    onProgress = any(),
                )
            } returns Result.failure(IllegalStateException("encoder failed"))

            val vm = createViewModel(converter)
            vm.seedLoadedVideoForTest(durationMs = 4_000L, width = 640, height = 640)

            vm.saveGif(context, "content://video/99")
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isSaved)
            assertFalse(vm.uiState.value.isEncoding)
            assertEquals("encoder failed", vm.uiState.value.encodingError)
            assertTrue(repository.saved.isEmpty())

            vm.clearEncodingError()
            assertNull(vm.uiState.value.encodingError)
        }
}

private class FakeStickerRepository : StickerRepository {
    val saved = mutableListOf<Triple<Sticker, ByteArray, ByteArray>>()

    override fun getAllStickers(): Flow<List<Sticker>> = flowOf(emptyList())

    override fun getStickersByCategory(categoryId: String): Flow<List<Sticker>> =
        flowOf(emptyList())

    override fun getFavouriteStickers(): Flow<List<Sticker>> = flowOf(emptyList())

    override suspend fun getStickerById(id: String): Sticker? = null

    override suspend fun saveSticker(
        sticker: Sticker,
        bytes: ByteArray,
        thumbnailBytes: ByteArray,
    ) {
        saved.add(Triple(sticker, bytes, thumbnailBytes))
    }

    override suspend fun updateStickerData(
        sticker: Sticker,
        bytes: ByteArray,
        thumbnailBytes: ByteArray,
    ) = Unit

    override suspend fun updateStickerMetadata(sticker: Sticker) = Unit

    override suspend fun deleteSticker(id: String) = Unit

    override suspend fun toggleFavourite(id: String) = Unit

    override fun getAllCategories(): Flow<List<Category>> = flowOf(emptyList())

    override suspend fun saveCategory(category: Category) = Unit

    override suspend fun deleteCategory(id: String) = Unit
}
