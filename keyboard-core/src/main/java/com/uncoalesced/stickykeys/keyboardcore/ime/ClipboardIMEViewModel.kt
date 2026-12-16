// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uncoalesced.stickykeys.keyboardcore.clipboard.ClipChipTracker
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.ClipboardDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ClipboardIMEViewModel(
    private val clipboardDao: ClipboardDao,
    private val clipChip: ClipChipTracker = ClipChipTracker(),
) : ViewModel() {
    val clipboardEntries =
        clipboardDao.getAll().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList(),
        )

    fun deleteEntry(id: Long) {
        // The strip's paste chip must not outlive the entry it offers.
        clipboardEntries.value.firstOrNull { it.id == id }?.let { clipChip.forget(it.text) }
        // ClipboardDao methods are blocking; keep them off the main thread.
        viewModelScope.launch(Dispatchers.IO) {
            clipboardDao.deleteById(id)
        }
    }

    fun clearAll() {
        clipChip.forget(null)
        viewModelScope.launch(Dispatchers.IO) {
            clipboardDao.deleteAll()
        }
    }
}
