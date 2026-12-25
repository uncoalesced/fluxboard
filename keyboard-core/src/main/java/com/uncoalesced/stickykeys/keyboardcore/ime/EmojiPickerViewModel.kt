// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.emoji.Emoji
import com.uncoalesced.stickykeys.keyboardcore.emoji.EmojiGroup
import com.uncoalesced.stickykeys.keyboardcore.emoji.EmojiRepository
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import com.uncoalesced.stickykeys.stickercore.domain.repository.StickerRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Backs the unified sticker + emoji picker.
 *
 * The sticker half goes through the same [StickerRepository] every other sticker surface
 * uses. There is deliberately no second query path, no cache of its own and no parallel
 * model -- the picker is another reader of the existing repository, the same way the
 * dedicated sticker panel is.
 */
@HiltViewModel
class EmojiPickerViewModel
    @Inject
    constructor(
        private val stickerRepository: StickerRepository,
        private val emojiRepository: EmojiRepository,
        private val keyboardPreferences: KeyboardPreferences,
    ) : ViewModel() {
        private val _recentEmoji = MutableStateFlow(keyboardPreferences.recentEmoji())

        /** What the user has actually sent, most recent first. Drives the first tab. */
        val recentEmoji: StateFlow<List<String>> = _recentEmoji.asStateFlow()
        private val _emojiGroups = MutableStateFlow<List<EmojiGroup>>(emptyList())
        val emojiGroups: StateFlow<List<EmojiGroup>> = _emojiGroups.asStateFlow()

        /** The tab the user last picked by hand, which the emoji key reopens on. Null until then. */
        private var rememberedTab: Int? = null

        private val _selectedTab = MutableStateFlow(RECENT_TAB)
        val selectedTab: StateFlow<Int> = _selectedTab.asStateFlow()

        /**
         * Stickers for the Stickers tab: favourites first, then everything else
         * newest-first.
         *
         * Chosen over "all stickers, category-filtered". A picker opened mid-message is
         * judged on taps-to-the-thing-you-want, and the two strongest signals for that are
         * the explicit favourite flag and recency -- a sticker made minutes ago is usually
         * the reason the picker was opened at all. Category filtering still exists on the
         * dedicated sticker panel, where browsing rather than sending is the point; putting
         * a second row of category chips in here would cost a row of grid space to solve a
         * problem this surface does not have.
         */
        val stickers: StateFlow<List<Sticker>> =
            stickerRepository
                .getAllStickers()
                .map { all ->
                    all.sortedWith(
                        compareByDescending<Sticker> { it.isFavourite }
                            .thenByDescending { it.createdAt },
                    )
                }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

        init {
            // Parsed and font-probed off the main thread once; the repository caches.
            viewModelScope.launch {
                _emojiGroups.value = emojiRepository.groups()
            }
        }

        private val _searchQuery = MutableStateFlow("")
        val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

        /**
         * Search results as a single synthetic group, or the real groups when the query is
         * blank.
         *
         * Multi-tier ranking across both [Emoji.name] and CLDR [Emoji.keywords]:
         * exact match > starts-with > word-prefix > name substring > keyword substring
         * > multi-word all-token match, with ties broken by recent-emoji frequency.
         */
        val filteredEmojiGroups: StateFlow<List<EmojiGroup>> =
            combine(_emojiGroups, _searchQuery, _recentEmoji) { groups, query, recents ->
                val trimmed = query.trim().lowercase()
                if (trimmed.isEmpty()) {
                    groups
                } else {
                    val tokens = trimmed.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
                    val recentOrder =
                        recents.withIndex().associate { (index, glyph) -> glyph to index }
                    val matches =
                        groups
                            .asSequence()
                            .flatMap { it.emoji.asSequence() }
                            .distinctBy { it.glyph }
                            .mapNotNull { emoji ->
                                val score =
                                    rankEmojiMatch(
                                        emoji = emoji,
                                        trimmed = trimmed,
                                        tokens = tokens,
                                    ) ?: return@mapNotNull null
                                val recency = recentOrder[emoji.glyph] ?: Int.MAX_VALUE
                                Triple(score, recency, emoji)
                            }.sortedWith(
                                compareBy<Triple<Int, Int, Emoji>> { it.first }
                                    .thenBy { it.second },
                            ).map { it.third }
                            .toList()
                    listOf(EmojiGroup(SEARCH_RESULTS_GROUP, matches))
                }
            }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

        fun clearSearch() {
            _searchQuery.value = ""
        }

        private fun rankEmojiMatch(
            emoji: Emoji,
            trimmed: String,
            tokens: List<String>,
        ): Int? {
            val lowerName = emoji.name.lowercase()
            val nameWords = lowerName.split(WORD_SPLIT_REGEX).filter { it.isNotEmpty() }
            return when {
                lowerName == trimmed || emoji.keywords.any { it == trimmed } -> 0
                lowerName.startsWith(trimmed) ||
                    emoji.keywords.any { it.startsWith(trimmed) } -> 1
                nameWords.any { it.startsWith(trimmed) } -> 2
                lowerName.contains(trimmed) -> 3
                emoji.keywords.any { it.contains(trimmed) } -> 4
                tokens.size > 1 &&
                    tokens.all { tok ->
                        lowerName.contains(tok) || emoji.keywords.any { it.contains(tok) }
                    } -> 5
                else -> null
            }
        }

        fun onSearchQueryChanged(query: String) {
            _searchQuery.value = query
        }

        fun selectTab(index: Int) {
            // Picking a category is how a user leaves a search; leaving the query set would
            // show that category's tab as selected while the grid still showed results.
            _searchQuery.value = ""
            _selectedTab.value = index
            rememberedTab = index
        }

        /**
         * Opens the picker where the emoji key should land it: the tab the user last picked,
         * or Recent on a fresh install (issue #30, roadmap 4L.2).
         *
         * It used to open on Recent every time, overriding whatever tab was left selected, which
         * was a documented choice and also the complaint: someone who works in Emoticons or a
         * category had to tap back to it on every open. Only a tab chosen by hand is remembered,
         * so the stickers key, which sets the tab itself, does not change where this one lands.
         * See [tabOnOpen] for the empty-Recent fallback.
         */
        fun openAtDefaultTab() {
            refreshRecents()
            _selectedTab.value = tabOnOpen(rememberedTab, _recentEmoji.value.isEmpty())
        }

        /**
         * Opens the picker on the stickers tab.
         *
         * The counterpart to [openAtDefaultTab], and the reason the two keys are worth telling
         * apart: a user who remapped a key to reach their stickers does not want to land on
         * Recent emoji and press a tab, which is the whole of the saving the remap was for.
         */
        fun openAtStickersTab() {
            refreshRecents()
            _selectedTab.value = STICKERS_TAB_INDEX
        }

        fun onEmojiUsed(glyph: String) {
            keyboardPreferences.recordEmojiUse(glyph)
            _recentEmoji.value = keyboardPreferences.recentEmoji()
        }

        /**
         * Settles any held order and re-reads, which every door into the picker must do.
         *
         * This view model is scoped to the IME service rather than to an input session, so it
         * survives the keyboard being dismissed and shown again with whatever list it last
         * published still in [_recentEmoji]. Without this the grid reopens showing an order
         * that a use had already superseded, and corrects itself on the next tap instead of
         * on open.
         */
        private fun refreshRecents() {
            keyboardPreferences.settleRecentEmoji()
            _recentEmoji.value = keyboardPreferences.recentEmoji()
        }

        companion object {
            /**
             * The tab to open on, given the one the user last picked ([remembered], null if none)
             * and whether Recent is empty.
             *
             * An empty Recent is never opened on, remembered or not: landing a first-time user on
             * an empty grid would make the feature look broken on the one occasion it gets the
             * most scrutiny, so that case falls through to the first real emoji group.
             */
            internal fun tabOnOpen(
                remembered: Int?,
                recentIsEmpty: Boolean,
            ): Int =
                when {
                    remembered == null || (remembered == RECENT_TAB && recentIsEmpty) ->
                        if (recentIsEmpty) FIRST_EMOJI_TAB else RECENT_TAB
                    else -> remembered
                }

            /**
             * Tab 0 is Recent, 1 is Stickers, 2 is Emoticons, and the Unicode groups follow.
             *
             * [FIRST_EMOJI_TAB] is the offset every group lookup subtracts, so it is the one
             * number that has to move when a fixed tab is added ahead of the groups. Nothing
             * indexes the groups by a literal.
             */
            const val RECENT_TAB = 0
            const val STICKERS_TAB_INDEX = 1
            const val EMOTICONS_TAB = 2
            const val FIRST_EMOJI_TAB = 3

            /** Label for the one synthetic group shown while a search is running. */
            const val SEARCH_RESULTS_GROUP = "Search results"

            private val WHITESPACE_REGEX = Regex("\\s+")
            private val WORD_SPLIT_REGEX = Regex("[\\s_-]+")
        }
    }
