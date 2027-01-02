// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uncoalesced.stickykeys.keyboardcore.clipboard.ClipChipTracker
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.ClipboardDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ClipboardIMEViewModel(
    private val clipboardDao: ClipboardDao,
    private val clipChip: ClipChipTracker = ClipChipTracker(),
    private val keyboardPreferences: KeyboardPreferences? = null,
) : ViewModel() {
    val clipboardEntries =
        clipboardDao.getAll().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList(),
        )

    fun pruneExpired(nowMs: Long = System.currentTimeMillis()) {
        val durationMs = keyboardPreferences?.clipboardAutoClear?.value?.durationMs ?: return
        val cutoff = nowMs - durationMs
        viewModelScope.launch(Dispatchers.IO) {
            try {
                clipboardDao.deleteOlderThan(cutoff)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort clipboard pruning.
            }
        }
    }

    fun deleteEntry(id: Long) {
        // The strip's paste chip must not outlive the entry it offers.
        clipboardEntries.value.firstOrNull { it.id == id }?.let { clipChip.forget(it.text) }
        // ClipboardDao methods are blocking; keep them off the main thread.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                clipboardDao.deleteById(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort delete; never crash the IME on transient SQLite errors.
            }
        }
    }

    fun clearAll() {
        clipChip.forget(null)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                clipboardDao.deleteAll()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort clear; never crash the IME on transient SQLite errors.
            }
        }
    }
}
