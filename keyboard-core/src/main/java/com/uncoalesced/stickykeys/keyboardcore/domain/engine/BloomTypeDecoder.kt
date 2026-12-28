// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import java.nio.ByteBuffer
import kotlin.math.sqrt

private const val MAX_BLOOM_CANDIDATES = 5
private const val TOP_K_GEOMETRIC_RERANK = 16
private const val MAX_BLOOM_WORD_LEN = 24
private const val MAX_BLOOM_BEAM = 240
private const val REVERT_PENALTY_COST = 20.0f
private const val MAX_LM_BOOST_CREDIT = 3.0f
private const val MAX_TRIGRAM_BOOST_CREDIT = 3.5f
private const val MAX_START_DIST = 2.0f
private const val MAX_START_DIST_SQ = MAX_START_DIST * MAX_START_DIST
private const val MAX_STEP_DIST = 2.2f
private const val MAX_STEP_DIST_SQ = MAX_STEP_DIST * MAX_STEP_DIST

private data class BloomBeam(
    val offset: Int,
    val word: String,
    val pathSampleIndex: Int,
    val spatialEstimate: Float,
)

/**
 * Continuous spatial trajectory decoder for BloomType.
 *
 * Replaces discrete-key subsequence scanning with a continuous curve-to-polyline
 * trajectory aligner over multi-lexicon binary prefix tries and personal dictionaries.
 */
