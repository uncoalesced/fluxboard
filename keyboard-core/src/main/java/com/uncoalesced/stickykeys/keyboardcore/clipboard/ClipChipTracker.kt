// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.clipboard

import com.uncoalesced.stickykeys.keyboardcore.ime.FieldKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The most recent copy, offered as a one-tap paste in the suggestion strip until it goes stale.
 *
 * A singleton because the copy is seen by the clipboard listener, which runs for the life of
 * the service, while the words that age it are seen by the typing view model. Neither owns the
 * other, so both are handed this one instance.
 *
 * The text is the one just written to history, not a fresh read of the system clipboard:
 * Android 13 and later clear that after about an hour, and history is what the user can see
 * and delete.
 */
@Singleton
class ClipChipTracker
    @Inject
    constructor() {
        private val _clip = MutableStateFlow<String?>(null)

        /** The clip the strip may offer, or null once it has been used or has gone stale. */
        val clip: StateFlow<String?> = _clip

        private var capturedAt = 0L
        private var wordsSince = 0

        /** A new copy replaces the old one and starts its own count and clock. */
        @Synchronized
        fun onCaptured(
            text: String,
            nowMs: Long,
        ) {
            capturedAt = nowMs
            wordsSince = 0
            _clip.value = text
        }

        /** A typed word ages the clip; enough of them mean the user has moved on. */
        @Synchronized
        fun onWordFinished() {
            if (_clip.value == null) return
            wordsSince++
            if (wordsSince >= MAX_WORDS) _clip.value = null
        }

        /** Any paste, from the chip or anywhere else, means the offer has been taken up. */
        @Synchronized
        fun onPasted() {
            _clip.value = null
        }

        /**
         * The user deleted [text] from history, or cleared all of it when [text] is null. The
         * strip must not go on offering a copy the user just removed.
         */
        @Synchronized
        fun forget(text: String?) {
            if (text == null || _clip.value == text) {
                _clip.value = null
            }
        }

        /** Drops the clip once it is older than [MAX_AGE_MS]. */
        @Synchronized
        fun expireIfStale(nowMs: Long) {
            if (_clip.value != null && nowMs - capturedAt >= MAX_AGE_MS) _clip.value = null
        }

        /** How long until [expireIfStale] would drop the current clip; never negative. */
        @Synchronized
        fun msUntilStale(nowMs: Long): Long = (capturedAt + MAX_AGE_MS - nowMs).coerceAtLeast(0L)

        companion object {
            /** Words typed after a copy before the chip is withdrawn. */
            const val MAX_WORDS = 12

            /** Age at which the chip is withdrawn whatever was typed: ten minutes. */
            const val MAX_AGE_MS = 10 * 60 * 1000L
        }
    }

/**
 * The clip the strip shows in this field, or null.
 *
 * Hidden while incognito, whether the field or the user asked for it, and in any sensitive
 * field: offering a paste there shows the copied text on screen beside a field whose contents
 * are meant to stay private. A clip the source marked sensitive never reaches [ClipChipTracker]
 * at all, because it is never captured.
 */
fun visibleClip(
    clip: String?,
    incognito: Boolean,
    fieldKind: FieldKind,
): String? = clip.takeUnless { incognito || fieldKind.isSensitive }
