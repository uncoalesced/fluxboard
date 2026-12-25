// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import android.content.Context
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.PersonalDictionaryDao
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.PriorityQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** Personal usage carries high weight relative to the base dictionary. */
private const val PERSONAL_WEIGHT = 5f
private const val BASE_WEIGHT = 1f
private const val MAX_SUGGESTIONS = 3

/** Score a learned word starts from as a correction target; see personalCorrectionTargets. */
private const val PERSONAL_TARGET_BASE = 128f

/** The top of the base dictionary's frequency scale. */
private const val MAX_FREQUENCY = 255f

/**
 * What a learned word used [count] times is worth on the base dictionary's 1-255 scale.
 *
 * One rule everywhere. The strip used to score a learned word at `count * 5` while
 * autocorrect scored the same word at `128 + count * 5`, so autocorrect would correct *to* a
 * word the strip never offered.
 */
private fun personalScore(count: Int): Float =
    (PERSONAL_TARGET_BASE + count * PERSONAL_WEIGHT).coerceAtMost(MAX_FREQUENCY)

/**
 * Most personal words scored per correction. Each costs one small edit-distance table, and
 * past this many the commonest words already decide the outcome.
 */
private const val MAX_PERSONAL_TARGETS = 500

/**
 * Trie nodes a single prefix completion walk may visit.
 *
 * A bound on work, not on answers. The walk used to stop after a fixed number of *terminals*,
 * which during a breadth-first search means stopping near the top of the subtree -- so the
 * candidate pool was chosen by word length instead of by frequency.
 *
 * Set above the largest single-letter subtree in the shipped dictionary ("s", 15,716 nodes),
 * so every prefix a user actually types is walked in full, and a dictionary that grows later
 * degrades to breadth-first order rather than to unbounded work.
 */
private const val MAX_SUGGESTION_NODES = 20_000

/** Longest completion worth offering; past this the strip cannot show it anyway. */
private const val MAX_SUGGESTION_WORD = 24

/** Max trie nodes inspected per candidate character during continuation scoring. */
private const val MAX_CONTINUATION_PROBE_NODES = 16

data class Suggestion(
    val word: String,
    val score: Float,
)

