// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import android.util.Log
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.PersonalBigramDao
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.PersonalDictionaryDao
import com.uncoalesced.stickykeys.keyboardcore.data.local.entity.PersonalBigramEntity
import com.uncoalesced.stickykeys.keyboardcore.data.local.entity.PersonalWordEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phase 4 Coordinator: Continuous On-Device N-gram Personalization & Dynamic User Dictionary Learning.
 *
 * Implements the L1/L2 memory hierarchy:
 * - L1: Thread-safe, allocation-free in-memory caches ([BloomPersonalLexicon], [BloomPersonalBigramCache])
 *       providing 0ms latency in active typing, auto-correction, and suggestion paths.
 * - L2: Asynchronous Room database persistence for unigrams and bigrams with 30-day decay and storage caps.
 *
 * Enforces the Two-Strike Activation Rule, backspace undo rollbacks, and sensitive/incognito shields.
 */
class PersonalLearningEngine(
    private val personalDao: PersonalDictionaryDao,
    private val personalBigramDao: PersonalBigramDao? = null,
    val lexicon: BloomPersonalLexicon = BloomPersonalLexicon(),
    val bigramCache: BloomPersonalBigramCache = BloomPersonalBigramCache(),
    private val keyboardPreferences: KeyboardPreferences? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Where the BloomType `.bin` stores live; [clearAll] deletes them. See [BloomStateFiles]. */
    private val stateDir: File? = null,
    val surfaceForms: BloomSurfaceFormCache = BloomSurfaceFormCache(),
    val trigramCache: BloomPersonalTrigramCache = BloomPersonalTrigramCache(),
    val styleProfile: BloomStyleProfile = BloomStyleProfile(),
    val rejectionCache: BloomRejectionCache = BloomRejectionCache(),
) {
    /**
     * Secondary constructor for unit testing or when [PersonalBigramDao] is not supplied.
     */
    constructor(
        personalDao: PersonalDictionaryDao,
        lexicon: BloomPersonalLexicon = BloomPersonalLexicon(),
        bigramCache: BloomPersonalBigramCache = BloomPersonalBigramCache(),
    ) : this(
        personalDao = personalDao,
        personalBigramDao = null,
        lexicon = lexicon,
        bigramCache = bigramCache,
        keyboardPreferences = null,
    )

    @Volatile
    private var _isEnabled: Boolean = true

    /** Master toggle for personalized learning, wired to user settings. */
    var isEnabled: Boolean
        get() = keyboardPreferences?.personalizedLearningEnabled?.value ?: _isEnabled
        set(value) {
            _isEnabled = value
        }

    /**
     * Strict privacy gate: when true (passwords, PINs, IME_FLAG_NO_PERSONALIZED_LEARNING,
     * or private mode), all learning and caching are completely bypassed.
     */
    @Volatile
    var isIncognitoOrPassword: Boolean = false

    @Volatile
    internal var onMemoryMutated: (() -> Unit)? = null

    @Volatile
    internal var onMemoryCleared: (() -> Unit)? = null

    @Volatile
    internal var onNativeBloomCleared: (() -> Unit)? = null

    @Volatile
    internal var isLikelyCoreTypo: ((String) -> Boolean)? = null

    private val quarantinedTypos = ConcurrentHashMap<String, Int>()
    private val styleSavePending = AtomicBoolean(false)
    private val styleSaveDirty = AtomicBoolean(false)

    /** Serialises database writes against [clearAll]'s wipe. */
    private val dbLock = Any()

    /** Bumped by [clearAll]; a write queued before a clear is dropped, never replayed after it. */
    private val clearGeneration = AtomicInteger(0)

    /**
     * Runs a learning write on [scope]. Without the generation check a write queued just before
     * "clear learned words" could run just after it and put the word back.
     */
    private fun writeAsync(block: () -> Unit) {
        val generation = clearGeneration.get()
        scope.launch {
            try {
                synchronized(dbLock) {
                    if (generation != clearGeneration.get()) return@launch
                    block()
                    if (generation == clearGeneration.get()) {
                        onMemoryMutated?.invoke()
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logWarn("Failed to persist personal learning mutation", e)
            }
        }
    }

    internal fun currentClearGeneration(): Int = clearGeneration.get()

    /**
     * One rule for what may be learned, shared by every write path. Four copies of it had
     * already been edited apart once.
     */
    private fun isLearnable(token: String): Boolean =
        token.length >= 2 && token.none { it.isDigit() || it.isWhitespace() }

    internal val bigramDao: PersonalBigramDao?
        get() = personalBigramDao

    /**
     * Pre-warms in-memory L1 caches from the Room database on launch.
     * Runs asynchronously off the main thread when invoked via [prewarm],
     * or synchronously via [prewarmSync] when already inside a background initialization coroutine.
     */
    fun prewarm(): kotlinx.coroutines.Job =
        scope.launch {
            prewarmSync()
        }

    /**
     * Synchronous prewarm routine; avoids racing against fast teardowns or Room database closures.
     * Prunes entries inactive for > 30 days in SQLite first without eroding active L1 counts.
     */
    fun prewarmSync() {
        val now = System.currentTimeMillis()
        val cutoffTimestamp = now - THIRTY_DAYS_MS
        try {
            // Delete idle one-off words first, then halve the idle rest; see the DAO.
            personalDao.pruneOldEntries(cutoffTimestamp)
            personalDao.halveIdleEntries(cutoffTimestamp, now)
            personalBigramDao?.pruneOldEntries(cutoffTimestamp)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logWarn("Failed to prune idle personal learning entries", e)
        }

        try {
            // Preload unigrams idempotently
            personalDao.getAll(BloomPersonalLexicon.MAX_UNIGRAMS).forEach { entity ->
                val current = lexicon.countOf(entity.word)
                if (entity.frequency > current) {
                    lexicon.recordOccurrence(entity.word, entity.frequency - current)
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // In-memory operation degrades gracefully if DB read fails
            logWarn("Failed to preload personal unigrams", e)
        }

        try {
            // Preload bigrams idempotently
            val recentBigrams =
                personalBigramDao?.getAllRecent(BloomPersonalBigramCache.MAX_BIGRAMS)
            recentBigrams?.forEach { bigram ->
                val current = bigramCache.countFor(bigram.previousWord, bigram.nextWord)
                if (bigram.count > current) {
                    bigramCache.recordTransitionAt(
                        bigram.previousWord,
                        bigram.nextWord,
                        bigram.count - current,
                        bigram.lastUsedTimestamp,
                    )
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // Graceful degradation
            logWarn("Failed to preload personal bigrams", e)
        }

        stateDir?.let { dir ->
            runCatching {
                BloomStyleVault.load(
                    File(dir, BloomStateFiles.STYLE_V2),
                    surfaceForms,
                    trigramCache,
                    styleProfile,
                )
            }
        }
    }

    /**
     * Learns a single unigram token.
     */
    fun onUnigramCommitted(committedWord: String) {
        if (!isEnabled || isIncognitoOrPassword) return
        val word = committedWord.trim()
        if (!isLearnable(word)) return

        val lower = word.lowercase()
        if (isLikelyCoreTypo?.invoke(lower) == true && !lexicon.isShielded(lower)) {
            // Bounded: every distinct typo typed once stayed here for the life of the process.
            if (quarantinedTypos.size >= MAX_QUARANTINED && !quarantinedTypos.containsKey(lower)) {
                quarantinedTypos.clear()
            }
            val strikes =
                quarantinedTypos.compute(lower) { _, count -> (count ?: 0) + 1 } ?: 1
            if (strikes < QUARANTINE_STRIKE_THRESHOLD) {
                return
            }
            quarantinedTypos.remove(lower)
            val newCount = lexicon.recordOccurrence(lower, QUARANTINE_STRIKE_THRESHOLD)
            persistUnigramAsync(lower, newCount)
            return
        }

        val newCount = lexicon.recordOccurrence(lower)
        persistUnigramAsync(lower, newCount)
    }

    private fun persistUnigramAsync(
        lower: String,
        newCount: Int,
    ) {
        writeAsync {
            val dbFreq = personalDao.getWord(lower)?.frequency ?: 0
            val mergedFreq = maxOf(newCount, dbFreq + 1).coerceAtMost(255)
            if (mergedFreq > newCount) {
                lexicon.recordOccurrence(lower, mergedFreq - newCount)
            }
            personalDao.insertOrUpdate(
                PersonalWordEntity(
                    word = lower,
                    frequency = mergedFreq,
                    lastUsedTimestamp = System.currentTimeMillis(),
                ),
            )
        }
    }

    /**
     * Learns a dynamic bigram transition between [previousWord] and [nextWord].
     */
    fun recordBigramTransition(
        previousWord: String,
        nextWord: String,
    ) {
        if (!isEnabled || isIncognitoOrPassword) return
        val prev = previousWord.trim()
        val next = nextWord.trim()
        if (!isLearnable(prev)) return
        if (!isLearnable(next)) return

        bigramCache.recordTransition(prev, next)

        writeAsync {
            val now = System.currentTimeMillis()
            val updated =
                personalBigramDao?.incrementBigram(
                    prev = prev.lowercase(),
                    next = next.lowercase(),
                    timestamp = now,
                ) ?: 0
            if (updated == 0) {
                personalBigramDao?.upsertBigram(
                    PersonalBigramEntity(
                        previousWord = prev.lowercase(),
                        nextWord = next.lowercase(),
                        count = 1,
                        lastUsedTimestamp = now,
                    ),
                )
            }
        }
    }

    /**
     * Learns a committed word and its preceding bigram transition.
     * Updates L1 in-memory caches instantly and dispatches L2 disk writes asynchronously.
     */
    fun onWordCommitted(
        previousWord: String?,
        committedWord: String,
    ) {
        onUnigramCommitted(committedWord)
        if (!previousWord.isNullOrBlank()) {
            recordBigramTransition(previousWord, committedWord)
        }
    }

    /**
     * Batched commit path: updates L1 unigram, bigram, and style/trigram caches in memory and
     * persists both Room tables inside a single [writeAsync] job (cutting SQLite lock traffic
     * and coroutine churn in half compared to separate calls).
     */
    fun onWordCommittedBatched(
        twoWordsBack: String?,
        previousWord: String?,
        rawWord: String,
        atSentenceStart: Boolean = false,
    ) {
        if (!isEnabled || isIncognitoOrPassword) return
        val trimmed = rawWord.trim()
        if (!isLearnable(trimmed)) return

        val lower = trimmed.lowercase()
        var persistedUnigramCount: Int? = null
        if (isLikelyCoreTypo?.invoke(lower) == true && !lexicon.isShielded(lower)) {
            if (quarantinedTypos.size >= MAX_QUARANTINED && !quarantinedTypos.containsKey(lower)) {
                quarantinedTypos.clear()
            }
            val strikes =
                quarantinedTypos.compute(lower) { _, count -> (count ?: 0) + 1 } ?: 1
            if (strikes >= QUARANTINE_STRIKE_THRESHOLD) {
                quarantinedTypos.remove(lower)
                persistedUnigramCount = lexicon.recordOccurrence(lower, QUARANTINE_STRIKE_THRESHOLD)
            }
        } else {
            persistedUnigramCount = lexicon.recordOccurrence(lower)
        }

        val prevTrimmed = previousWord?.trim()
        val prevLower =
            if (!prevTrimmed.isNullOrBlank() && isLearnable(prevTrimmed)) {
                prevTrimmed.lowercase()
            } else {
                null
            }
        if (prevLower != null) {
            bigramCache.recordTransition(prevLower, lower)
        }

        surfaceForms.recordSurfaceForm(trimmed, atSentenceStart = atSentenceStart)
        if (atSentenceStart) {
            styleProfile.recordSentenceStartCase(trimmed.firstOrNull()?.isUpperCase() == true)
        }
        val bareContraction = bareContractionFor(trimmed)
        if (bareContraction != null) {
            styleProfile.recordContractionChoice(bareContraction, usedApostrophe = true)
        } else if (isBareContractionForm(trimmed)) {
            styleProfile.recordContractionChoice(trimmed, usedApostrophe = false)
        }
        if (!twoWordsBack.isNullOrBlank() &&
            prevLower != null &&
            isLearnable(twoWordsBack)
        ) {
            trigramCache.recordTransition(twoWordsBack, prevLower, trimmed)
        }
        styleSaveDirty.set(true)

        val uniCount = persistedUnigramCount
        if (uniCount != null || prevLower != null) {
            writeAsync {
                val now = System.currentTimeMillis()
                if (uniCount != null) {
                    val dbFreq = personalDao.getWord(lower)?.frequency ?: 0
                    val mergedFreq = maxOf(uniCount, dbFreq + 1).coerceAtMost(255)
                    if (mergedFreq > uniCount) {
                        lexicon.recordOccurrence(lower, mergedFreq - uniCount)
                    }
                    personalDao.insertOrUpdate(
                        PersonalWordEntity(
                            word = lower,
                            frequency = mergedFreq,
                            lastUsedTimestamp = now,
                        ),
                    )
                }
                if (prevLower != null) {
                    val updated =
                        personalBigramDao?.incrementBigram(
                            prev = prevLower,
                            next = lower,
                            timestamp = now,
                        ) ?: 0
                    if (updated == 0) {
                        personalBigramDao?.upsertBigram(
                            PersonalBigramEntity(
                                previousWord = prevLower,
                                nextWord = lower,
                                count = 1,
                                lastUsedTimestamp = now,
                            ),
                        )
                    }
                }
            }
        } else {
            scheduleStyleSave()
        }
    }

    /**
     * Records Bloom v2 style signals (surface casing, elongations, trigram transitions,
     * contraction habits) alongside standard learning.
     */
    fun recordStyleSignals(
        twoWordsBack: String?,
        previousWord: String?,
        rawWord: String,
        atSentenceStart: Boolean = false,
    ) {
        if (!isEnabled || isIncognitoOrPassword) return
        val trimmed = rawWord.trim()
        if (!isLearnable(trimmed)) return

        surfaceForms.recordSurfaceForm(trimmed, atSentenceStart = atSentenceStart)
        if (atSentenceStart) {
            styleProfile.recordSentenceStartCase(trimmed.firstOrNull()?.isUpperCase() == true)
        }
        val bareContraction = bareContractionFor(trimmed)
        if (bareContraction != null) {
            styleProfile.recordContractionChoice(bareContraction, usedApostrophe = true)
        } else if (isBareContractionForm(trimmed)) {
            styleProfile.recordContractionChoice(trimmed, usedApostrophe = false)
        }
        if (!twoWordsBack.isNullOrBlank() &&
            !previousWord.isNullOrBlank() &&
            isLearnable(twoWordsBack) &&
            isLearnable(previousWord)
        ) {
            trigramCache.recordTransition(twoWordsBack, previousWord, trimmed)
        }
        scheduleStyleSave()
    }

    /** Records that the user sent [emojiGlyph] right after [previousWord]. */
    fun onEmojiFollowedWord(
        previousWord: String?,
        emojiGlyph: String,
    ) {
        if (!isEnabled || isIncognitoOrPassword) return
        val prev = previousWord?.trim().orEmpty()
        if (!isLearnable(prev) || emojiGlyph.isBlank()) return
        styleProfile.recordWordEmojiAffinity(prev, emojiGlyph)
        scheduleStyleSave()
    }

    private fun scheduleStyleSave() {
        val dir = stateDir ?: return
        styleSaveDirty.set(true)
        // When wired into PredictionEngine, coalesce BloomStyleVault.save() (fd.sync()) inside
        // the engine's idle/threshold flush so per-word commits never trigger disk syncs.
        if (onMemoryMutated != null) {
            onMemoryMutated?.invoke()
            return
        }
        if (!styleSavePending.compareAndSet(false, true)) return
        val generation = clearGeneration.get()
        scope.launch {
            styleSavePending.set(false)
            flushPendingStyleSave(generation, dir)
        }
    }

    /** Writes pending style/trigram state atomically when dirty; called on flush. */
    internal fun flushPendingStyleSave(
        expectedGeneration: Int = clearGeneration.get(),
        dir: File? = stateDir,
    ) {
        val targetDir = dir ?: return
        if (!styleSaveDirty.getAndSet(false)) return
        if (expectedGeneration != clearGeneration.get()) return
        synchronized(dbLock) {
            if (expectedGeneration != clearGeneration.get()) return
            runCatching {
                BloomStyleVault.save(
                    File(targetDir, BloomStateFiles.STYLE_V2),
                    surfaceForms,
                    trigramCache,
                    styleProfile,
                )
            }
        }
    }

    /**
     * Rolls back a learned word and bigram transition (e.g. after backspace or undo).
     */
    fun onWordReverted(
        previousWord: String?,
        revertedWord: String,
    ) {
        if (!isEnabled || isIncognitoOrPassword) return
        val word = revertedWord.trim()
        if (word.isEmpty()) return
        val lower = word.lowercase()
        quarantinedTypos.computeIfPresent(lower) { _, count ->
            if (count <= 1) null else count - 1
        }

        // Decrement in L1 lexicon
        val remaining = lexicon.decrementOrRemove(word)

        // Update L2 database
        writeAsync {
            if (remaining <= 0) {
                personalDao.deleteWord(word.lowercase())
            } else {
                personalDao.insertOrUpdate(
                    PersonalWordEntity(
                        word = word.lowercase(),
                        frequency = remaining,
                        lastUsedTimestamp = System.currentTimeMillis(),
                    ),
                )
            }
        }

        // Rollback bigram transition
        if (!previousWord.isNullOrBlank()) {
            val prev = previousWord.trim()
            val remainingBigram = bigramCache.rollbackTransition(prev, word)
            writeAsync {
                if (remainingBigram <= 0) {
                    personalBigramDao?.deleteBigram(prev.lowercase(), word.lowercase())
                } else {
                    personalBigramDao?.upsertBigram(
                        PersonalBigramEntity(
                            previousWord = prev.lowercase(),
                            nextWord = word.lowercase(),
                            count = remainingBigram,
                            lastUsedTimestamp = System.currentTimeMillis(),
                        ),
                    )
                }
            }
        }
    }

    /**
     * Fast synchronous 1-try override when the user reverts an autocorrection (via backspace or
     * undo chip). Immediately blocks `(typed, wrong)` in [rejectionCache], clears any core-typo
     * quarantine, shields [typed] in L1, rolls back `(priorWord, wrong)`, and records
     * `(priorWord, typed)` with weight [OVERRIDE_BIGRAM_INCREMENT] (+ trigram if available).
     */
    fun onAutocorrectReverted(
        priorWord: String?,
        twoWordsBack: String?,
        typed: String,
        wrong: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = applyFastOverride(
        priorWord = priorWord,
        twoWordsBack = twoWordsBack,
        typed = typed,
        rejectedCorrection = wrong,
        nowMs = nowMs,
    )

    /**
     * Fast synchronous 1-try override when the user taps the verbatim chip instead of an offered
     * or queued autocorrection. Uses the exact same L1 feedback loop as [onAutocorrectReverted].
     */
    fun onVerbatimOverride(
        priorWord: String?,
        twoWordsBack: String?,
        typed: String,
        offeredCorrection: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = applyFastOverride(
        priorWord = priorWord,
        twoWordsBack = twoWordsBack,
        typed = typed,
        rejectedCorrection = offeredCorrection,
        nowMs = nowMs,
    )

    /**
     * Privacy-gated query against [rejectionCache]. Always returns false when learning is
     * disabled or the field is sensitive/incognito.
     */
    fun isPairRejected(
        typed: String,
        candidate: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!isEnabled || isIncognitoOrPassword) return false
        return rejectionCache.isRejected(typed, candidate, nowMs)
    }

    private fun applyFastOverride(
        priorWord: String?,
        twoWordsBack: String?,
        typed: String,
        rejectedCorrection: String,
        nowMs: Long,
    ) {
        if (!isEnabled || isIncognitoOrPassword) return
        val typedTrim = typed.trim()
        val wrongTrim = rejectedCorrection.trim()
        if (typedTrim.isEmpty()) return

        val typedLower = typedTrim.lowercase()
        val wrongLower = wrongTrim.lowercase()

        var recordedRejection = false
        if (wrongLower.isNotEmpty() && wrongLower != typedLower) {
            recordedRejection = rejectionCache.recordRejection(typedLower, wrongLower, nowMs) > 0
        }

        quarantinedTypos.remove(typedLower)

        if (isLearnable(typedTrim)) {
            val current = lexicon.countOf(typedLower)
            val newCount = maxOf(current + 1, BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD)
            lexicon.recordOccurrence(typedLower, newCount - current)
            writeAsync {
                val dbFreq = personalDao.getWord(typedLower)?.frequency ?: 0
                val mergedFreq = maxOf(newCount, dbFreq + 1).coerceAtMost(255)
                val live = lexicon.countOf(typedLower)
                if (mergedFreq > live) {
                    lexicon.recordOccurrence(typedLower, mergedFreq - live)
                }
                personalDao.insertOrUpdate(
                    PersonalWordEntity(
                        word = typedLower,
                        frequency = mergedFreq,
                        lastUsedTimestamp = nowMs,
                    ),
                )
            }
        } else if (recordedRejection) {
            // Ensure rejections on non-learnable tokens still trigger vault persistence.
            writeAsync {}
        }

        val prevTrim = priorWord?.trim().orEmpty()
        if (prevTrim.isNotEmpty() && isLearnable(prevTrim) && isLearnable(typedTrim)) {
            val prevLower = prevTrim.lowercase()
            if (wrongLower.isNotEmpty() && wrongLower != typedLower && isLearnable(wrongTrim)) {
                val remainingWrongBigram = bigramCache.rollbackTransition(prevLower, wrongLower)
                writeAsync {
                    if (remainingWrongBigram <= 0) {
                        personalBigramDao?.deleteBigram(prevLower, wrongLower)
                    } else {
                        personalBigramDao?.upsertBigram(
                            PersonalBigramEntity(
                                previousWord = prevLower,
                                nextWord = wrongLower,
                                count = remainingWrongBigram,
                                lastUsedTimestamp = nowMs,
                            ),
                        )
                    }
                }
            }

            val updatedTypedBigram =
                bigramCache.recordTransitionAt(
                    prev = prevLower,
                    next = typedLower,
                    increment = OVERRIDE_BIGRAM_INCREMENT,
                    timestampMs = nowMs,
                )
            writeAsync {
                personalBigramDao?.upsertBigram(
                    PersonalBigramEntity(
                        previousWord = prevLower,
                        nextWord = typedLower,
                        count = updatedTypedBigram,
                        lastUsedTimestamp = nowMs,
                    ),
                )
            }

            val twoBackTrim = twoWordsBack?.trim().orEmpty()
            if (twoBackTrim.isNotEmpty() && isLearnable(twoBackTrim)) {
                trigramCache.recordTransition(twoBackTrim, prevLower, typedLower)
                scheduleStyleSave()
            }
        }
    }

    /**
     * Stronger than standard commit: user explicitly undid a correction to keep [word].
     * Elevates [word] directly to the two-strike Inviolable Shield (count >= 2).
     */
    fun onWordKept(word: String) {
        if (!isEnabled || isIncognitoOrPassword) return
        val trimmed = word.trim()
        if (!isLearnable(trimmed)) return

        val current = lexicon.countOf(trimmed)
        quarantinedTypos.remove(trimmed.lowercase())
        val newCount = maxOf(current + 1, BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD)
        lexicon.recordOccurrence(trimmed, newCount - current)

        writeAsync {
            val lower = trimmed.lowercase()
            val dbFreq = personalDao.getWord(lower)?.frequency ?: 0
            val mergedFreq = maxOf(newCount, dbFreq + 1).coerceAtMost(255)
            if (mergedFreq > newCount) {
                lexicon.recordOccurrence(lower, mergedFreq - newCount)
            }
            personalDao.insertOrUpdate(
                PersonalWordEntity(
                    word = lower,
                    frequency = mergedFreq,
                    lastUsedTimestamp = System.currentTimeMillis(),
                ),
            )
        }
    }

    /**
     * Synchronous maintenance routine for background initialization paths.
     * Prunes capacity limits and expired entries older than 30 days without decaying fresh active counts.
     */
    fun runDecayMaintenanceSync() {
        val cutoffTimestamp = System.currentTimeMillis() - THIRTY_DAYS_MS
        lexicon.prune(BloomPersonalLexicon.MAX_UNIGRAMS)
        bigramCache.prune(BloomPersonalBigramCache.MAX_BIGRAMS)

        try {
            personalDao.pruneOldEntries(cutoffTimestamp)
            personalBigramDao?.pruneOldEntries(cutoffTimestamp)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logWarn("Failed to run personal learning decay maintenance", e)
        }
    }

    /**
     * Purges all learned user data across L1 caches and L2 database tables.
     */
    fun clearAll() {
        clearGeneration.incrementAndGet()
        lexicon.clear()
        bigramCache.clear()
        surfaceForms.clear()
        trigramCache.clear()
        styleProfile.clear()
        rejectionCache.clear()
        styleSaveDirty.set(false)
        quarantinedTypos.clear()
        onMemoryCleared?.invoke()
        onNativeBloomCleared?.invoke()
        scope.launch {
            try {
                synchronized(dbLock) {
                    personalDao.clear()
                    personalBigramDao?.clearAll()
                    // Not left to onMemoryCleared alone: that hook exists only once PredictionEngine
                    // has been created in this process, and a vault left on disk restores cleared words.
                    stateDir?.let { dir ->
                        BloomStateFiles.deleteAll(dir)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logWarn("Failed to clear personal learning storage", e)
            }
        }
    }

    companion object {
        private const val TAG = "PersonalLearningEngine"
        private const val THIRTY_DAYS_MS = 30L * 24 * 60 * 60 * 1000
        const val QUARANTINE_STRIKE_THRESHOLD = 3
        const val OVERRIDE_BIGRAM_INCREMENT = 2
        private const val MAX_QUARANTINED = 2_000

        private fun logWarn(
            message: String,
            error: Throwable,
        ) {
            runCatching { Log.w(TAG, message, error) }
        }
    }
}