class BloomTypeDecoder(
    private val dictionary: () -> ByteBuffer?,
    namesDictionary: () -> ByteBuffer? = { null },
    private val languageModel: LanguageModel,
    private val revertHistory: BloomRevertHistory,
    private val profile: BloomSpatialProfile,
    private val personalWords: () -> List<Pair<String, Float>> = { emptyList() },
    private val trigramCache: BloomPersonalTrigramCache? = null,
) {
    private val namesDictionaryProvider = namesDictionary
    private val aligner = BloomTrajectoryAligner()

    /**
     * Decodes [trajectory] into ranked candidate words using two-stage SHARK² decoding:
     * 1. Collects geometric + frequency + revert scores into a top-K pool.
     * 2. Reranks the top-K geometric candidates using [languageModel] (static + recency-decayed
     *    personal bigrams) and recency-decayed [trigramCache] when context is provided.
     */
    fun decode(
        trajectory: BloomTrajectory,
        keyCentroids: (Char) -> Pair<Float, Float>?,
        previousWord: String? = null,
        twoWordsBack: String? = null,
    ): List<String> {
        if (!trajectory.isUsable) return emptyList()

        val geometricScores = mutableMapOf<String, Float>()

        // 1. Search personal and custom dictionary words
        val pWords = personalWords()
        if (pWords.isNotEmpty()) {
            val startX = trajectory.getX(0)
            val startY = trajectory.getY(0)
            for ((pWord, pScore) in pWords) {
                if (pWord.length < 2 || pWord.length > MAX_BLOOM_WORD_LEN) continue
                val firstChar = pWord[0]
                val nominal = keyCentroids(firstChar) ?: continue
                val adaptedX = profile.getAdaptedX(firstChar, nominal.first)
                val adaptedY = profile.getAdaptedY(firstChar, nominal.second)
                val dx = startX - adaptedX
                val dy = startY - adaptedY
                if (dx * dx + dy * dy > MAX_START_DIST_SQ) continue

                val spatialCost = aligner.scoreCandidate(trajectory, pWord, keyCentroids, profile)
                if (spatialCost != null) {
                    val freqScore = (pScore / 255.0f) * 1.5f
                    val revertPenalty =
                        if (revertHistory.isReverted(pWord)) REVERT_PENALTY_COST else 0f
                    val geomCost = spatialCost - freqScore + revertPenalty
                    val existing = geometricScores[pWord]
                    if (existing == null || geomCost < existing) {
                        geometricScores[pWord] = geomCost
                    }
                }
            }
        }

        // 2. Search base dictionary trie
        dictionary()?.let { buf ->
            searchTrie(
                buf = buf,
                trajectory = trajectory,
                keyCentroids = keyCentroids,
                geometricScores = geometricScores,
                isSupplemental = false,
            )
        }

        // 3. Search names / cultural dictionary trie if present
        namesDictionaryProvider()?.let { buf ->
            searchTrie(
                buf = buf,
                trajectory = trajectory,
                keyCentroids = keyCentroids,
                geometricScores = geometricScores,
                isSupplemental = true,
            )
        }

        if (geometricScores.isEmpty()) return emptyList()

        // Stage 2: Select top-K geometric candidates, then rerank with bigram + trigram cache LM
        val topK =
            geometricScores.entries
                .asSequence()
                .sortedBy { it.value }
                .take(TOP_K_GEOMETRIC_RERANK)
                .toList()

        return topK
            .map { (word, geomCost) ->
                val lmCredit = contextBoost(twoWordsBack, previousWord, word)
                word to (geomCost - lmCredit)
            }.sortedBy { it.second }
            .take(MAX_BLOOM_CANDIDATES)
            .map { it.first }
    }

    private fun searchTrie(
        buf: ByteBuffer,
        trajectory: BloomTrajectory,
        keyCentroids: (Char) -> Pair<Float, Float>?,
        geometricScores: MutableMap<String, Float>,
        isSupplemental: Boolean = false,
    ) {
        try {
            var frontier = listOf(BloomBeam(TRIE_ROOT_OFFSET, "", 0, 0f))
            var depth = 0
            val next = mutableListOf<BloomBeam>()

            while (frontier.isNotEmpty() && depth < MAX_BLOOM_WORD_LEN) {
                next.clear()
                for (beam in frontier) {
                    expandBeam(
                        buf = buf,
                        beam = beam,
                        trajectory = trajectory,
                        keyCentroids = keyCentroids,
                        geometricScores = geometricScores,
                        next = next,
                        isSupplemental = isSupplemental,
                    )
                }
                if (next.isEmpty()) break
                frontier =
                    if (next.size > MAX_BLOOM_BEAM) {
                        next.sortedBy { it.spatialEstimate }.take(MAX_BLOOM_BEAM)
                    } else {
                        ArrayList(next)
                    }
                depth++
            }
        } catch (e: Exception) {
            // Buffer safety: IME process must not crash on malformed offset
            runCatching {
                android.util.Log.w(
                    "BloomTypeDecoder",
                    "Trie search aborted: ${e.javaClass.simpleName}",
                )
            }
        }
    }

    private fun expandBeam(
        buf: ByteBuffer,
        beam: BloomBeam,
        trajectory: BloomTrajectory,
        keyCentroids: (Char) -> Pair<Float, Float>?,
        geometricScores: MutableMap<String, Float>,
        next: MutableList<BloomBeam>,
        isSupplemental: Boolean = false,
    ) {
        buf.position(beam.offset)
        val frequency = buf.get().toInt() and 0xFF
        val isTerminal = buf.get().toInt() and 0xFF
        val childCount = buf.get().toInt() and 0xFF

        // 1. Evaluate completed terminal word (pure geometric + prior cost; LM reranks top-K)
        val eligibleTerminal =
            isTerminal == 1 &&
                beam.word.length >= 2 &&
                (!isSupplemental || beam.word.length >= 4 || frequency >= 170)
        if (eligibleTerminal) {
            val spatialCost = aligner.scoreCandidate(trajectory, beam.word, keyCentroids, profile)
            if (spatialCost != null) {
                val freqScale = if (isSupplemental) 0.95f else 1.5f
                val sourcePenalty = if (isSupplemental) 0.55f else 0f
                val freqScore = (frequency / 255.0f) * freqScale
                val revertPenalty =
                    if (revertHistory.isReverted(beam.word)) {
                        REVERT_PENALTY_COST
                    } else {
                        0f
                    }

                val geomCost = spatialCost - freqScore + sourcePenalty + revertPenalty
                val existing = geometricScores[beam.word]
                if (existing == null || geomCost < existing) {
                    geometricScores[beam.word] = geomCost
                }
            }
        }

        if (childCount == 0) return

        // 2. Expand children along the trajectory without intermediate allocations
        val isRoot = beam.word.isEmpty()
        for (i in 0 until childCount) {
            val c1 = buf.get().toInt() and 0xFF
            val c2 = buf.get().toInt() and 0xFF
            val childChar = ((c1 shl 8) or c2).toChar()
            val childOffset = buf.getInt()

            val nominal = keyCentroids(childChar) ?: continue
            val adaptedX = profile.getAdaptedX(childChar, nominal.first)
            val adaptedY = profile.getAdaptedY(childChar, nominal.second)

            if (isRoot) {
                // First letter must anchor to the initial segment of the trajectory (s <= 3)
                var minDistSq = Float.MAX_VALUE
                var bestIdx = -1
                val maxStartSample = minOf(3, trajectory.count - 1)
                for (s in 0..maxStartSample) {
                    val dx = trajectory.getX(s) - adaptedX
                    val dy = trajectory.getY(s) - adaptedY
                    val dSq = dx * dx + dy * dy
                    if (dSq < minDistSq) {
                        minDistSq = dSq
                        bestIdx = s
                    }
                }

                if (minDistSq <= MAX_START_DIST_SQ && bestIdx >= 0) {
                    next.add(
                        BloomBeam(
                            offset = childOffset,
                            word = childChar.toString(),
                            pathSampleIndex = bestIdx,
                            spatialEstimate = sqrt(minDistSq) * 1.5f,
                        ),
                    )
                }
            } else {
                // Doubled letter stays on the same stroke point
                if (childChar == beam.word.last()) {
                    next.add(
                        BloomBeam(
                            offset = childOffset,
                            word = beam.word + childChar,
                            pathSampleIndex = beam.pathSampleIndex,
                            spatialEstimate = beam.spatialEstimate + 0.1f,
                        ),
                    )
                    continue
                }

                // Forward search along the trajectory (allow 1 sample rewind for corner jitter)
                var minDistSq = Float.MAX_VALUE
                var bestIdx = -1
                val searchStart = (beam.pathSampleIndex - 1).coerceAtLeast(0)

                for (s in searchStart until trajectory.count) {
                    val dx = trajectory.getX(s) - adaptedX
                    val dy = trajectory.getY(s) - adaptedY
                    val dSq = dx * dx + dy * dy
                    if (dSq < minDistSq) {
                        minDistSq = dSq
                        bestIdx = s
                    }
                }

                // Pruning: stroke must pass near the key and progress forward
                // bestIdx is never behind searchStart: the loop starts there.
                if (minDistSq <= MAX_STEP_DIST_SQ) {
                    next.add(
                        BloomBeam(
                            offset = childOffset,
                            word = beam.word + childChar,
                            pathSampleIndex = bestIdx,
                            spatialEstimate = beam.spatialEstimate + sqrt(minDistSq),
                        ),
                    )
                }
            }
        }
    }

    private fun contextBoost(
        twoWordsBack: String?,
        previousWord: String?,
        word: String,
    ): Float {
        if (previousWord.isNullOrBlank()) return 0f
        val bigramBoost = languageModel.boostFor(previousWord, word)
        val bigramCredit =
            if (bigramBoost > 0f) {
                (bigramBoost / MAX_LANGUAGE_MODEL_BOOST).coerceAtMost(1f) * MAX_LM_BOOST_CREDIT
            } else {
                0f
            }
        val trigramCredit =
            if (!twoWordsBack.isNullOrBlank() && trigramCache != null) {
                trigramCache.boostFor(twoWordsBack, previousWord, word) * MAX_TRIGRAM_BOOST_CREDIT
            } else {
                0f
            }
        return if (trigramCredit > 0f) {
            maxOf(bigramCredit, trigramCredit) + minOf(bigramCredit, trigramCredit) * 0.25f
        } else {
            bigramCredit
        }
    }
}