@Singleton
class PredictionEngine
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val personalDao: PersonalDictionaryDao,
        private val languageModel: LanguageModel,
        val personalLearningEngine: PersonalLearningEngine,
    ) {
        constructor(
            context: Context,
            personalDao: PersonalDictionaryDao,
            languageModel: LanguageModel,
        ) : this(
            context = context,
            personalDao = personalDao,
            languageModel = languageModel,
            personalLearningEngine = PersonalLearningEngine(personalDao),
        )

        init {
            if (languageModel is BigramLanguageModel) {
                languageModel.personalBigramCache = personalLearningEngine.bigramCache
            }
            personalLearningEngine.isLikelyCoreTypo = {
                spellingCorrector.isLikelyTypoOfHighFreqCoreWord(it)
            }
            personalLearningEngine.onMemoryMutated = {
                syncMemoryVaultAsync()
            }
            personalLearningEngine.onMemoryCleared = {
                resetBloomSpatialProfile()
            }
        }

        /**
         * The mapped base dictionary. Volatile so the reference publishes safely across the
         * IO threads that read it. Never navigated directly -- see [reader]: a
         * MappedByteBuffer carries its own position, so concurrent lookups sharing one
         * instance would interleave position() calls and read each other's bytes.
         */
        @Volatile
        private var buffer: MappedByteBuffer? = null

        /** Mapped names, Indian vocabulary, and cultural terms dictionary. */
        @Volatile
        private var namesBuffer: MappedByteBuffer? = null

        @Volatile
        private var activeDictAsset: String = EnglishVariant.US.dictAsset

        private val dictSwapMutex = Mutex()

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val bloomTrajectoryAligner = BloomTrajectoryAligner()

        /** Bloom in-memory revert memory for immediate undo suppression. */
        private val revertHistory = BloomRevertHistory()

        internal val adaptiveThreshold = BloomAdaptiveThreshold()

        val bloomSpatialProfile = BloomSpatialProfile()

        fun recordRevert(word: String) {
            revertHistory.recordRevert(word)
        }

        fun clearReverts() {
            revertHistory.clear()
        }

        fun isReverted(word: String): Boolean = revertHistory.isReverted(word)

        /** Guards [initialize] so concurrent callers synchronize safely and initialize once. */
        private val initMutex = Mutex()

        @Volatile
        private var isInitialized = false

        /**
         * A private cursor over the shared mapping. duplicate() copies position/limit
         * and shares the underlying bytes, so each lookup gets independent navigation
         * with no extra memory and no copy of the 7 MB payload.
         */
        private fun reader(): ByteBuffer? = buffer?.duplicate()

        /** A private cursor over the names and cultural dictionary mapping. */
        private fun namesReader(): ByteBuffer? = namesBuffer?.duplicate()

        suspend fun initialize() =
            withContext(Dispatchers.IO) {
                if (isInitialized) return@withContext
                initMutex.withLock {
                    if (isInitialized) return@withLock
                    if (languageModel is BigramLanguageModel) {
                        languageModel.personalBigramCache = personalLearningEngine.bigramCache
                    }
                    languageModel.initialize()
                    loadBloomSpatialProfile()
                    loadBloomTapProfile()
                    personalLearningEngine.prewarmSync()
                    reconcileCrossVersionMemory()
                    dictSwapMutex.withLock {
                        if (buffer == null) {
                            buffer = mapAssetFile(activeDictAsset)
                        }
                        if (namesBuffer == null) {
                            namesBuffer = mapAssetFile("names_dict.bin")
                        }
                    }
                    isInitialized = true
                }
            }

        /**
         * Switches the primary dictionary to [variant]'s asset on IO without disturbing in-flight
         * lookups, which each read through their own [ByteBuffer.duplicate].
         */
        suspend fun setEnglishVariant(variant: EnglishVariant) =
            withContext(Dispatchers.IO) {
                val targetAsset = variant.dictAsset
                dictSwapMutex.withLock {
                    if (activeDictAsset == targetAsset && buffer != null) return@withLock
                    val mapped = mapAssetFile(targetAsset)
                    if (mapped != null) {
                        activeDictAsset = targetAsset
                        buffer = mapped
                    } else if (buffer == null) {
                        activeDictAsset = EnglishVariant.US.dictAsset
                        buffer = mapAssetFile(activeDictAsset)
                    }
                }
            }

        private fun loadBloomSpatialProfile() {
            try {
                val file = File(context.filesDir, "bloom_profile.bin")
                if (file.exists()) {
                    bloomSpatialProfile.load(file)
                }
            } catch (e: Exception) {
            }
        }

        private fun loadBloomTapProfile() {
            try {
                val file = File(context.filesDir, "bloom_tap_profile.bin")
                if (file.exists()) {
                    SmartKeyHitbox.load(file)
                }
            } catch (e: Exception) {
            }
        }

        private fun reconcileCrossVersionMemory() {
            if (personalLearningEngine.bigramDao == null) return
            try {
                val vaultFile = File(context.filesDir, "bloom_user_memory.bin")
                val glideFile = File(context.filesDir, "bloom_profile.bin")
                val tapFile = File(context.filesDir, "bloom_tap_profile.bin")
                BloomMemoryVault.reconcileAndSync(
                    vaultFile = vaultFile,
                    glideFile = glideFile,
                    tapFile = tapFile,
                    personalDao = personalDao,
                    personalBigramDao = personalLearningEngine.bigramDao,
                    learningEngine = personalLearningEngine,
                    glideProfile = bloomSpatialProfile,
                    adaptiveThreshold = adaptiveThreshold,
                )
            } catch (e: Exception) {
            }
        }

        fun saveBloomSpatialProfile() {
            try {
                val file = File(context.filesDir, "bloom_profile.bin")
                bloomSpatialProfile.save(file)
                if (personalLearningEngine.bigramDao != null) {
                    BloomMemoryVault.saveCurrentState(
                        vaultFile = File(context.filesDir, "bloom_user_memory.bin"),
                        learningEngine = personalLearningEngine,
                        glideProfile = bloomSpatialProfile,
                        adaptiveThreshold = adaptiveThreshold,
                    )
                }
            } catch (e: Exception) {
            }
        }

        fun saveBloomTapProfile() {
            try {
                val file = File(context.filesDir, "bloom_tap_profile.bin")
                SmartKeyHitbox.save(file)
                if (personalLearningEngine.bigramDao != null) {
                    BloomMemoryVault.saveCurrentState(
                        vaultFile = File(context.filesDir, "bloom_user_memory.bin"),
                        learningEngine = personalLearningEngine,
                        glideProfile = bloomSpatialProfile,
                        adaptiveThreshold = adaptiveThreshold,
                    )
                }
            } catch (e: Exception) {
            }
        }

        internal fun saveBloomTapProfileAsync() {
            if (personalLearningEngine.isIncognitoOrPassword) return
            val clearGen = personalLearningEngine.currentClearGeneration()
            scope.launch {
                if (clearGen != personalLearningEngine.currentClearGeneration()) return@launch
                saveBloomTapProfile()
            }
        }

        /** Set while a vault save is queued; see [syncMemoryVaultAsync]. */
        private val vaultSaveQueued = AtomicBoolean(false)

        /** Set while a profile save is queued; see [saveBloomSpatialProfileAsync]. */
        private val profileSaveQueued = AtomicBoolean(false)

        private fun syncMemoryVaultAsync() {
            if (personalLearningEngine.bigramDao == null) return
            val clearGen = personalLearningEngine.currentClearGeneration()
            // Coalesced: every learned word used to queue a full vault encode and write. One
            // queued save covers the burst; clearing the flag first means a word learned while
            // it runs queues the next one, so nothing is lost.
            if (!vaultSaveQueued.compareAndSet(false, true)) return
            scope.launch {
                vaultSaveQueued.set(false)
                if (clearGen != personalLearningEngine.currentClearGeneration()) return@launch
                try {
                    BloomMemoryVault.saveCurrentState(
                        vaultFile = File(context.filesDir, "bloom_user_memory.bin"),
                        learningEngine = personalLearningEngine,
                        glideProfile = bloomSpatialProfile,
                        adaptiveThreshold = adaptiveThreshold,
                    )
                } catch (e: Exception) {
                }
            }
        }

        private fun saveBloomSpatialProfileAsync() {
            val clearGen = personalLearningEngine.currentClearGeneration()
            if (!profileSaveQueued.compareAndSet(false, true)) return
            scope.launch {
                profileSaveQueued.set(false)
                if (clearGen != personalLearningEngine.currentClearGeneration()) return@launch
                saveBloomSpatialProfile()
            }
        }

        fun resetBloomSpatialProfile() {
            bloomSpatialProfile.reset()
            SmartKeyHitbox.resetCentroids()
            adaptiveThreshold.reset()
            // Deleted on the background scope alongside BloomStateFiles synchronization so clearing
            // learned data never stalls Main on fd.sync().
            scope.launch {
                try {
                    BloomStateFiles.deleteAll(context.filesDir)
                } catch (e: Exception) {
                }
            }
        }

        private fun mapAssetFile(assetName: String): MappedByteBuffer? {
            return try {
                // Re-extracted whenever the app version changes, not only when the file is
                // missing -- see assetBackedFile.
                val dictFile = assetBackedFile(context, assetName) ?: return null
                val mapped =
                    RandomAccessFile(dictFile, "r").use { raf ->
                        raf.channel.use { channel ->
                            channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size())
                        }
                    }

                val header = mapped.duplicate()
                header.position(0)
                val magic =
                    buildString {
                        repeat(4) { append((header.get().toInt() and 0xFF).toChar()) }
                    }
                if (magic == "FLCT") mapped else null
            } catch (e: Exception) {
                null
            }
        }

        suspend fun learnWord(word: String) =
            withContext(Dispatchers.IO) {
                if (word.isBlank() || word.length > 30) return@withContext
                val normalized = word.lowercase().trim()
                // A split correction ("thank you") is two words, and storing it as one would
                // put a phrase into the prefix trie that no prefix lookup can ever match.
                if (normalized.any { it.isWhitespace() }) return@withContext
                personalLearningEngine.onUnigramCommitted(normalized)
            }

        suspend fun learnBigram(
            previousWord: String,
            nextWord: String,
        ) = withContext(Dispatchers.IO) {
            personalLearningEngine.recordBigramTransition(previousWord, nextWord)
        }

        suspend fun learnStyleSignals(
            twoWordsBack: String?,
            previousWord: String?,
            rawWord: String,
            atSentenceStart: Boolean = false,
        ) = withContext(Dispatchers.IO) {
            personalLearningEngine.recordStyleSignals(
                twoWordsBack = twoWordsBack,
                previousWord = previousWord,
                rawWord = rawWord,
                atSentenceStart = atSentenceStart,
            )
        }

        suspend fun learnEmojiAffinity(
            previousWord: String?,
            emojiGlyph: String,
        ) = withContext(Dispatchers.IO) {
            personalLearningEngine.onEmojiFollowedWord(previousWord, emojiGlyph)
        }

        /**
         * Completions for [prefix], ranked.
         *
         * [previousWord] is the word the user just finished, and it only ever *re-ranks*: the
         * bigram table is never asked for candidates of its own. A word that does not match
         * the prefix is not a completion of it however often the corpus says it follows, and
         * treating context as a candidate source is how a suggestion strip starts proposing
         * words the user is visibly not typing.
         */
        suspend fun getSuggestions(
            prefix: String,
            previousWord: String? = null,
        ): List<String> =
            withContext(Dispatchers.IO) {
                val normalized = prefix.lowercase().trim()
                if (normalized.isEmpty()) return@withContext emptyList()

                // 1. Get from Personal Dictionary. Two-strike rule: a word only counts as
                // "personal" once it has been used at least twice, so one-off typos that
                // were learned in passing never outrank the base dictionary.
                val l1Personal =
                    personalLearningEngine.lexicon
                        .wordsMatchingPrefix(normalized, 5)
                        .filter { it.second >= BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD }
                        .map { Suggestion(it.first, personalScore(it.second)) }
                // The in-memory lexicon mirrors the table up to its 5,000-word cap. The Room
                // query is a full-table LIKE scan per keystroke, so it runs only when the
                // lexicon came up short, which is when a word past the cap could matter.
                val dbPersonal =
                    if (l1Personal.size >= 5) {
                        emptyList()
                    } else {
                        try {
                            personalDao
                                .getSuggestionsForPrefix(normalized, 5)
                                .filter {
                                    it.frequency >= BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD
                                }.map { Suggestion(it.word, personalScore(it.frequency)) }
                        } catch (e: Exception) {
                            emptyList()
                        }
                    }
                val personalSuggestions = (l1Personal + dbPersonal).distinctBy { it.word }

                // 2. Get from Base Flictionary. A malformed offset must never escape into an
                // uncaught exception: this runs on a coroutine in the IME process, where an
                // unhandled throw would take the whole keyboard down mid-sentence.
                val baseSuggestions =
                    try {
                        getBaseSuggestions(normalized, 10).map {
                            Suggestion(
                                it.word,
                                it.score * BASE_WEIGHT,
                            )
                        }
                    } catch (e: Exception) {
                        emptyList()
                    }

                // 2a. Names and Cultural Vocabulary Suggestions
                val namesSuggestions =
                    try {
                        getNamesSuggestions(normalized, 10).map {
                            Suggestion(
                                it.word,
                                it.score * BASE_WEIGHT,
                            )
                        }
                    } catch (e: Exception) {
                        emptyList()
                    }

                // 2b. Contractions the prefix walk cannot reach.
                //
                // "i'll" is in the dictionary but is not a completion of "ill" -- the trie
                // branches at the apostrophe, so no amount of prefix walking finds it. The
                // autocorrect path has always repaired the unambiguous cases ("dont",
                // "youre", "itll") and deliberately refuses the rest, because the bare form
                // of "we're", "I'll", "we'll", "she'll" and "can't" is itself an ordinary
                // English word and rewriting it would break "I am ill", "there were three"
                // and "well done".
                //
                // Offering rather than replacing is what makes those reachable without that
                // cost: the typed word stands, and the contraction sits in the strip one tap
                // away. This feeds suggestions only. Autocorrect is a separate path and is
                // deliberately not given these.
                val contractionSuggestions =
                    try {
                        apostropheVariantsOf(normalized).map { (word, freq) ->
                            Suggestion(word, freq * BASE_WEIGHT)
                        }
                    } catch (e: Exception) {
                        emptyList()
                    }

                // 3. Merge & Sort
                val merged = mutableMapOf<String, Float>()
                for (s in contractionSuggestions) {
                    merged[s.word] = s.score
                }
                for (s in baseSuggestions) {
                    merged[s.word] = s.score
                }
                for (s in namesSuggestions) {
                    merged[s.word] = maxOf(merged[s.word] ?: 0f, s.score)
                }
                for (s in personalSuggestions) {
                    merged[s.word] = (merged[s.word] ?: 0f) + s.score
                }

                // 4. Re-rank on sentence context. Applied to what is already in `merged` and
                // nothing else, so with no previous word -- or an unknown one -- the order is
                // byte-identical to what it was before context existed.
                if (previousWord != null) {
                    for (key in merged.keys.toList()) {
                        merged[key] =
                            merged.getValue(key) + languageModel.boostFor(previousWord, key)
                    }
                }

                val ranked =
                    merged.entries
                        .sortedByDescending { it.value }
                        .take(MAX_SUGGESTIONS)
                        .map { it.key }

                // 5. One slot is kept for a contraction, when the typed letters are the bare
                // form of one.
                //
                // Ranking alone is not enough, and the case that showed it is "im". The strip
                // holds three, and "image", "important" and "images" are all commoner than
                // any single contraction, so "I'm" was computed, scored and then cut --
                // leaving one of the most frequent words in English unreachable while three
                // completions of a word the user had not finished took every slot. Measured
                // on device; "ill", "cant" and "well" happened to have weaker competition and
                // so looked fine.
                //
                // The trade is deliberate. A completion is a guess about a word still being
                // typed, while the bare form of a contraction is a complete thing the user
                // already finished typing, so it has the better claim on the last slot. Only
                // one is ever promoted, and only when none made it on merit, so the ordinary
                // case is untouched.
                val bestContraction = contractionSuggestions.maxByOrNull { it.score }?.word
                val strip =
                    when {
                        bestContraction == null -> ranked
                        ranked.contains(bestContraction) -> ranked
                        ranked.size < MAX_SUGGESTIONS -> ranked + bestContraction
                        else -> ranked.dropLast(1) + bestContraction
                    }

                // 6. Preserve learned surface casing/brand forms when user isn't shouting ALL CAPS,
                // otherwise match the typed prefix case.
                val typed = prefix.trim()
                val allUpper = typed.length >= 2 && typed.all { it.isUpperCase() }
                return@withContext strip.map { candidate ->
                    val preferred =
                        if (!allUpper) {
                            personalLearningEngine.surfaceForms.preferredFormOf(candidate)
                        } else {
                            null
                        }
                    preferred ?: spellingCorrector.matchCase(typed, candidate)
                }
            }

        suspend fun getNextWordSuggestions(
            previousWord: String?,
            twoWordsBack: String? = null,
        ): List<String> =
            withContext(Dispatchers.IO) {
                if (previousWord.isNullOrBlank()) return@withContext emptyList()
                val prevLower = previousWord.lowercase().trim()
                val trigramFollowers =
                    if (!twoWordsBack.isNullOrBlank()) {
                        personalLearningEngine.trigramCache.followersOf(
                            twoWordsBack.lowercase().trim(),
                            prevLower,
                            MAX_SUGGESTIONS,
                        )
                    } else {
                        emptyList()
                    }
                val bigramFollowers = languageModel.followersOf(prevLower, MAX_SUGGESTIONS)
                val mergedWords =
                    (trigramFollowers + bigramFollowers)
                        .distinct()
                        .take(MAX_SUGGESTIONS)
                        .map { w -> personalLearningEngine.surfaceForms.preferredFormOf(w) ?: w }
                        .toMutableList()
                val pairedEmoji = personalLearningEngine.styleProfile.topEmojiForWord(prevLower)
                if (pairedEmoji != null && pairedEmoji !in mergedWords) {
                    if (mergedWords.size < MAX_SUGGESTIONS) {
                        mergedWords.add(pairedEmoji)
                    } else if (mergedWords.isNotEmpty()) {
                        mergedWords[mergedWords.lastIndex] = pairedEmoji
                    }
                }
                mergedWords
            }

        /** Spelling correction, reading base and names mappings through their own cursors. */
        private val spellingCorrector =
            SpellingCorrector(
                listOf(::reader, ::namesReader),
                languageModel,
                personalLearningEngine.lexicon,
            )

        /**
         * Every contraction reachable by putting one apostrophe into [normalized]. See
         * [SpellingCorrector.apostropheVariantsOf].
         */
        internal fun apostropheVariantsOf(normalized: String): List<Pair<String, Int>> =
            spellingCorrector.apostropheVariantsOf(normalized)

        /** The glide decoder, reading the same mapping through its own cursors. */
        private val glideDecoder = GlideDecoder(::reader, languageModel)

        /** Continuous spatial trajectory decoder. */
        private val bloomTypeDecoder =
            BloomTypeDecoder(
                dictionary = ::reader,
                namesDictionary = ::namesReader,
                languageModel = languageModel,
                revertHistory = revertHistory,
                profile = bloomSpatialProfile,
                personalWords = { personalCorrectionTargets() },
            )

        /**
         * Decodes a finished glide into ranked word candidates. See [GlideDecoder] and [BloomTypeDecoder].
         *
         * Off the main thread because the walk can visit thousands of trie nodes, and it runs
         * from a gesture handler in the IME process.
         */
        suspend fun decodeGlide(
            stroke: GlideStroke,
            previousWord: String? = null,
        ): List<String> =
            withContext(Dispatchers.IO) {
                val trajectory = stroke.bloomTrajectory
                if (trajectory != null && stroke.keyCentroids.isNotEmpty()) {
                    val bloomCandidates =
                        bloomTypeDecoder.decode(
                            trajectory,
                            { c -> stroke.keyCentroids[c.lowercaseChar()] },
                            previousWord,
                        )
                    if (bloomCandidates.isNotEmpty()) {
                        return@withContext bloomCandidates
                    }
                }
                glideDecoder.decode(stroke, previousWord)
            }

        fun learnGlideWord(
            word: String,
            trajectory: BloomTrajectory,
            keyCentroids: (Char) -> Pair<Float, Float>?,
            isSensitive: Boolean = false,
        ) {
            // Same gate as every other learning write: a host that asked not to be learned
            // from (an incognito tab) must not move the spatial profile either.
            if (isSensitive || personalLearningEngine.isIncognitoOrPassword) return
            val normalized = word.lowercase().trim()
            if (normalized.length < 2 || !trajectory.isUsable) return

            val sampleIndices = IntArray(normalized.length)
            bloomTrajectoryAligner.alignAndScore(
                trajectory = trajectory,
                word = normalized,
                keyCentroids = keyCentroids,
                profile = bloomSpatialProfile,
                outSampleIndices = sampleIndices,
            ) ?: return

            // Save snapshot before learning for instant rollback on backspace or alternative selection
            bloomSpatialProfile.saveSnapshot()

            for (k in normalized.indices) {
                val char = normalized[k]
                val nominal = keyCentroids(char) ?: continue
                val sampleIdx = sampleIndices[k]
                if (sampleIdx in 0 until trajectory.count) {
                    val observedX = trajectory.getX(sampleIdx)
                    val observedY = trajectory.getY(sampleIdx)
                    bloomSpatialProfile.learnObservation(
                        char = char,
                        nominalX = nominal.first,
                        nominalY = nominal.second,
                        observedX = observedX,
                        observedY = observedY,
                        isSensitive = false,
                    )
                }
            }
            saveBloomSpatialProfileAsync()
        }

        fun rollbackLastGlideLearning(): Boolean {
            val restored = bloomSpatialProfile.rollbackLastLearning()
            if (restored) {
                saveBloomSpatialProfileAsync()
            }
            return restored
        }

        fun correctGlideLearning(
            wrongWord: String,
            chosenWord: String,
            trajectory: BloomTrajectory,
            keyCentroids: (Char) -> Pair<Float, Float>?,
            isSensitive: Boolean = false,
        ) {
            if (isSensitive || personalLearningEngine.isIncognitoOrPassword) return
            if (!trajectory.isUsable) return
            bloomSpatialProfile.rollbackLastLearning()
            recordRevert(wrongWord)
            learnGlideWord(chosenWord, trajectory, keyCentroids, isSensitive)
        }

        fun revertGlideWord(word: String) {
            recordRevert(word)
            rollbackLastGlideLearning()
        }

        internal fun getBaseSuggestions(
            prefix: String,
            limit: Int,
        ): List<Suggestion> = getTrieSuggestions(reader(), prefix, limit)

        internal fun getNamesSuggestions(
            prefix: String,
            limit: Int,
        ): List<Suggestion> = getTrieSuggestions(namesReader(), prefix, limit)

        private fun getTrieSuggestions(
            buf: ByteBuffer?,
            prefix: String,
            limit: Int,
        ): List<Suggestion> {
            if (buf == null) return emptyList()
            var currentOffset = 4 // Start after FLCT

            // Traverse trie for prefix
            for (char in prefix) {
                var found = false
                buf.position(currentOffset)
                val freq = buf.get().toInt() and 0xFF
                val isTerminal = buf.get().toInt() and 0xFF
                val childCount = buf.get().toInt() and 0xFF

                for (i in 0 until childCount) {
                    val c1 = buf.get().toInt() and 0xFF
                    val c2 = buf.get().toInt() and 0xFF
                    val childChar = ((c1 shl 8) or c2).toChar()
                    val offset = buf.getInt()

                    if (childChar == char) {
                        currentOffset = offset
                        found = true
                        break
                    }
                }

                if (!found) return emptyList()
            }

            if (limit <= 0) return emptyList()

            // One slot per queued node in parallel arrays; a word is spelled out only for the
            // [limit] winners. Building a String and a Pair per node cost ~15,000 of each at
            // the first letter of every word, then sorted them all to keep ten.
            var offsets = IntArray(256)
            var parents = IntArray(256)
            var chars = CharArray(256)
            var depths = IntArray(256)
            offsets[0] = currentOffset
            parents[0] = -1
            depths[0] = prefix.length
            var size = 1
            var head = 0

            // Min-heap on (freq, -slot): evicts the lowest score, and among equal scores the
            // later slot, so ties keep breadth-first order as the stable sort did.
            val top = PriorityQueue<Long>(limit + 1)

            while (head < size && head < MAX_SUGGESTION_NODES) {
                val slot = head++
                buf.position(offsets[slot])
                val freq = buf.get().toInt() and 0xFF
                val isTerminal = buf.get().toInt() and 0xFF
                val childCount = buf.get().toInt() and 0xFF

                if (isTerminal == 1) {
                    val key = (freq.toLong() shl 32) or (Int.MAX_VALUE - slot).toLong()
                    if (top.size < limit) {
                        top.add(key)
                    } else if (key > top.peek()!!) {
                        top.poll()
                        top.add(key)
                    }
                }

                if (depths[slot] >= MAX_SUGGESTION_WORD) continue
                if (size + childCount > offsets.size) {
                    val grown = maxOf(offsets.size * 2, size + childCount)
                    offsets = offsets.copyOf(grown)
                    parents = parents.copyOf(grown)
                    chars = chars.copyOf(grown)
                    depths = depths.copyOf(grown)
                }
                for (i in 0 until childCount) {
                    val c1 = buf.get().toInt() and 0xFF
                    val c2 = buf.get().toInt() and 0xFF
                    offsets[size] = buf.getInt()
                    parents[size] = slot
                    chars[size] = ((c1 shl 8) or c2).toChar()
                    depths[size] = depths[slot] + 1
                    size++
                }
            }

            return top.sortedDescending().map { key ->
                var slot = Int.MAX_VALUE - (key and 0xFFFFFFFFL).toInt()
                val tail = StringBuilder()
                while (parents[slot] != -1) {
                    tail.append(chars[slot])
                    slot = parents[slot]
                }
                Suggestion(prefix + tail.reverse(), (key ushr 32).toFloat())
            }
        }

        /**
         * Synchronously scores candidate next characters following [prefix] using the base
         * dictionary trie (with a bounded shallow subtree probe) and shielded personal words.
         */
        fun continuationScoresForPrefix(
            prefix: String,
            candidates: List<Char>,
        ): Map<Char, Float> {
            val p = prefix.lowercase().trim()
            if (p.isEmpty() || candidates.isEmpty()) return emptyMap()
            val result = mutableMapOf<Char, Float>()
            val candidateMap = candidates.associateBy { it.lowercaseChar() }

            try {
                val buf = reader()
                if (buf != null) {
                    var currentOffset = TRIE_ROOT_OFFSET
                    var foundPrefix = true
                    for (ch in p) {
                        buf.position(currentOffset)
                        buf.get()
                        buf.get()
                        val childCount = buf.get().toInt() and 0xFF
                        var nextOffset = -1
                        for (i in 0 until childCount) {
                            val c1 = buf.get().toInt() and 0xFF
                            val c2 = buf.get().toInt() and 0xFF
                            val childChar = ((c1 shl 8) or c2).toChar()
                            val offset = buf.getInt()
                            if (childChar == ch) {
                                nextOffset = offset
                                break
                            }
                        }
                        if (nextOffset < 0) {
                            foundPrefix = false
                            break
                        }
                        currentOffset = nextOffset
                    }

                    if (foundPrefix) {
                        buf.position(currentOffset)
                        buf.get()
                        buf.get()
                        val childCount = buf.get().toInt() and 0xFF
                        val childTableStart = buf.position()
                        for (i in 0 until childCount) {
                            buf.position(childTableStart + i * 6)
                            val c1 = buf.get().toInt() and 0xFF
                            val c2 = buf.get().toInt() and 0xFF
                            val childChar = ((c1 shl 8) or c2).toChar()
                            val offset = buf.getInt()
                            val originalKey = candidateMap[childChar]
                            if (originalKey != null) {
                                val trieScore = probeCandidateSubtree(buf, offset)
                                if (trieScore > 0f) {
                                    result[originalKey] = trieScore
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
            }

            for (cand in candidates) {
                val lowerCand = cand.lowercaseChar()
                val topCount =
                    personalLearningEngine.lexicon.maxCountMatchingPrefix(
                        p + lowerCand,
                        BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD,
                    )
                if (topCount > 0) {
                    val personalBoost = personalScore(topCount)
                    result[cand] = (result[cand] ?: 0f) + personalBoost
                }
            }
            return result
        }

        private fun probeCandidateSubtree(
            buf: ByteBuffer,
            rootOffset: Int,
        ): Float {
            val queue = ArrayDeque<Int>()
            queue.add(rootOffset)
            var visited = 0
            var directFreq = 0f
            var maxDescendantFreq = 0f

            while (queue.isNotEmpty() && visited < MAX_CONTINUATION_PROBE_NODES) {
                val offset = queue.removeFirst()
                buf.position(offset)
                val freq = buf.get().toInt() and 0xFF
                val isTerminal = buf.get().toInt() and 0xFF
                val childCount = buf.get().toInt() and 0xFF

                if (visited == 0) {
                    if (isTerminal == 1) {
                        directFreq = freq.toFloat()
                    }
                } else if (isTerminal == 1) {
                    maxDescendantFreq = maxOf(maxDescendantFreq, freq.toFloat())
                }
                visited++

                if (visited + queue.size >= MAX_CONTINUATION_PROBE_NODES) continue
                for (i in 0 until childCount) {
                    buf.get()
                    buf.get()
                    val nextOffset = buf.getInt()
                    if (visited + queue.size < MAX_CONTINUATION_PROBE_NODES) {
                        queue.add(nextOffset)
                    }
                }
            }
            return maxOf(directFreq, maxDescendantFreq * 0.85f)
        }

        /**
         * The correction to apply to [typedWord], or null to leave it alone. [startsClause] is
         * true when the word follows a comma, a sentence end or similar; it only affects the
         * contractions whose bare form is also a word (see ContractionRules).
         */
        suspend fun getAutoCorrection(
            typedWord: String,
            previousWord: String? = null,
            startsClause: Boolean = false,
            touches: List<TouchPoint>? = null,
        ): String? =
            withContext(Dispatchers.IO) {
                val trimmed = typedWord.trim()
                val normalized = trimmed.lowercase()

                // 0. Bloom Revert Memory: if this word was recently reverted, suppress re-correction.
                if (revertHistory.isReverted(normalized)) return@withContext null

                // The pronoun is the one word whose correct form never depends on what was
                // typed, so it is settled before every rule below -- including the length
                // floor, which it would otherwise never get past.
                // An "I" that is already right returns null, not itself: a non-null answer is
                // applied and counted as a correction, with an undo chip for nothing.
                if (normalized == "i") return@withContext if (trimmed == "I") null else "I"

                // Ahead of the personal-dictionary veto on purpose. Every bare form here has
                // been accepted and learned on every space press since the keyboard shipped,
                // so nearly every existing user already holds "im" and "ill" at frequency 2
                // or more, and the veto would make this pass unreachable for exactly the
                // people who type them. The rules are narrow enough to be applied regardless;
                // see ContractionRules.
                val barePref =
                    personalLearningEngine.styleProfile.prefersBareContraction(normalized)
                if (!barePref) {
                    contractionFor(trimmed, previousWord, startsClause)?.let {
                        return@withContext spellingCorrector.matchCase(trimmed, it)
                    }
                }

                // Too short to safely autocorrect.
                if (normalized.length < 3) return@withContext null

                // Words the user has typed at least twice are treated as deliberate and are
                // never corrected. A single occurrence is not enough -- otherwise every
                // one-off typo would permanently disable its own correction.
                if (personalLearningEngine.lexicon.isShielded(normalized)) return@withContext null
                // Guarded like every other DAO call here: a SQLiteException on this path
                // escaped into an unhandled coroutine and took the keyboard down on a space.
                val personalEntry = runCatching { personalDao.getWord(normalized) }.getOrNull()
                if (personalEntry != null &&
                    personalEntry.frequency >= BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD
                ) {
                    return@withContext null
                }

                if (normalized == "alot") {
                    return@withContext spellingCorrector.matchCase(trimmed, "a lot")
                }

                val directRepair =
                    if (!barePref) {
                        spellingCorrector.restoreApostrophe(normalized)
                            ?: spellingCorrector.splitOnMispressedSpace(normalized)
                    } else {
                        spellingCorrector.splitOnMispressedSpace(normalized)
                    }
                if (directRepair != null) {
                    return@withContext spellingCorrector.matchCase(trimmed, directRepair)
                }

                val singleMatch =
                    spellingCorrector.nearestWordWithCost(
                        normalized = normalized,
                        previousWord = previousWord,
                        personalWords = ::personalCorrectionTargets,
                        touches = touches,
                        revertHistory = revertHistory,
                        adaptiveThresholdOffset = adaptiveThreshold.currentOffset(),
                    )
                if (singleMatch != null &&
                    singleMatch.second <= SpellingCorrector.SINGLE_EDIT_SPLIT_PRECEDENCE_COST
                ) {
                    return@withContext spellingCorrector.matchCase(trimmed, singleMatch.first)
                }

                val corrected =
                    spellingCorrector.splitOnOmittedSpace(normalized)
                        ?: singleMatch?.first
                        ?: return@withContext null

                // Restore the shape the user typed. Auto-capitalize means the first word of
                // every message arrives with a capital, so returning the dictionary's lowercase
                // form would silently un-capitalize the start of most sentences it fixed.
                return@withContext spellingCorrector.matchCase(trimmed, corrected)
            }

        /**
         * Records that an autocorrection was accepted, updating adaptive trigger restraint and,
         * when [learnSpatial] is true, adapting spatial hitbox centroids and variances.
         */
        fun recordAutoCorrectAccepted(
            touches: List<TouchPoint>,
            targetWord: String,
            learnSpatial: Boolean,
        ) {
            adaptiveThreshold.recordAccept()
            if (learnSpatial && touches.isNotEmpty()) {
                SmartKeyHitbox.adaptCorrectedWord(touches, targetWord)
                saveBloomTapProfileAsync()
            } else if (personalLearningEngine.isEnabled &&
                !personalLearningEngine.isIncognitoOrPassword
            ) {
                syncMemoryVaultAsync()
            }
        }

        /**
         * Records that an autocorrection was reverted back to [original], suppressing future
         * re-correction, tightening adaptive threshold restraint, and rolling back the most
         * recent spatial hitbox adaptation.
         */
        fun recordAutoCorrectReverted(original: String) {
            recordRevert(original)
            adaptiveThreshold.recordRevert()
            SmartKeyHitbox.rollbackLastAdaptation()
            saveBloomTapProfileAsync()
        }

        /**
         * Returns true if [word] is outside the primary core dictionary and lies within one
         * localized edit of a high-frequency core word. The learning quarantine's classifier;
         * exposed so a test can reach it through a real dictionary.
         */
        internal fun isLikelyOneEditTypoOfCoreWord(word: String): Boolean {
            val normalized = word.lowercase().trim()
            if (normalized.isEmpty()) return false
            return spellingCorrector.isLikelyTypoOfHighFreqCoreWord(normalized)
        }

        /**
         * Corrections to offer in the strip for a word [getAutoCorrection] left alone.
         *
         * Empty wherever autocorrect would have nothing to say anyway: short words, words the
         * user has made their own, and anything that is already a dictionary word. Case
         * follows what was typed, as it does for an applied correction.
         */
        suspend fun getCorrectionOffers(typedWord: String): List<String> =
            withContext(Dispatchers.IO) {
                val trimmed = typedWord.trim()
                val normalized = trimmed.lowercase()
                if (normalized.length < 3) return@withContext emptyList()
                if (personalLearningEngine.lexicon.isShielded(
                        normalized,
                    )
                ) {
                    return@withContext emptyList()
                }
                // Guarded like every other DAO call here: a SQLiteException on this path
                // escaped into an unhandled coroutine and took the keyboard down on a space.
                val personalEntry = runCatching { personalDao.getWord(normalized) }.getOrNull()
                if (personalEntry != null &&
                    personalEntry.frequency >= BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD
                ) {
                    return@withContext emptyList()
                }
                try {
                    spellingCorrector
                        .offersFor(normalized, ::personalCorrectionTargets)
                        .map { spellingCorrector.matchCase(trimmed, it) }
                } catch (e: Exception) {
                    emptyList()
                }
            }

        /**
         * Records that the user deliberately kept [word] by undoing a correction of it.
         *
         * Stronger than [learnWord]: it lifts the word straight to the two-strike threshold,
         * so the same correction is not applied again the next time it is typed. Undoing is
         * the clearest signal a keyboard gets that a word is real, and making the user undo
         * the same correction twice before it stops would teach them the undo does nothing.
         */
        suspend fun keepWord(word: String) =
            withContext(Dispatchers.IO) {
                personalLearningEngine.onWordKept(word)
            }

        /**
         * The user's own words as correction targets, scored on the base dictionary's scale.
         *
         * Only words past the two-strike rule, the same bar [getSuggestions] uses, so a typo
         * learned once never becomes something other typos correct to. A word used twice is
         * scored as a mid-frequency dictionary word and climbs with use: the base scale says
         * nothing about a word it does not contain, and the user has already said twice that
         * this one is real.
         */
        private fun personalCorrectionTargets(): List<Pair<String, Float>> {
            val fromLexicon =
                personalLearningEngine.lexicon
                    .snapshot()
                    .filter { it.value >= BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD }
                    .map { (w, count) -> w to personalScore(count) }
            val fromDb =
                try {
                    personalDao
                        .getFrequentWords(
                            minFrequency = BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD,
                            limit = MAX_PERSONAL_TARGETS,
                        ).map { it.word to personalScore(it.frequency) }
                } catch (e: Exception) {
                    emptyList()
                }
            return (fromLexicon + fromDb).distinctBy { it.first }.take(MAX_PERSONAL_TARGETS)
        }
    }
