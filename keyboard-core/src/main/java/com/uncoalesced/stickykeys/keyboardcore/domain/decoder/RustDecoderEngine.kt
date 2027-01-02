// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

import android.content.Context
import android.content.res.AssetFileDescriptor
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.BloomPersonalLexicon
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PersonalLearningEngine
import com.uncoalesced.stickykeys.nativecore.DecoderNative
import com.uncoalesced.stickykeys.nativecore.FluxBoardNative
import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong

/**
 * [DecoderEngine] implementation backed by the shared Rust core (`libfluxboard_core.so`).
 *
 * Maps uncompressed `dict_en_core.flc2`, the active regional `dict_delta_*.flc2`, and
 * `bigram_lm.flb2` directly from APK assets via zero-copy `mmap`. When the native library is
 * unavailable or fails to initialize, [isReadyForTouch] returns `false` so [DecodeCoordinator]
 * falls back transparently to [KotlinBloomDecoderEngine].
 */
class RustDecoderEngine(
    private val context: Context,
) : DecoderEngine,
    Closeable {
    override val engineId: String = "rust-native-core"

    private val handleRef = AtomicLong(0L)
    private val lifecycleLock = Any()

    @Volatile private var closed: Boolean = false

    @Volatile private var activeLocaleTag: String = ""

    @Volatile private var lastSyncedHandle: Long = 0L

    @Volatile private var lastSyncedLayoutHash: Long = Long.MIN_VALUE

    override fun isReadyForTouch(): Boolean =
        !closed && FluxBoardNative.isLoaded && handleRef.get() > 0L

    override fun isReadyForLiteral(): Boolean = isReadyForTouch()

    override suspend fun preemptiveWarm(
        context: ContextSequence,
        firstChar: Char?,
    ) {
        // Native trie is already memory-mapped; no extra warm-up allocation needed.
    }

    override suspend fun warmup(localeTag: String) {
        if (closed || !FluxBoardNative.isLoaded) return
        val normalized = normalizeDeltaLocale(localeTag)
        if (normalized == activeLocaleTag && handleRef.get() > 0L) return

        val deltaAsset = "dict_delta_$normalized.flc2"
        val newHandle = openAndCreateHandle(deltaAsset)
        if (newHandle > 0L) {
            val handleToDestroy =
                synchronized(lifecycleLock) {
                    if (closed) {
                        newHandle
                    } else {
                        val previous = handleRef.getAndSet(newHandle)
                        activeLocaleTag = normalized
                        previous
                    }
                }
            if (handleToDestroy > 0L) {
                DecoderNative.destroy(handleToDestroy)
            }
        }
    }

    override suspend fun decode(request: DecodeRequest): DecodeResponse {
        val startedNanos = System.nanoTime()
        if (request.privacyMode == PrivacyMode.SENSITIVE_PASSWORD) {
            return DecodeResponse.empty(
                requestId = request.requestId,
                sessionId = request.sessionId,
                generation = request.generation,
                engineId = engineId,
                elapsedMicros = (System.nanoTime() - startedNanos) / 1000L,
                privacyShortCircuited = true,
            )
        }
        val handle = handleRef.get()
        if (!FluxBoardNative.isLoaded || handle <= 0L) {
            return DecodeResponse.empty(
                requestId = request.requestId,
                sessionId = request.sessionId,
                generation = request.generation,
                engineId = engineId,
                elapsedMicros = (System.nanoTime() - startedNanos) / 1000L,
                degraded = true,
            )
        }
        if (request.verbatimMode == VerbatimMode.LITERAL) {
            return DecodeResponse.verbatim(
                text = request.typedText,
                requestId = request.requestId,
                sessionId = request.sessionId,
                generation = request.generation,
                engineId = engineId,
                elapsedMicros = (System.nanoTime() - startedNanos) / 1000L,
            )
        }

        val privacyInt = toNativePrivacy(request.privacyMode)
        val flags = buildFlags(request)
        val nowMs = System.currentTimeMillis()
        val wire =
            when (request.mode) {
                DecodeMode.TAP -> {
                    DecoderNative.decodeTap(
                        handle = handle,
                        typedText = request.typedText,
                        prevWord = request.context.previousWord,
                        twoWordsBack = request.context.twoWordsBack,
                        tapChars = null,
                        tapOffXs = null,
                        tapOffYs = null,
                        tapTimestamps = null,
                        maxCandidates = request.options.maxCandidates,
                        flags = flags,
                        privacyMode = privacyInt,
                        nowMs = nowMs,
                    )
                }

                DecodeMode.GLIDE -> {
                    val pts = request.inputHistory.glideSamples
                    DecoderNative.decodeGlide(
                        handle = handle,
                        xs = FloatArray(pts.size) { pts[it].x },
                        ys = FloatArray(pts.size) { pts[it].y },
                        timestamps = LongArray(pts.size) { pts[it].timestampMs },
                        prevWord = request.context.previousWord,
                        twoWordsBack = request.context.twoWordsBack,
                        maxCandidates = request.options.maxCandidates,
                        flags = flags,
                        privacyMode = privacyInt,
                        nowMs = nowMs,
                    )
                }

                DecodeMode.COMPLETION, DecodeMode.NEXT_WORD -> {
                    DecoderNative.decodeCompletions(
                        handle = handle,
                        prefix = request.typedText,
                        prevWord = request.context.previousWord,
                        twoWordsBack = request.context.twoWordsBack,
                        maxCandidates = request.options.maxCandidates,
                        privacyMode = privacyInt,
                        nowMs = nowMs,
                    )
                }
            }

        val elapsedMicros = (System.nanoTime() - startedNanos) / 1000L
        if (wire == null) {
            return DecodeResponse.empty(
                requestId = request.requestId,
                sessionId = request.sessionId,
                generation = request.generation,
                engineId = engineId,
                elapsedMicros = elapsedMicros,
                degraded = true,
            )
        }
        return DecodeResponse(
            candidates = parseWireCandidates(wire),
            metadata =
                DecodeMetadata(
                    requestId = request.requestId,
                    sessionId = request.sessionId,
                    generation = request.generation,
                    engineId = engineId,
                    elapsedMicros = elapsedMicros,
                ),
        )
    }

    /** Records an accepted word commit into the native Bloom overlay (privacy-gated in Rust). */
    fun recordCommit(
        word: String,
        prevWord: String?,
        twoWordsBack: String?,
        privacyMode: PrivacyMode,
        increment: Int = 1,
    ) {
        val handle = handleRef.get()
        if (!FluxBoardNative.isLoaded || handle <= 0L || word.isBlank()) return
        if (privacyMode != PrivacyMode.NORMAL) return
        DecoderNative.recordCommit(
            handle = handle,
            word = word,
            prevWord = prevWord,
            twoWordsBack = twoWordsBack,
            increment = increment,
            nowMs = System.currentTimeMillis(),
            privacyMode = toNativePrivacy(privacyMode),
        )
    }

    /** Records an autocorrect revert or verbatim override into the native Bloom overlay. */
    fun recordOverrideOrRevert(
        typedWord: String,
        rejectedCorrection: String,
        prevWord: String?,
        twoWordsBack: String?,
        privacyMode: PrivacyMode,
    ) {
        val handle = handleRef.get()
        if (!FluxBoardNative.isLoaded || handle <= 0L) return
        if (privacyMode != PrivacyMode.NORMAL) return
        DecoderNative.recordOverrideOrRevert(
            handle = handle,
            typedWord = typedWord,
            rejectedCorrection = rejectedCorrection,
            prevWord = prevWord,
            twoWordsBack = twoWordsBack,
            nowMs = System.currentTimeMillis(),
            privacyMode = toNativePrivacy(privacyMode),
        )
    }

    /** Clears the native Bloom personalization overlay when learned user data is wiped. */
    fun clearBloom() {
        val handle = handleRef.get()
        if (FluxBoardNative.isLoaded && handle > 0L) {
            DecoderNative.clearBloom(handle)
        }
    }

    /**
     * Bulk-hydrates the native `BloomOverlay` once from Kotlin's persisted [PersonalLearningEngine]
     * caches over a single JNI string call so learned words, bigrams, trigrams, and rejections
     * survive IME process restarts.
     */
    fun hydrateBloomFrom(
        learning: PersonalLearningEngine,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (!learning.isEnabled || learning.isIncognitoOrPassword) return
        val handle = handleRef.get()
        if (!FluxBoardNative.isLoaded || handle <= 0L) return
        val payload = buildBloomHydrationWire(learning, nowMs)
        if (payload.isNotEmpty()) {
            DecoderNative.hydrateBloom(handle, payload)
        }
    }

    /**
     * Syncs normalized key centroids to the native decoder only when the handle or geometry
     * hash changes, avoiding steady-state JNI calls on every glide.
     */
    fun syncKeyLayout(keyCentroids: Map<Char, Pair<Float, Float>>) {
        if (!isReadyForTouch() || keyCentroids.isEmpty()) return
        val handle = handleRef.get()
        if (handle <= 0L) return
        val sortedKeys = keyCentroids.keys.sorted()
        var hash = FNV1A_64_OFFSET_BASIS
        val n = sortedKeys.size
        for (i in 0 until n) {
            val ch = sortedKeys[i]
            val pt = keyCentroids[ch] ?: continue
            hash = fnv1aMixInt(hash, ch.code)
            hash = fnv1aMixInt(hash, pt.first.toBits())
            hash = fnv1aMixInt(hash, pt.second.toBits())
        }
        if (handle == lastSyncedHandle && hash == lastSyncedLayoutHash) return

        val chars = IntArray(n)
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        var out = 0
        for (i in 0 until n) {
            val ch = sortedKeys[i]
            val pt = keyCentroids[ch] ?: continue
            chars[out] = ch.code
            xs[out] = pt.first
            ys[out] = pt.second
            out++
        }
        if (out == 0) return
        val synced =
            DecoderNative.setKeyLayout(
                handle = handle,
                layoutIdHash = hash,
                chars = if (out == n) chars else chars.copyOf(out),
                xs = if (out == n) xs else xs.copyOf(out),
                ys = if (out == n) ys else ys.copyOf(out),
            )
        if (synced) {
            lastSyncedHandle = handle
            lastSyncedLayoutHash = hash
        }
    }

    override fun close() {
        val handle =
            synchronized(lifecycleLock) {
                closed = true
                lastSyncedHandle = 0L
                lastSyncedLayoutHash = Long.MIN_VALUE
                handleRef.getAndSet(0L)
            }
        if (handle > 0L) {
            DecoderNative.destroy(handle)
        }
    }

    private fun openAndCreateHandle(deltaAsset: String): Long {
        val assets = context.assets
        var coreAfd: AssetFileDescriptor? = null
        var deltaAfd: AssetFileDescriptor? = null
        var bigramAfd: AssetFileDescriptor? = null
        return try {
            coreAfd = assets.openFd(CORE_ASSET)
            deltaAfd = runCatching { assets.openFd(deltaAsset) }.getOrNull()
            bigramAfd = runCatching { assets.openFd(BIGRAM_ASSET) }.getOrNull()
            DecoderNative.createFromFds(
                coreFd = coreAfd.parcelFileDescriptor.fd,
                coreOffset = coreAfd.startOffset,
                coreLen = coreAfd.length,
                deltaFd = deltaAfd?.parcelFileDescriptor?.fd ?: -1,
                deltaOffset = deltaAfd?.startOffset ?: 0L,
                deltaLen = deltaAfd?.length ?: 0L,
                bigramFd = bigramAfd?.parcelFileDescriptor?.fd ?: -1,
                bigramOffset = bigramAfd?.startOffset ?: 0L,
                bigramLen = bigramAfd?.length ?: 0L,
            )
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { coreAfd?.close() }
            runCatching { deltaAfd?.close() }
            runCatching { bigramAfd?.close() }
        }
    }

    companion object {
        internal const val CORE_ASSET = "dict_en_core.flc2"
        internal const val BIGRAM_ASSET = "bigram_lm.flb2"
        private const val FNV1A_64_OFFSET_BASIS = -3750763034362895579L
        private const val FNV1A_64_PRIME = 1099511628211L

        private fun fnv1aMixInt(
            current: Long,
            value: Int,
        ): Long {
            var h = current
            h = (h xor (value and 0xFF).toLong()) * FNV1A_64_PRIME
            h = (h xor ((value ushr 8) and 0xFF).toLong()) * FNV1A_64_PRIME
            h = (h xor ((value ushr 16) and 0xFF).toLong()) * FNV1A_64_PRIME
            h = (h xor ((value ushr 24) and 0xFF).toLong()) * FNV1A_64_PRIME
            return h
        }

        internal fun buildBloomHydrationWire(
            learning: PersonalLearningEngine,
            nowMs: Long = System.currentTimeMillis(),
        ): String {
            val unigrams = learning.lexicon.snapshot()
            val bigrams = learning.bigramCache.snapshot()
            val trigrams = learning.trigramCache.snapshot()
            val rejections = learning.rejectionCache.snapshot()
            if (unigrams.isEmpty() &&
                bigrams.isEmpty() &&
                trigrams.isEmpty() &&
                rejections.isEmpty()
            ) {
                return ""
            }
            val sb = StringBuilder((unigrams.size + trigrams.size + rejections.size) * 24 + 256)
            for ((word, count) in unigrams) {
                if (count <= 0 || hasWireDelimiter(word)) continue
                val shielded =
                    if (count >= BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD) '1' else '0'
                sb
                    .append("U\t")
                    .append(word)
                    .append('\t')
                    .append(count)
                    .append('\t')
                    .append(shielded)
                    .append('\t')
                    .append(nowMs)
                    .append('\n')
            }
            for ((prev, followers) in bigrams) {
                if (hasWireDelimiter(prev)) continue
                for ((next, count) in followers) {
                    if (count <= 0 || hasWireDelimiter(next)) continue
                    sb
                        .append("B\t")
                        .append(prev)
                        .append('\t')
                        .append(next)
                        .append('\t')
                        .append(count)
                        .append('\t')
                        .append(nowMs)
                        .append('\n')
                }
            }
            for (t in trigrams) {
                if (t.count <= 0 ||
                    hasWireDelimiter(t.w1) ||
                    hasWireDelimiter(t.w2) ||
                    hasWireDelimiter(t.w3)
                ) {
                    continue
                }
                sb
                    .append("T\t")
                    .append(t.w1)
                    .append('\t')
                    .append(t.w2)
                    .append('\t')
                    .append(t.w3)
                    .append('\t')
                    .append(t.count)
                    .append('\t')
                    .append(t.lastUsedMs)
                    .append('\n')
            }
            for (r in rejections) {
                if (r.count <= 0 || hasWireDelimiter(r.typed) || hasWireDelimiter(r.rejected)) {
                    continue
                }
                sb
                    .append("R\t")
                    .append(r.typed)
                    .append('\t')
                    .append(r.rejected)
                    .append('\t')
                    .append(r.count)
                    .append('\t')
                    .append(r.lastUsedMs)
                    .append('\n')
            }
            return sb.toString()
        }

        private fun hasWireDelimiter(s: String): Boolean {
            if (s.isEmpty()) return true
            for (i in 0 until s.length) {
                val c = s[i]
                if (c == '\t' || c == '\n' || c == '\r') return true
            }
            return false
        }

        internal fun normalizeDeltaLocale(tag: String): String {
            val clean = tag.trim().replace('-', '_').uppercase()
            return when {
                clean.startsWith("EN_IN") -> "en_IN"
                clean.startsWith("EN_AU") -> "en_AU"
                clean.startsWith("EN_CA") -> "en_CA"
                clean.startsWith("EN_GB") ||
                    clean.startsWith("EN_NZ") ||
                    clean.startsWith("EN_IE") ||
                    clean.startsWith("EN_ZA") ||
                    clean.startsWith("EN_SG") -> "en_GB"
                else -> "en_US"
            }
        }

        internal fun toNativePrivacy(mode: PrivacyMode): Int =
            when (mode) {
                PrivacyMode.NORMAL -> DecoderNative.PRIVACY_NORMAL
                PrivacyMode.INCOGNITO -> DecoderNative.PRIVACY_INCOGNITO
                PrivacyMode.SENSITIVE_PASSWORD -> DecoderNative.PRIVACY_SENSITIVE_PASSWORD
            }

        private fun buildFlags(request: DecodeRequest): Int {
            var flags = 0
            if (request.options.autoCorrectEnabled) {
                flags = flags or DecoderNative.FLAG_AUTO_CORRECT_ENABLED
            }
            if (request.options.startsClause) {
                flags = flags or DecoderNative.FLAG_STARTS_CLAUSE
            }
            if (request.capitalizationHint == CapitalizationHint.SENTENCE ||
                request.context.atSentenceStart
            ) {
                flags = flags or DecoderNative.FLAG_CAP_SENTENCE
            }
            return flags
        }

        internal fun parseWireCandidates(wire: String): List<DecodeCandidate> {
            if (wire.isEmpty()) return emptyList()
            val out = ArrayList<DecodeCandidate>(4)
            val len = wire.length
            var lineStart = 0
            while (lineStart < len) {
                var lineEnd = wire.indexOf('\n', lineStart)
                if (lineEnd < 0) lineEnd = len
                var end = lineEnd
                if (end > lineStart && wire[end - 1] == '\r') end--
                if (end > lineStart) {
                    val t1 = wire.indexOf('\t', lineStart)
                    if (t1 in lineStart until end) {
                        val t2 = wire.indexOf('\t', t1 + 1)
                        val t3 = if (t2 in (t1 + 1) until end) wire.indexOf('\t', t2 + 1) else -1
                        val t4 = if (t3 in (t2 + 1) until end) wire.indexOf('\t', t3 + 1) else -1
                        val t5 = if (t4 in (t3 + 1) until end) wire.indexOf('\t', t4 + 1) else -1
                        if (t5 in (t4 + 1) until end) {
                            val t6 = wire.indexOf('\t', t5 + 1)
                            val editEnd = if (t6 in (t5 + 1) until end) t6 else end
                            val score = wire.substring(t1 + 1, t2).toFloatOrNull()
                            if (score != null && score.isFinite()) {
                                val margin = wire.substring(t2 + 1, t3).toFloatOrNull() ?: 0f
                                if (margin.isFinite()) {
                                    val sourceCode = parseAsciiInt(wire, t3 + 1, t4) ?: 0
                                    val flagBits = parseAsciiInt(wire, t4 + 1, t5) ?: 0
                                    val editCost =
                                        wire.substring(t5 + 1, editEnd).toFloatOrNull() ?: 0f
                                    out.add(
                                        DecodeCandidate(
                                            text = wire.substring(lineStart, t1),
                                            score = score,
                                            confidenceMargin = margin,
                                            source = mapSource(sourceCode),
                                            flags = mapFlags(flagBits),
                                            editCost = editCost,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
                lineStart = lineEnd + 1
            }
            return out
        }

        private fun parseAsciiInt(
            src: String,
            start: Int,
            end: Int,
        ): Int? {
            if (start >= end) return null
            var i = start
            var negative = false
            val first = src[i]
            if (first == '-') {
                negative = true
                i++
            } else if (first == '+') {
                i++
            }
            if (i >= end) return null
            var value = 0
            while (i < end) {
                val digit = src[i] - '0'
                if (digit !in 0..9) return null
                value = value * 10 + digit
                i++
            }
            return if (negative) -value else value
        }

        private fun mapSource(code: Int): CandidateSource =
            when (code) {
                0 -> CandidateSource.BASE_TRIE
                1 -> CandidateSource.NAMES_TRIE
                2 -> CandidateSource.PERSONAL
                3 -> CandidateSource.CONTRACTION
                4 -> CandidateSource.SPLIT
                5 -> CandidateSource.MERGE
                else -> CandidateSource.VERBATIM
            }

        private fun mapFlags(bits: Int): CandidateFlags =
            CandidateFlags(
                isVerbatim = (bits and (1 shl 0)) != 0,
                isExactMatchPromoted = (bits and (1 shl 1)) != 0,
                isKeypressCorrected = (bits and (1 shl 2)) != 0,
                isSpaceInferred = (bits and (1 shl 3)) != 0,
                isAutoCapitalized = (bits and (1 shl 4)) != 0,
                isRejectedVetoed = (bits and (1 shl 5)) != 0,
            )
    }
}
