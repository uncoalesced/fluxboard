// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class CleanRoomEngineUpgradesTest {
    private val dictionary: ByteBuffer =
        ByteBuffer.wrap(File("src/main/assets/base_dict.bin").readBytes())

    private val qwertyCentroids: Map<Char, Pair<Float, Float>> =
        mapOf(
            'q' to Pair(0.5f, 0.5f),
            'w' to Pair(1.5f, 0.5f),
            'e' to Pair(2.5f, 0.5f),
            'r' to Pair(3.5f, 0.5f),
            't' to Pair(4.5f, 0.5f),
            'y' to Pair(5.5f, 0.5f),
            'u' to Pair(6.5f, 0.5f),
            'i' to Pair(7.5f, 0.5f),
            'o' to Pair(8.5f, 0.5f),
            'p' to Pair(9.5f, 0.5f),
            'a' to Pair(0.8f, 1.5f),
            's' to Pair(1.8f, 1.5f),
            'd' to Pair(2.8f, 1.5f),
            'f' to Pair(3.8f, 1.5f),
            'g' to Pair(4.8f, 1.5f),
            'h' to Pair(5.8f, 1.5f),
            'j' to Pair(6.8f, 1.5f),
            'k' to Pair(7.8f, 1.5f),
            'l' to Pair(8.8f, 1.5f),
            'z' to Pair(1.2f, 2.5f),
            'x' to Pair(2.2f, 2.5f),
            'c' to Pair(3.2f, 2.5f),
            'v' to Pair(4.2f, 2.5f),
            'b' to Pair(5.2f, 2.5f),
            'n' to Pair(6.2f, 2.5f),
            'm' to Pair(7.2f, 2.5f),
        )

    private fun centroidLookup(c: Char): Pair<Float, Float>? = qwertyCentroids[c.lowercaseChar()]

    @Before
    fun setUp() {
        SmartKeyHitbox.resetCentroids()
    }

    @After
    fun tearDown() {
        SmartKeyHitbox.resetCentroids()
    }

    // (a) Adaptive 2D Gaussian touch model & noisy-channel scoring

    @Test
    fun `gaussian effective variance falls back until MIN_GAUSSIAN_SAMPLES taps`() {
        val defaultVar = SmartKeyHitbox.DEFAULT_VAR to SmartKeyHitbox.DEFAULT_VAR
        repeat(SmartKeyHitbox.MIN_GAUSSIAN_SAMPLES - 1) {
            SmartKeyHitbox.adaptCentroid('p', 0.3f, 0.0f)
        }
        assertEquals(SmartKeyHitbox.MIN_GAUSSIAN_SAMPLES - 1, SmartKeyHitbox.getSampleCount('p'))
        assertEquals(defaultVar, SmartKeyHitbox.effectiveVariance('p'))

        // Once the threshold is reached, effectiveVariance adapts cleanly inside bounds.
        SmartKeyHitbox.adaptCentroid('p', 0.3f, 0.0f)
        assertEquals(SmartKeyHitbox.MIN_GAUSSIAN_SAMPLES, SmartKeyHitbox.getSampleCount('p'))
        val (vx, vy) = SmartKeyHitbox.effectiveVariance('p')
        assertTrue(
            "Expected vx in [MIN_VAR, MAX_VAR], got $vx",
            vx in SmartKeyHitbox.MIN_VAR..SmartKeyHitbox.MAX_VAR,
        )
        assertTrue(
            "Expected vy tightened below default after zero-Y taps",
            vy < SmartKeyHitbox.DEFAULT_VAR,
        )
    }

    @Test
    fun `adaptive 2D Gaussian centroid shift improves noisy-channel log-likelihood`() {
        val shiftedTap = TouchPoint('o', normalizedX = 0.25f, normalizedY = -0.10f)
        val beforeShift = SmartKeyHitbox.gaussianLogLikelihood(shiftedTap, 'o')

        repeat(25) {
            SmartKeyHitbox.adaptCentroid('o', 0.25f, -0.10f)
        }

        val afterShift = SmartKeyHitbox.gaussianLogLikelihood(shiftedTap, 'o')
        assertTrue(
            "Adapted centroid should raise log-likelihood ($beforeShift -> $afterShift)",
            afterShift > beforeShift,
        )
    }

    // (b) Recency-decayed personal trigram & bigram cache LM

    @Test
    fun `recency-decayed trigram cache ranks recent phrase above stale phrase`() {
        val dayMs = 86_400_000L
        val now = 1_800_000_000_000L
        val trigrams = BloomPersonalTrigramCache()

        // Old phrase used 45 days ago twice
        trigrams.recordTransition("see", "you", "later", timestampMs = now - 45L * dayMs)
        trigrams.recordTransition("see", "you", "later", timestampMs = now - 45L * dayMs)

        // Fresh phrase used today once
        trigrams.recordTransition("see", "you", "soon", timestampMs = now)

        val oldBoost = trigrams.boostFor("see", "you", "later", nowMs = now)
        val freshBoost = trigrams.boostFor("see", "you", "soon", nowMs = now)
        assertTrue(
            "Expected fresh trigram ($freshBoost) to outrank stale trigram ($oldBoost)",
            freshBoost > oldBoost,
        )

        val ranked = trigrams.followersOf("see", "you", limit = 2, nowMs = now)
        assertEquals(listOf("soon", "later"), ranked)
    }

    @Test
    fun `recency-decayed bigram cache effectiveFollowersOf promotes recent continuation`() {
        val dayMs = 86_400_000L
        val now = 1_800_000_000_000L
        val bigrams = BloomPersonalBigramCache()

        bigrams.recordTransitionAt(
            "good",
            "evening",
            increment = 2,
            timestampMs = now - 60L * dayMs,
        )
        bigrams.recordTransitionAt("good", "morning", increment = 2, timestampMs = now)

        val ranked = bigrams.effectiveFollowersOf("good", limit = 2, minCount = 1, nowMs = now)
        assertEquals("morning", ranked.first().first)
        assertTrue(ranked[0].second > ranked[1].second)
    }

    // (c) Space-boundary split/merge recovery & context-aware reranking

    @Test
    fun `space-boundary split recovers omitted spaces without splitting valid words`() {
        val corrector =
            SpellingCorrector(
                dictionary = { dictionary.duplicate() },
                languageModel = FakeLanguageModel(),
            )

        assertEquals("the cat", corrector.splitOnOmittedSpace("thecat"))
        assertEquals("in the", corrector.splitOnOmittedSpace("inthe"))
        assertEquals("don't know", corrector.splitOnOmittedSpace("dontknow"))
        assertNull("Valid word must never be split", corrector.splitOnOmittedSpace("together"))
    }

    @Test
    fun `space-boundary merge helper recovers stray single consonant before word`() {
        val corrector =
            SpellingCorrector(
                dictionary = { dictionary.duplicate() },
                languageModel = FakeLanguageModel(),
            )

        assertEquals("the", corrector.checkMergeWithPrevious("t", "he"))
        assertNull("Article 'a' must never merge", corrector.checkMergeWithPrevious("a", "lot"))
        assertNull("Pronoun 'i' must never merge", corrector.checkMergeWithPrevious("i", "n"))
    }

    @Test
    fun `context reranking uses prev1 and prev2 to disambiguate close word pairs`() {
        val trigrams = BloomPersonalTrigramCache()
        repeat(3) {
            trigrams.recordTransition("fill", "out", "form")
            trigrams.recordTransition("away", "from", "there")
        }
        val corrector =
            SpellingCorrector(
                dictionary = { dictionary.duplicate() },
                languageModel = FakeLanguageModel(),
                trigramCache = trigrams,
            )

        val formRanked =
            corrector.rerankWithContext(
                candidates = listOf("from", "form"),
                previousWord = "out",
                twoWordsBack = "fill",
            )
        assertEquals("form", formRanked.first())

        val theirRanked =
            corrector.rerankWithContext(
                candidates = listOf("there", "their"),
                previousWord = "from",
                twoWordsBack = "away",
            )
        assertEquals("there", theirRanked.first())
    }

    // (d) SHARK2 dual-channel weighting, soft endpoints, and top-K LM rerank

    @Test
    fun `shark2 weights shift smoothly from location to shape as word length grows`() {
        val (shortLoc, shortShape) = BloomTrajectoryAligner.shark2WeightsForLength(3)
        val (midLoc, midShape) = BloomTrajectoryAligner.shark2WeightsForLength(5)
        val (longLoc, longShape) = BloomTrajectoryAligner.shark2WeightsForLength(8)

        assertEquals(1.0f, shortLoc + shortShape, 1e-5f)
        assertEquals(1.0f, midLoc + midShape, 1e-5f)
        assertEquals(1.0f, longLoc + longShape, 1e-5f)

        assertTrue("Short words must be location-dominated", shortLoc > shortShape)
        assertTrue("Shape weight must increase from short to medium", midShape > shortShape)
        assertTrue("Shape weight must increase from medium to long", longShape > midShape)
    }

    @Test
    fun `soft endpoint tolerance allows adjacent neighboring key touchdown and liftoff`() {
        val aligner = BloomTrajectoryAligner()
        val profile = BloomSpatialProfile()
        // Swipe intended for "to": T(4.5,0.5) -> O(8.5,0.5),
        // but touchdown slips 1.0 key width left near R(3.5,0.5) and liftoff slips near P(9.5,0.5)
        val rawX = floatArrayOf(3.5f, 5.5f, 7.5f, 9.5f)
        val rawY = floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f)
        val trajectory = buildBloomTrajectory(rawX, rawY, rawX.size, 48)

        val score = aligner.scoreCandidate(trajectory, "to", ::centroidLookup, profile)
        assertNotNull("Soft +/-1 key tolerance must not prune 'to'", score)
    }

    @Test
    fun `bloom type decoder reranks top-K geometric candidates using trigram cache LM`() {
        val trigrams = BloomPersonalTrigramCache()
        repeat(4) { trigrams.recordTransition("go", "home", "too") }

        val decoder =
            BloomTypeDecoder(
                dictionary = { dictionary.duplicate() },
                languageModel = FakeLanguageModel(),
                revertHistory = BloomRevertHistory(),
                profile = BloomSpatialProfile(),
                trigramCache = trigrams,
            )

        // Straight swipe T -> O matches both "to" and "too" geometrically
        val rawX = floatArrayOf(4.5f, 5.5f, 6.5f, 7.5f, 8.5f)
        val rawY = floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f, 0.5f)
        val trajectory = buildBloomTrajectory(rawX, rawY, rawX.size, 48)

        val withoutContext = decoder.decode(trajectory, ::centroidLookup)
        assertEquals("to", withoutContext.firstOrNull())

        val withTrigram =
            decoder.decode(
                trajectory = trajectory,
                keyCentroids = ::centroidLookup,
                previousWord = "home",
                twoWordsBack = "go",
            )
        assertEquals(
            "Expected trigram cache to promote 'too' in top-K rerank: $withTrigram",
            "too",
            withTrigram.firstOrNull(),
        )
    }
}
