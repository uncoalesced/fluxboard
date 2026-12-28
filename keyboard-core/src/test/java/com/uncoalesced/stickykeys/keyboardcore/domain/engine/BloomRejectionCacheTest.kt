// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.PersonalBigramDao
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.PersonalDictionaryDao
import com.uncoalesced.stickykeys.keyboardcore.data.local.entity.PersonalBigramEntity
import com.uncoalesced.stickykeys.keyboardcore.data.local.entity.PersonalWordEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.ArrayDeque

@OptIn(ExperimentalCoroutinesApi::class)
class BloomRejectionCacheTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var personalDao: TestRejectionPersonalDao
    private lateinit var bigramDao: TestRejectionBigramDao
    private lateinit var engine: PersonalLearningEngine

    @Before
    fun setUp() {
        BloomMemoryVault.forgetCachedState()
        SmartKeyHitbox.resetCentroids()
        personalDao = TestRejectionPersonalDao()
        bigramDao = TestRejectionBigramDao()
        engine =
            PersonalLearningEngine(
                personalDao = personalDao,
                personalBigramDao = bigramDao,
                lexicon = BloomPersonalLexicon(),
                bigramCache = BloomPersonalBigramCache(),
                scope = testScope,
            )
    }

    @Test
    fun oneTryRevert_updatesRejectionShieldAndBigramSynchronously() =
        testScope.runTest {
            val now = 1_700_000_000_000L
            engine.isLikelyCoreTypo = { it == "bhai" }

            // Seed a mistaken prior commit ("hello", "bye") and a quarantine strike on "bhai"
            engine.bigramCache.recordTransitionAt("hello", "bye", increment = 1, timestampMs = now)
            engine.onUnigramCommitted("bhai")
            assertEquals(0, engine.lexicon.countOf("bhai"))

            // Single revert must apply synchronously in L1 before any coroutine executes
            engine.onAutocorrectReverted(
                priorWord = "hello",
                twoWordsBack = "say",
                typed = "bhai",
                wrong = "bye",
                nowMs = now,
            )

            assertTrue(engine.rejectionCache.isRejected("bhai", "bye", now))
            assertTrue(engine.lexicon.isShielded("bhai"))
            assertEquals(
                BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD,
                engine.lexicon.countOf("bhai"),
            )
            assertEquals(0, engine.bigramCache.countFor("hello", "bye"))
            assertEquals(
                PersonalLearningEngine.OVERRIDE_BIGRAM_INCREMENT,
                engine.bigramCache.countFor("hello", "bhai"),
            )
            assertTrue(engine.trigramCache.boostFor("say", "hello", "bhai", now) > 0f)

            advanceUntilIdle()
            assertEquals(2, personalDao.getWord("bhai")?.frequency)
            assertEquals(2, bigramDao.getBigram("hello", "bhai")?.count)
            assertNull(bigramDao.getBigram("hello", "bye"))
        }

    @Test
    fun verbatimOverride_usesSameFastPath() =
        testScope.runTest {
            val now = 1_700_000_000_000L
            engine.onVerbatimOverride(
                priorWord = "hello",
                twoWordsBack = null,
                typed = "bhai",
                offeredCorrection = "bye",
                nowMs = now,
            )

            assertTrue(engine.rejectionCache.isRejected("bhai", "bye", now))
            assertTrue(engine.lexicon.isShielded("bhai"))
            assertEquals(2, engine.bigramCache.countFor("hello", "bhai"))

            advanceUntilIdle()
            assertEquals(2, personalDao.getWord("bhai")?.frequency)
            assertEquals(2, bigramDao.getBigram("hello", "bhai")?.count)
        }

    @Test
    fun dualContext_bhaiStaysAfterOneOverrideWhileOkayByeIsUnaffected() =
        testScope.runTest {
            val now = 1_700_000_000_000L
            val coreOnlyBytes =
                buildFlctTrie(
                    mapOf(
                        "hello" to 220,
                        "okay" to 210,
                        "bye" to 215,
                        "that" to 225,
                    ),
                )
            val coreBuf = ByteBuffer.wrap(coreOnlyBytes)

            val lm =
                object : LanguageModel {
                    override fun boostFor(
                        previousWord: String?,
                        candidate: String,
                    ): Float =
                        if (previousWord == null) {
                            0f
                        } else {
                            engine.bigramCache.boostFor(previousWord, candidate) *
                                MAX_LANGUAGE_MODEL_BOOST
                        }
                }
            val corrector =
                SpellingCorrector(
                    dictionary = { coreBuf.duplicate() },
                    languageModel = lm,
                    personalLexicon = engine.lexicon,
                    trigramCache = engine.trigramCache,
                    rejectionCache = engine.rejectionCache,
                )

            // Reject "bhai" -> "bye" directly via rejection cache alone (even before shield check)
            engine.rejectionCache.recordRejection("bhai", "bye", now)
            val vetoed =
                corrector.nearestWordWithCost(
                    normalized = "bhai",
                    previousWord = "hello",
                    rejectionCache = engine.rejectionCache,
                    nowMs = now,
                )
            assertNull("Rejected pair ('bhai', 'bye') must never auto-commit", vetoed)

            // Now apply full 1-try override
            engine.onVerbatimOverride("hello", null, "bhai", "bye", nowMs = now)
            engine.bigramCache.recordTransitionAt("okay", "bye", increment = 2, timestampMs = now)

            // Dual context: "hello bhai" keeps "bhai" and predicts "bhai" ahead of "bye"
            assertTrue(corrector.hasWord("bhai"))
            assertTrue(
                corrector.contextBoostFor(null, "hello", "bhai") >
                    corrector.contextBoostFor(null, "hello", "bye"),
            )

            // Dual context: "okay bye" stays completely unaffected
            assertFalse(engine.rejectionCache.isRejected("bye", "bye", now))
            assertFalse(engine.rejectionCache.isRejected("byw", "bye", now))
            assertEquals(0f, engine.rejectionCache.tapScorePenalty("bye", "bye", now), 0f)
            assertTrue(corrector.hasWord("bye"))
            assertTrue(corrector.contextBoostFor(null, "okay", "bye") > 0f)
            assertEquals(
                listOf("bye", "bhai"),
                corrector.rerankWithContext(listOf("bhai", "bye"), previousWord = "okay"),
            )
            assertEquals(
                listOf("bhai", "bye"),
                corrector.rerankWithContext(listOf("bye", "bhai"), previousWord = "hello"),
            )
        }

    @Test
    fun halfLifeDecay_andCap2000Eviction() {
        val cache = BloomRejectionCache(maxEntries = BloomRejectionCache.MAX_ENTRIES)
        val t0 = 1_700_000_000_000L
        val dayMs = 86_400_000L

        cache.recordRejection("bhai", "bye", nowMs = t0)
        assertEquals(1.0f, cache.effectiveCount("bhai", "bye", t0), 1e-4f)
        assertTrue(cache.isRejected("bhai", "bye", t0))

        // At 14-day half-life, weight halves to 0.5
        assertEquals(0.5f, cache.effectiveCount("bhai", "bye", t0 + 14 * dayMs), 1e-3f)
        assertTrue(cache.isRejected("bhai", "bye", t0 + 14 * dayMs))

        // Past 14 days, single rejection decays below active threshold
        assertTrue(cache.effectiveCount("bhai", "bye", t0 + 15 * dayMs) < 0.5f)
        assertFalse(cache.isRejected("bhai", "bye", t0 + 15 * dayMs))

        // High-count entry survives eviction when cap is exceeded
        cache.recordRejection("keep", "wrong", nowMs = t0)
        cache.recordRejection("keep", "wrong", nowMs = t0)
        cache.recordRejection("keep", "wrong", nowMs = t0)

        for (i in 0 until 2_050) {
            cache.recordRejection("typed$i", "wrong$i", nowMs = t0 + i * 1_000L)
        }

        assertEquals(BloomRejectionCache.MAX_ENTRIES, cache.size)
        assertTrue(
            "High-count entry must survive LRU/lowest-count eviction",
            cache.isRejected(
                "keep",
                "wrong",
                t0 + 2_050_000L,
            ),
        )
        assertFalse(
            "Oldest count=1 entry must be evicted",
            cache.isRejected(
                "typed0",
                "wrong0",
                t0 + 2_050_000L,
            ),
        )
        assertTrue(
            "Most recent entry must remain",
            cache.isRejected(
                "typed2049",
                "wrong2049",
                t0 + 2_050_000L,
            ),
        )
    }

    @Test
    fun passwordIncognitoAndDisabled_isolateReadsAndWrites() =
        testScope.runTest {
            val now = 1_700_000_000_000L
            engine.onAutocorrectReverted("hello", null, "bhai", "bye", nowMs = now)
            assertTrue(engine.isPairRejected("bhai", "bye", now))

            // Password / incognito blocks both reads and writes
            engine.isIncognitoOrPassword = true
            assertFalse(engine.isPairRejected("bhai", "bye", now))
            engine.onAutocorrectReverted("secret", null, "pwx", "put", nowMs = now)
            engine.onVerbatimOverride("pin", null, "xzy", "xy", nowMs = now)
            advanceUntilIdle()
            assertFalse(engine.rejectionCache.isRejected("pwx", "put", now))
            assertFalse(engine.rejectionCache.isRejected("xzy", "xy", now))
            assertEquals(0, engine.lexicon.countOf("pwx"))
            assertEquals(0, engine.bigramCache.countFor("secret", "pwx"))

            // Disabled learning blocks both reads and writes
            engine.isIncognitoOrPassword = false
            engine.isEnabled = false
            assertFalse(engine.isPairRejected("bhai", "bye", now))
            engine.onVerbatimOverride("hello", null, "nope", "hope", nowMs = now)
            advanceUntilIdle()
            assertFalse(engine.rejectionCache.isRejected("nope", "hope", now))

            // Clear all purges rejection cache as well
            engine.isEnabled = true
            engine.clearAll()
            assertEquals(0, engine.rejectionCache.size)
            assertFalse(engine.isPairRejected("bhai", "bye", now))
        }

    @Test
    fun vaultBackwardCompatibility_v1V2AndV3RoundTrip() {
        val vaultFile = File(tempFolder.root, "bloom_user_memory.bin")
        val now = System.currentTimeMillis()
        val glide = FloatArray(52) { 0.01f * it }
        val tap = FloatArray(52) { -0.01f * it }
        val variances = FloatArray(52) { if (it == 0) 0.42f else 0f }

        // 1. Legacy v1 vault loads cleanly with empty rejections
        writeRawVaultVersion(
            file = vaultFile,
            version = 1,
            glide = glide,
            tap = tap,
            unigrams = listOf(PersonalWordEntity("v1word", 3, now)),
            bigrams = emptyList(),
            variances = null,
            actAccept = 0,
            actRevert = 0,
            actOffset = 0f,
        )
        val loadedV1 = BloomMemoryVault.load(vaultFile)
        assertNotNull(loadedV1)
        assertEquals(listOf(PersonalWordEntity("v1word", 3, now)), loadedV1!!.unigrams)
        assertTrue(loadedV1.rejections.isEmpty())

        // 2. Existing v2 vault loads cleanly keeping 100% of learned memory and empty rejections
        writeRawVaultVersion(
            file = vaultFile,
            version = 2,
            glide = glide,
            tap = tap,
            unigrams = listOf(PersonalWordEntity("v2word", 4, now)),
            bigrams = listOf(PersonalBigramEntity("hey", "v2word", 2, now)),
            variances = variances,
            actAccept = 9,
            actRevert = 1,
            actOffset = 0.008f,
        )
        val loadedV2 = BloomMemoryVault.load(vaultFile)
        assertNotNull(loadedV2)
        assertEquals(listOf(PersonalWordEntity("v2word", 4, now)), loadedV2!!.unigrams)
        assertEquals(listOf(PersonalBigramEntity("hey", "v2word", 2, now)), loadedV2.bigrams)
        assertEquals(0.42f, loadedV2.tapVariances[0], 0f)
        assertEquals(9, loadedV2.actAcceptCount)
        assertEquals(1, loadedV2.actRevertCount)
        assertEquals(0.008f, loadedV2.adaptiveThresholdOffset, 1e-6f)
        assertTrue(loadedV2.rejections.isEmpty())

        // 3. v3 vault round-trips rejections and reconciles back into PersonalLearningEngine
        engine.rejectionCache.recordRejection("bhai", "bye", nowMs = now)
        BloomMemoryVault.saveCurrentState(
            vaultFile = vaultFile,
            learningEngine = engine,
            glideProfile = BloomSpatialProfile(),
        )

        val freshEngine =
            PersonalLearningEngine(
                personalDao = TestRejectionPersonalDao(),
                personalBigramDao = TestRejectionBigramDao(),
                scope = testScope,
            )
        BloomMemoryVault.reconcileAndSync(
            vaultFile = vaultFile,
            glideFile = null,
            tapFile = null,
            personalDao = TestRejectionPersonalDao(),
            personalBigramDao = TestRejectionBigramDao(),
            learningEngine = freshEngine,
            glideProfile = BloomSpatialProfile(),
        )

        assertTrue(freshEngine.rejectionCache.isRejected("bhai", "bye", now))
        assertEquals(1, freshEngine.rejectionCache.countFor("bhai", "bye"))
    }

    private fun writeRawVaultVersion(
        file: File,
        version: Int,
        glide: FloatArray,
        tap: FloatArray,
        unigrams: List<PersonalWordEntity>,
        bigrams: List<PersonalBigramEntity>,
        variances: FloatArray?,
        actAccept: Int,
        actRevert: Int,
        actOffset: Float,
    ) {
        val payload = ByteArrayOutputStream()
        val out = DataOutputStream(payload)
        glide.forEach { out.writeInt(java.lang.Float.floatToRawIntBits(it)) }
        tap.forEach { out.writeInt(java.lang.Float.floatToRawIntBits(it)) }
        out.writeInt(unigrams.size)
        unigrams.forEach {
            val b = it.word.toByteArray(Charsets.UTF_8)
            out.writeShort(b.size)
            out.write(b)
            out.writeInt(it.frequency)
            out.writeLong(it.lastUsedTimestamp)
        }
        out.writeInt(bigrams.size)
        bigrams.forEach {
            val pb = it.previousWord.toByteArray(Charsets.UTF_8)
            val nb = it.nextWord.toByteArray(Charsets.UTF_8)
            out.writeShort(pb.size)
            out.write(pb)
            out.writeShort(nb.size)
            out.write(nb)
            out.writeInt(it.count)
            out.writeLong(it.lastUsedTimestamp)
        }
        if (version >= 2 && variances != null) {
            variances.forEach { out.writeInt(java.lang.Float.floatToRawIntBits(it)) }
            out.writeInt(actAccept)
            out.writeInt(actRevert)
            out.writeInt(java.lang.Float.floatToRawIntBits(actOffset))
        }
        out.flush()
        val bytes = payload.toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val buf = ByteBuffer.allocate(8 + bytes.size + 32).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0x424D454D)
        buf.putInt(version)
        buf.put(bytes)
        buf.put(digest)
        file.writeBytes(buf.array())
    }

    private fun buildFlctTrie(words: Map<String, Int>): ByteArray {
        class Node {
            val children = sortedMapOf<Char, Node>()
            var freq = 0
            var isTerminal = false
            var offset = 0
        }

        val root = Node()
        for ((word, freq) in words) {
            var cur = root
            for (ch in word) {
                cur = cur.children.getOrPut(ch) { Node() }
            }
            cur.isTerminal = true
            cur.freq = maxOf(cur.freq, freq)
        }

        val nodes = mutableListOf<Node>()
        val queue = ArrayDeque<Node>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            nodes.add(n)
            for (child in n.children.values) queue.add(child)
        }

        var off = 4
        for (n in nodes) {
            n.offset = off
            off += 3 + n.children.size * 6
        }

        val buf = ByteBuffer.allocate(off).order(ByteOrder.BIG_ENDIAN)
        buf.put("FLCT".toByteArray(Charsets.US_ASCII))
        for (n in nodes) {
            buf.put(n.freq.toByte())
            buf.put((if (n.isTerminal) 1 else 0).toByte())
            buf.put(n.children.size.toByte())
            for ((ch, child) in n.children) {
                buf.putShort(ch.code.toShort())
                buf.putInt(child.offset)
            }
        }
        return buf.array()
    }
}

