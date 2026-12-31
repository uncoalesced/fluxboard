// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.ClipboardDao
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PredictionEngine
import com.uncoalesced.stickykeys.keyboardcore.haptics.HapticsManager
import com.uncoalesced.stickykeys.keyboardcore.ime.FieldKind
import com.uncoalesced.stickykeys.keyboardcore.ime.IncognitoState
import com.uncoalesced.stickykeys.keyboardcore.ime.TypingViewModel
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.spyk
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ClipChipTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
    }

    @Test
    fun `chip expires on the 12th typed word`() {
        val tracker = ClipChipTracker()
        tracker.onCaptured("sample text", nowMs = 1_000L)

        repeat(ClipChipTracker.MAX_WORDS - 1) {
            tracker.onWordFinished()
            assertEquals("sample text", tracker.clip.value)
        }

        tracker.onWordFinished()
        assertNull(tracker.clip.value)
    }

    @Test
    fun `chip expires after 10 minutes`() {
        val tracker = ClipChipTracker()
        val capturedAt = 5_000L
        tracker.onCaptured("sample text", nowMs = capturedAt)

        tracker.expireIfStale(capturedAt + ClipChipTracker.MAX_AGE_MS - 1L)
        assertEquals("sample text", tracker.clip.value)

        tracker.expireIfStale(capturedAt + ClipChipTracker.MAX_AGE_MS)
        assertNull(tracker.clip.value)
    }

    @Test
    fun `new copy resets word count and clock`() {
        val tracker = ClipChipTracker()
        tracker.onCaptured("first", nowMs = 1_000L)
        repeat(10) { tracker.onWordFinished() }

        tracker.onCaptured("second", nowMs = 500_000L)
        repeat(10) { tracker.onWordFinished() }
        assertEquals("second", tracker.clip.value)

        tracker.expireIfStale(500_000L + ClipChipTracker.MAX_AGE_MS - 1L)
        assertEquals("second", tracker.clip.value)
    }

    @Test
    fun `paste and history removal withdraw the chip`() {
        val tracker = ClipChipTracker()
        tracker.onCaptured("keep", nowMs = 1_000L)
        tracker.forget("other")
        assertEquals("keep", tracker.clip.value)

        tracker.forget("keep")
        assertNull(tracker.clip.value)

        tracker.onCaptured("again", nowMs = 2_000L)
        tracker.onPasted()
        assertNull(tracker.clip.value)

        tracker.onCaptured("all", nowMs = 3_000L)
        tracker.forget(null)
        assertNull(tracker.clip.value)
    }

    @Test
    fun `visibleClip hides chip in sensitive fields and incognito`() {
        assertEquals("hello", visibleClip("hello", incognito = false, fieldKind = FieldKind.NORMAL))
        assertNull(visibleClip("hello", incognito = true, fieldKind = FieldKind.NORMAL))
        assertNull(visibleClip("hello", incognito = false, fieldKind = FieldKind.PASSWORD))
        assertNull(visibleClip("hello", incognito = false, fieldKind = FieldKind.PIN))
        assertNull(visibleClip("hello", incognito = false, fieldKind = FieldKind.PRIVATE))
    }

    @Test
    fun `sensitive clip is never offered to ClipChipTracker`() {
        val context = spyk(ApplicationProvider.getApplicationContext<Context>())
        val clipboardManager = mockk<ClipboardManager>(relaxed = true)
        val clipboardDao = mockk<ClipboardDao>(relaxed = true)
        val tracker = ClipChipTracker()
        every { context.getSystemService(Context.CLIPBOARD_SERVICE) } returns clipboardManager
        val manager =
            ClipboardHistoryManager(
                context,
                clipboardDao,
                IncognitoState(),
                KeyboardPreferences(context),
                tracker,
            )

        val clipData = mockk<ClipData>(relaxed = true)
        val description = mockk<ClipDescription>(relaxed = true)
        val item = mockk<ClipData.Item>(relaxed = true)
        val extras =
            PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        every { description.extras } returns extras
        every { clipboardManager.hasPrimaryClip() } returns true
        every { clipboardManager.primaryClip } returns clipData
        every { clipboardManager.primaryClipDescription } returns description
        every { clipData.itemCount } returns 1
        every { clipData.getItemAt(0) } returns item
        every { item.text } returns "s3cr3t"

        manager.startListening()
        val slot = slot<ClipboardManager.OnPrimaryClipChangedListener>()
        verify { clipboardManager.addPrimaryClipChangedListener(capture(slot)) }
        slot.captured.onPrimaryClipChanged()

        assertNull(tracker.clip.value)
    }

    @Test
    fun `typing 12 accepted words expires chip and pasting never learns clip`() =
        runTest(dispatcher) {
            val engine = mockk<PredictionEngine>(relaxed = true)
            val prefs = mockk<KeyboardPreferences>(relaxed = true)
            every { prefs.autoCapitalizeEnabled } returns MutableStateFlow(true)
            every { prefs.autoCorrectEnabled } returns MutableStateFlow(true)
            every { prefs.privateModeEnabled } returns MutableStateFlow(false)
            val tracker = ClipChipTracker()
            val vm =
                TypingViewModel(
                    engine,
                    prefs,
                    mockk<ThemeManager>(relaxed = true),
                    mockk<LayoutManager>(relaxed = true),
                    mockk<HapticsManager>(relaxed = true),
                    IncognitoState(),
                    mockk(relaxed = true),
                    mockk(relaxed = true),
                    tracker,
                )

            tracker.onCaptured("copied phrase", nowMs = 1_000L)
            vm.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.NORMAL)
            vm.onKeyPressed("h")
            vm.onKeyPressed("e")
            vm.onClipPasted()
            vm.onEditorContextChanged("hecopied phrase")
            advanceUntilIdle()

            assertNull(tracker.clip.value)
            coVerify(exactly = 0) { engine.learnWord(match { it.contains("copied") }) }

            tracker.onCaptured("twelve words", nowMs = 2_000L)
            repeat(11) { i ->
                vm.onWordAccepted("word$i")
                assertEquals("twelve words", vm.clipChip.value)
            }
            vm.onWordAccepted("word11")
            assertNull(vm.clipChip.value)
        }
}
