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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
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
class EmojiPickerViewModel internal constructor(
    private val stickerRepository: StickerRepository,
    private val emojiRepository: EmojiRepository,
    private val keyboardPreferences: KeyboardPreferences,
    private val incognitoState: IncognitoState? = null,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    @Inject
    constructor(
        stickerRepository: StickerRepository,
        emojiRepository: EmojiRepository,
        keyboardPreferences: KeyboardPreferences,
        incognitoState: IncognitoState?,
    ) : this(
        stickerRepository = stickerRepository,
        emojiRepository = emojiRepository,
        keyboardPreferences = keyboardPreferences,
        incognitoState = incognitoState,
        computeDispatcher = Dispatchers.Default,
    )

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
        // Mirror inline suggestion taps into Recent immediately without requiring reopen.
        viewModelScope.launch {
            keyboardPreferences.recentEmojiFlow.collect { latest ->
                _recentEmoji.value = latest
            }
        }
    }

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    /**
     * Search results as a single synthetic group, or the real groups when the query is
     * blank.
     *
     * 9-tier ranking across both [Emoji.name] and CLDR [Emoji.keywords], with canonical
     * aliases for numeric queries (`"100"`, `"18"`, `"1234"`, `"0"`..`"10"`), trailing
     * punctuation fallback (`"100%"`, `"18+"`), and ties broken by recency then sub-rank.
     */
    private data class IndexedEmoji(
        val emoji: Emoji,
        val lowerName: String,
        val nameWords: List<String>,
    )

    private var cachedGroupsRef: List<EmojiGroup>? = null
    private var cachedIndexedEmojis: List<IndexedEmoji> = emptyList()

    private fun indexedEmojisFor(groups: List<EmojiGroup>): List<IndexedEmoji> {
        if (cachedGroupsRef === groups) return cachedIndexedEmojis
        val seen = HashSet<String>(2048)
        val built = ArrayList<IndexedEmoji>(2048)
        for (group in groups) {
            for (emoji in group.emoji) {
                if (!seen.add(emoji.glyph)) continue
                val lower = emoji.name.lowercase()
                val words = lower.split(WORD_SPLIT_REGEX).filter { it.isNotEmpty() }
                built.add(IndexedEmoji(emoji, lower, words))
            }
        }
        cachedGroupsRef = groups
        cachedIndexedEmojis = built
        return built
    }

    val filteredEmojiGroups: StateFlow<List<EmojiGroup>> =
        combine(_emojiGroups, _searchQuery, _recentEmoji) { groups, query, recents ->
            val trimmed = query.trim().lowercase()
            if (trimmed.isEmpty()) {
                groups
            } else {
                val norm = trimmed.trimEnd('%', '+', '!', '?').ifEmpty { trimmed }
                val tokens = norm.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
                val recentOrder =
                    recents.withIndex().associate { (index, glyph) -> glyph to index }
                val indexed = indexedEmojisFor(groups)
                val matches =
                    indexed
                        .asSequence()
                        .mapNotNull { entry ->
                            val ranked =
                                rankEmojiMatch(
                                    entry = entry,
                                    trimmed = trimmed,
                                    norm = norm,
                                    tokens = tokens,
                                ) ?: return@mapNotNull null
                            val recency = recentOrder[entry.emoji.glyph] ?: Int.MAX_VALUE
                            RankedResult(ranked.first, recency, ranked.second, entry.emoji)
                        }.sortedWith(
                            compareBy<RankedResult> { it.score }
                                .thenBy { it.recency }
                                .thenBy { it.subRank },
                        ).map { it.emoji }
                        .toList()
                listOf(EmojiGroup(SEARCH_RESULTS_GROUP, matches))
            }
        }.flowOn(computeDispatcher)
            .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    fun clearSearch() {
        _searchQuery.value = ""
    }

    private data class RankedResult(
        val score: Int,
        val recency: Int,
        val subRank: Int,
        val emoji: Emoji,
    )

    private fun rankEmojiMatch(
        entry: IndexedEmoji,
        trimmed: String,
        norm: String,
        tokens: List<String>,
    ): Pair<Int, Int>? {
        val emoji = entry.emoji
        val lowerName = entry.lowerName
        val nameWords = entry.nameWords
        val exactKwIdx =
            emoji.keywords.indexOfFirst { it == trimmed || it == norm }
        return when {
            lowerName == trimmed || CANONICAL_ALIASES[norm] == lowerName -> 0 to 0
            lowerName == norm -> 1 to 0
            norm.length >= 2 && nameWords.size <= 2 && norm in nameWords -> 1 to 1
            emoji.keywords.firstOrNull() == norm && nameWords.size <= 2 -> 1 to 2
            exactKwIdx >= 0 -> 2 to exactKwIdx
            lowerName.startsWith(norm) -> 3 to lowerName.length
            nameWords.any { it.startsWith(norm) } -> 4 to lowerName.length
            emoji.keywords.any { it.startsWith(norm) } -> 5 to 0
            lowerName.contains(norm) -> 6 to lowerName.length
            emoji.keywords.any { it.contains(norm) } -> 7 to 0
            tokens.size > 1 &&
                tokens.all { tok ->
                    lowerName.contains(tok) || emoji.keywords.any { it.contains(tok) }
                } -> 8 to 0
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
        if (incognitoState?.active?.value == true) return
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
        private val WORD_SPLIT_REGEX = Regex("[\\s_:/-]+")

        private val CANONICAL_ALIASES: Map<String, String> =
            mapOf(
                "100" to "hundred points",
                "18" to "no one under eighteen",
                "1234" to "input numbers",
                "0" to "keycap: 0",
                "1" to "keycap: 1",
                "2" to "keycap: 2",
                "3" to "keycap: 3",
                "4" to "keycap: 4",
                "5" to "keycap: 5",
                "6" to "keycap: 6",
                "7" to "keycap: 7",
                "8" to "keycap: 8",
                "9" to "keycap: 9",
                "10" to "keycap: 10",
                "heart" to "red heart",
            )
    }
}