private class TestRejectionPersonalDao : PersonalDictionaryDao {
    private val storage = mutableMapOf<String, PersonalWordEntity>()

    override fun getSuggestionsForPrefix(
        prefix: String,
        limit: Int,
    ): List<PersonalWordEntity> =
        storage.values
            .filter { it.word.startsWith(prefix) }
            .sortedByDescending { it.frequency }
            .take(limit)

    override fun getFrequentWords(
        minFrequency: Int,
        limit: Int,
    ): List<PersonalWordEntity> =
        storage.values
            .filter { it.frequency >= minFrequency }
            .sortedByDescending { it.frequency }
            .take(limit)

    override fun getWord(word: String): PersonalWordEntity? = storage[word]

    override fun insertOrUpdate(word: PersonalWordEntity) {
        storage[word.word] = word
    }

    override fun getAll(limit: Int): List<PersonalWordEntity> =
        storage.values.sortedByDescending { it.frequency }.take(limit)

    override fun deleteWord(word: String): Int = if (storage.remove(word) != null) 1 else 0

    override fun pruneOldEntries(cutoffTimestamp: Long): Int = 0

    override fun halveIdleEntries(
        cutoffTimestamp: Long,
        now: Long,
    ): Int = 0

    override fun clear(): Int {
        val count = storage.size
        storage.clear()
        return count
    }
}

