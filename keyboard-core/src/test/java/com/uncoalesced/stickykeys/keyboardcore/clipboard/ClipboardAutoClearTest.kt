// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.clipboard

import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.uncoalesced.stickykeys.keyboardcore.data.local.ClipboardAutoClearDuration
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.ClipboardDao
import com.uncoalesced.stickykeys.keyboardcore.ime.ClipboardIMEViewModel
import com.uncoalesced.stickykeys.keyboardcore.ime.IncognitoState
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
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
class ClipboardAutoClearTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var preferences: KeyboardPreferences

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = spyk(ApplicationProvider.getApplicationContext())
        context
            .getSharedPreferences("keyboard_preferences", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        preferences = KeyboardPreferences(context)
    }

    @After
    fun tearDown() {
        unmockkAll()
        Dispatchers.resetMain()
    }

    @Test
    fun `all nine auto clear options have exact durations and round trip preferences`() {
        val expected =
            listOf(
                ClipboardAutoClearDuration.THIRTY_MINUTES to 30L * 60_000L,
                ClipboardAutoClearDuration.ONE_HOUR to 1L * 3_600_000L,
                ClipboardAutoClearDuration.THREE_HOURS to 3L * 3_600_000L,
                ClipboardAutoClearDuration.SIX_HOURS to 6L * 3_600_000L,
                ClipboardAutoClearDuration.TWELVE_HOURS to 12L * 3_600_000L,
                ClipboardAutoClearDuration.ONE_DAY to 24L * 3_600_000L,
                ClipboardAutoClearDuration.THREE_DAYS to 3L * 24L * 3_600_000L,
                ClipboardAutoClearDuration.SIX_DAYS to 6L * 24L * 3_600_000L,
                ClipboardAutoClearDuration.NEVER to null,
            )
        assertEquals(9, ClipboardAutoClearDuration.entries.size)
        assertEquals(ClipboardAutoClearDuration.NEVER, preferences.clipboardAutoClear.value)
        assertNull(ClipboardAutoClearDuration.NEVER.durationMs)
        expected.forEach { (option, durationMs) ->
            assertEquals(durationMs, option.durationMs)
            preferences.setClipboardAutoClear(option)
            assertEquals(option, preferences.clipboardAutoClear.value)
            assertEquals(option, KeyboardPreferences(context).clipboardAutoClear.value)
        }
    }

    @Test
    fun `manager pruneExpired deletes entries older than retention and skips never`() {
        val clipboardManager = mockk<ClipboardManager>(relaxed = true)
        every { context.getSystemService(Context.CLIPBOARD_SERVICE) } returns clipboardManager
        val dao = mockk<ClipboardDao>(relaxed = true)
        val manager =
            ClipboardHistoryManager(
                context = context,
                clipboardDao = dao,
                incognitoState = IncognitoState(),
                keyboardPreferences = preferences,
            )

        val now = 10_000_000_000L
        preferences.setClipboardAutoClear(ClipboardAutoClearDuration.NEVER)
        manager.pruneExpired(now)
        Thread.sleep(80)
        verify(exactly = 0) { dao.deleteOlderThan(any()) }

        preferences.setClipboardAutoClear(ClipboardAutoClearDuration.THREE_HOURS)
        manager.pruneExpired(now)
        Thread.sleep(100)
        verify(exactly = 1) { dao.deleteOlderThan(now - 3L * 3_600_000L) }
    }

    @Test
    fun `clipboard ime view model pruneExpired deletes rows using configured cutoff`() =
        runTest(testDispatcher) {
            val dao = mockk<ClipboardDao>(relaxed = true)
            every { dao.getAll() } returns emptyFlow()
            preferences.setClipboardAutoClear(ClipboardAutoClearDuration.SIX_DAYS)
            val vm =
                ClipboardIMEViewModel(
                    clipboardDao = dao,
                    clipChip = ClipChipTracker(),
                    keyboardPreferences = preferences,
                )

            val now = 50_000_000_000L
            vm.pruneExpired(now)
            advanceUntilIdle()
            verify(exactly = 1) { dao.deleteOlderThan(now - 6L * 24L * 3_600_000L) }
        }
}
