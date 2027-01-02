// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.clipboard

import android.content.ClipboardManager
import android.content.Context
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.ClipboardDao
import com.uncoalesced.stickykeys.keyboardcore.data.local.entity.ClipboardEntryEntity
import com.uncoalesced.stickykeys.keyboardcore.ime.IncognitoState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ClipboardHistoryManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val clipboardDao: ClipboardDao,
        private val incognitoState: IncognitoState,
        private val keyboardPreferences: KeyboardPreferences,
        private val clipChip: ClipChipTracker = ClipChipTracker(),
    ) {
        private val clipboardManager: ClipboardManager =
            context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private val _hasClipboardContent = MutableStateFlow(false)

        /** Whether the system clipboard currently holds non-empty pasteable content. */
        val hasClipboardContent: StateFlow<Boolean> = _hasClipboardContent.asStateFlow()

        fun refreshHasClipboardContent(): Boolean {
            val has =
                runCatching {
                    clipboardManager.hasPrimaryClip() &&
                        (clipboardManager.primaryClipDescription?.mimeTypeCount ?: 0) > 0
                }.getOrDefault(false)
            _hasClipboardContent.value = has
            return has
        }

        private val clipChangedListener =
            ClipboardManager.OnPrimaryClipChangedListener {
                refreshHasClipboardContent()
                handleClipboardChange()
            }

        /**
         * The last clip written to history, and when -- so one copy is not stored twice.
         *
         * `OnPrimaryClipChangedListener` is not once-per-copy. The platform fires it again when
         * the clip's description settles, and several OEM builds fire it twice outright --
         * measured here as two identical rows 253ms apart on one copy and 21ms apart on the
         * next, from a single Select-all-then-Copy. Nothing was wrong with the write path; it
         * was called twice and had no reason to refuse the second.
         *
         * Held in memory rather than checked against the database, because the two callbacks
         * arrive faster than a round-trip: both would read "not present" before either wrote.
         * The listener is delivered on the thread that registered it -- the IME's main thread,
         * from `onCreate` -- so this compare-and-set is already serialized and needs no lock.
         *
         * **The timestamp is load-bearing, and leaving it out was a real bug.** Suppressing on
         * text alone also swallowed a *deliberate* re-copy: copying the same passage again a
         * few seconds later vanished, with the entry left sitting at its original position in
         * the history. That is worse than the duplicate it was fixing, because the user watches
         * a copy silently not happen. The window below only has to cover a redelivery of one
         * copy, which is milliseconds; a person cannot invoke copy twice inside it.
         */
        private var lastCapturedText: String? = null
        private var lastCapturedAt = 0L
        private var lastPruneAttemptAt = 0L

        fun startListening() {
            refreshHasClipboardContent()
            clipboardManager.addPrimaryClipChangedListener(clipChangedListener)
            pruneExpired()
        }

        fun pruneExpired(now: Long = System.currentTimeMillis()) {
            val durationMs = keyboardPreferences.clipboardAutoClear.value.durationMs ?: return
            val cutoff = now - durationMs
            scope.launch {
                try {
                    clipboardDao.deleteOlderThan(cutoff)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Best-effort clipboard pruning; never crash the IME on DB errors.
                }
            }
        }

        fun pruneExpiredIfDue(now: Long = System.currentTimeMillis()) {
            if (lastPruneAttemptAt != 0L && now - lastPruneAttemptAt < PRUNE_THROTTLE_MS) {
                return
            }
            lastPruneAttemptAt = now
            pruneExpired(now)
        }

        fun stopListening() {
            clipboardManager.removePrimaryClipChangedListener(clipChangedListener)
            // Dropped with the listener. Keeping it would mean that after the keyboard is
            // dismissed and shown again, re-copying the same text is silently ignored -- the
            // guard exists to absorb a duplicate callback, not to deduplicate across sessions.
            lastCapturedText = null
            lastCapturedAt = 0L
        }

        private companion object {
            /**
             * How long one copy may keep arriving for.
             *
             * Sized against what was measured on device -- redeliveries 21ms and 253ms after
             * the original -- with room to spare, and kept far below the time it physically
             * takes a person to invoke copy a second time. Widening this starts eating real
             * copies; that is the failure it already caused once when it was effectively
             * infinite.
             */
            const val REDELIVERY_WINDOW_MS = 1_000L
            const val PRUNE_THROTTLE_MS = 60_000L
            const val MAX_CLIP_CHARS = 100_000
            const val MAX_HISTORY_ENTRIES = 100
        }

        private fun handleClipboardChange() {
            runCatching {
                if (!clipboardManager.hasPrimaryClip()) return@runCatching
                val clipData = clipboardManager.primaryClip ?: return@runCatching
                val description = clipboardManager.primaryClipDescription ?: return@runCatching

                // Phase 38: additional layer on top of (never instead of) the
                // EXTRA_IS_SENSITIVE check below. While the keyboard is shown on a field
                // that asked not to be learned from, copies are not persisted either.
                // Same shared session state that gates prediction learning and drives
                // the on-keyboard indicator, so there is no second flag to keep in sync.
                if (incognitoState.active.value) return@runCatching

                // Never persist a copy the source marked sensitive (password managers set this).
                // The literal is ClipDescription.EXTRA_IS_SENSITIVE: the constant is API 33, but
                // apps set the same key on older versions too, so one check covers both.
                if (description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) {
                    return@runCatching
                }

                if (clipData.itemCount > 0) {
                    val item = clipData.getItemAt(0)
                    val rawText = item.text?.toString()
                    if (!rawText.isNullOrBlank()) {
                        captureClipText(rawText)
                    }
                }
            }
        }

        internal fun captureClipText(
            rawText: String,
            now: Long = System.currentTimeMillis(),
        ) {
            val bounded =
                if (rawText.length > MAX_CLIP_CHARS) {
                    rawText.substring(0, MAX_CLIP_CHARS)
                } else {
                    rawText
                }
            // Checked and claimed synchronously, before the write is dispatched: the
            // duplicate callback arrives long before an IO coroutine could finish.
            if (bounded == lastCapturedText &&
                now - lastCapturedAt < REDELIVERY_WINDOW_MS
            ) {
                return
            }
            lastCapturedText = bounded
            lastCapturedAt = now
            // After every gate above: a clip that is not stored is never offered.
            clipChip.onCaptured(bounded, now)
            scope.launch {
                val entry =
                    ClipboardEntryEntity(
                        text = bounded,
                        timestamp = now,
                    )
                try {
                    clipboardDao.insert(entry)
                    clipboardDao.pruneOldest(MAX_HISTORY_ENTRIES)
                    val durationMs = keyboardPreferences.clipboardAutoClear.value.durationMs
                    if (durationMs != null) {
                        clipboardDao.deleteOlderThan(now - durationMs)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Best-effort clipboard persistence; never crash the IME on DB errors.
                }
            }
        }
    }