private class TestRejectionBigramDao : PersonalBigramDao {
    private val storage = mutableMapOf<Pair<String, String>, PersonalBigramEntity>()

    override fun getFollowers(
        previousWord: String,
        limit: Int,
    ): List<PersonalBigramEntity> =
        storage.values
            .filter { it.previousWord == previousWord }
            .sortedByDescending { it.count }
            .take(limit)

    override fun getAllRecent(limit: Int): List<PersonalBigramEntity> =
        storage.values.sortedByDescending { it.lastUsedTimestamp }.take(limit)

    override fun getBigram(
        prev: String,
        next: String,
    ): PersonalBigramEntity? = storage[prev to next]

    override fun upsertBigram(bigram: PersonalBigramEntity) {
        storage[bigram.previousWord to bigram.nextWord] = bigram
    }

    override fun incrementBigram(
        prev: String,
        next: String,
        timestamp: Long,
    ): Int {
        val existing = storage[prev to next] ?: return 0
        storage[prev to next] =
            existing.copy(count = existing.count + 1, lastUsedTimestamp = timestamp)
        return 1
    }

    override fun deleteBigram(
        prev: String,
        next: String,
    ): Int = if (storage.remove(prev to next) != null) 1 else 0

    override fun pruneOldEntries(cutoffTimestamp: Long): Int = 0

    override fun clearAll(): Int {
        val count = storage.size
        storage.clear()
        return count
    }
}
