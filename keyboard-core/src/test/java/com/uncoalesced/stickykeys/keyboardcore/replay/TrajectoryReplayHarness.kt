// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.replay

import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.CapitalizationHint
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.ContextSequence
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeGlideSample
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeInputHistory
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeMode
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeOptions
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeRequest
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeResponse
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeTapSample
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecoderEngine
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.PrivacyMode
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.VerbatimMode
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlidePoint
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.KeyProximity
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.TouchPoint
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.buildBloomTrajectory
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.buildGlideStroke
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.AutoCorrectPolicy
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PolicyContext
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PolicyDecision
import kotlin.system.measureNanoTime

/**
 * FluxBoard QWERTY key-grid geometry derived directly from [KeyProximity.positions].
 *
 * Keeps synthetic replay resolution aligned with the shipped layout proportions (row offsets
 * 0.0, 0.25, 0.75 in key-width units) without duplicating magic coordinate tables.
 */
object FluxBoardQwertyGeometry {
    private const val MAX_SNAP_DIST_SQ = 1.5f * 1.5f

    val positions: Map<Char, Pair<Float, Float>> get() = KeyProximity.positions

    /** Returns the nearest QWERTY key center to ([x], [y]) in key-width coordinates. */
    fun nearestKey(
        x: Float,
        y: Float,
    ): Char? {
        var bestChar: Char? = null
        var bestDistSq = MAX_SNAP_DIST_SQ
        for ((ch, pos) in positions) {
            val dx = x - pos.first
            val dy = y - pos.second
            val distSq = dx * dx + dy * dy
            if (distSq < bestDistSq) {
                bestDistSq = distSq
                bestChar = ch
            }
        }
        return bestChar
    }
}

/**
 * Headless coroutine replay runner executing JSON corpora against any [DecoderEngine] and
 * [AutoCorrectPolicy].
 *
 * Produces split (`tuning` vs `held_out`) and per-tag metrics with `measureNanoTime` latencies
 * so JVM (`KotlinBloomDecoderEngine`) and native Rust (`fluxboard-core`) results can be compared
 * directly on the same corpus files.
 */
class TrajectoryReplayHarness(
    private val engine: DecoderEngine,
    private val policy: AutoCorrectPolicy = AutoCorrectPolicy(),
    private val onLocaleSwitch: (suspend (String) -> Unit)? = null,
    private val onBloomSetup: (suspend (ReplayBloomSetup) -> Unit)? = null,
    private val onResetSession: (suspend () -> Unit)? = null,
) {
    /** Loads one or more classpath corpus resources from `src/test/resources/replay/`. */
    fun loadResourceCorpora(resourcePaths: List<String>): List<ReplayCorpus> =
        resourcePaths.map { path ->
            val stream =
                javaClass.classLoader?.getResourceAsStream(path)
                    ?: error("Replay corpus resource not found: $path")
            val json = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            ReplayCorpusCodec.parseCorpus(json)
        }

    /** Executes all cases across [corpora] and returns an aggregate [ReplayReport]. */
    suspend fun run(corpora: List<ReplayCorpus>): ReplayReport {
        val allCases = corpora.flatMap { it.cases }
        return runCases(allCases)
    }

    /** Executes an explicit list of [cases] sequentially with clean per-case isolation. */
    suspend fun runCases(cases: List<ReplayCase>): ReplayReport {
        val results = ArrayList<ReplayCaseResult>(cases.size)
        val invalidScoreCases = mutableListOf<String>()
        var activeLocale = ""

        cases.forEachIndexed { index, case ->
            if (case.localeTag != activeLocale) {
                onLocaleSwitch?.invoke(case.localeTag)
                activeLocale = case.localeTag
            }

            if (case.isBloomAdaptationCase) {
                onResetSession?.invoke()
                case.bloomSetup?.let { setup -> onBloomSetup?.invoke(setup) }
            }

            val request = buildDecodeRequest(requestId = index.toLong() + 1L, case = case)
            val policyContext =
                PolicyContext(
                    autoCorrectEnabled = true,
                    isSensitiveOrLiteral = false,
                    isRevertedVerbatim = false,
                    adaptiveThresholdOffset = 0f,
                    typedText = case.typedText,
                )

            lateinit var response: DecodeResponse
            lateinit var decision: PolicyDecision
            val elapsedNanos =
                measureNanoTime {
                    response = engine.decode(request)
                    decision = policy.evaluate(response, policyContext)
                }

            val hadInvalidScore =
                response.candidates.any { !it.score.isFinite() || !it.confidenceMargin.isFinite() }
            if (hadInvalidScore) {
                invalidScoreCases.add(case.id)
            }

            val topCandidates = response.candidates.map { it.text }
            val autoCommittedWord =
                when (val d = decision) {
                    is PolicyDecision.AutoCommit -> d.candidate.text
                    else -> null
                }
            val decisionType = decision::class.simpleName ?: "Unknown"

            val expected = case.expectedWord
            val top1Hit = topCandidates.firstOrNull()?.let { matchesExpected(it, expected) } == true
            val top3Hit = topCandidates.take(3).any { matchesExpected(it, expected) }

            val isFalsePositive =
                case.mode.equals("TAP", ignoreCase = true) &&
                    !case.expectAutoCommit &&
                    autoCommittedWord != null &&
                    !autoCommittedWord.equals(case.typedText, ignoreCase = true)

            val bloomPassed =
                if (!case.isBloomAdaptationCase) {
                    null
                } else if (case.expectAutoCommit) {
                    autoCommittedWord != null && matchesExpected(autoCommittedWord, expected)
                } else {
                    !isFalsePositive && top1Hit
                }

            results.add(
                ReplayCaseResult(
                    case = case,
                    topCandidates = topCandidates,
                    autoCommittedWord = autoCommittedWord,
                    policyDecisionType = decisionType,
                    top1Hit = top1Hit,
                    top3Hit = top3Hit,
                    isFalsePositive = isFalsePositive,
                    bloomPassed = bloomPassed,
                    elapsedMs = elapsedNanos / 1_000_000.0,
                    hadInvalidScore = hadInvalidScore,
                ),
            )

            if (case.isBloomAdaptationCase) {
                onResetSession?.invoke()
            }
        }

        val bySplit =
            results
                .groupBy { it.case.split }
                .mapValues { (_, slice) -> computeReplayMetrics(slice) }
        val byTag =
            results
                .flatMap { result ->
                    result.case.tags
                        .distinct()
                        .map { tag -> tag to result }
                }.groupBy({ it.first }, { it.second })
                .mapValues { (_, slice) -> computeReplayMetrics(slice) }

        return ReplayReport(
            engineId = engine.engineId,
            overall = computeReplayMetrics(results),
            bySplit = bySplit,
            byTag = byTag,
            results = results,
            invalidScoreCases = invalidScoreCases,
        )
    }

    private fun buildDecodeRequest(
        requestId: Long,
        case: ReplayCase,
    ): DecodeRequest {
        val decodeMode =
            when (case.mode) {
                "GLIDE" -> DecodeMode.GLIDE
                else -> DecodeMode.TAP
            }
        val history =
            when (decodeMode) {
                DecodeMode.TAP -> buildTapHistory(case.tapSamples)
                DecodeMode.GLIDE -> buildGlideHistory(case.glideSamples)
                else -> DecodeInputHistory()
            }
        val startsClause = case.previousWord == null
        val capHint =
            if (case.expectedWord.firstOrNull()?.isUpperCase() == true) {
                CapitalizationHint.SENTENCE
            } else {
                CapitalizationHint.NONE
            }
        return DecodeRequest(
            requestId = requestId,
            sessionId = 1,
            generation = requestId.toInt(),
            mode = decodeMode,
            typedText = case.typedText,
            context =
                ContextSequence(
                    previousWord = case.previousWord,
                    twoWordsBack = case.twoWordsBack,
                    atSentenceStart = startsClause,
                ),
            inputHistory = history,
            capitalizationHint = capHint,
            verbatimMode = VerbatimMode.DEFAULT,
            privacyMode = PrivacyMode.NORMAL,
            options =
                DecodeOptions(
                    maxCandidates = 3,
                    autoCorrectEnabled = true,
                    startsClause = startsClause,
                    localeTag = case.localeTag.replace('-', '_'),
                ),
        )
    }

    private fun buildTapHistory(samples: List<ReplayTapSample>): DecodeInputHistory {
        if (samples.isEmpty()) return DecodeInputHistory()
        val decodeTaps =
            samples.map { s ->
                DecodeTapSample(
                    char = s.char,
                    normalizedX = s.offsetX,
                    normalizedY = s.offsetY,
                    timestampMs = s.uptimeMs,
                )
            }
        val rawTouches =
            samples.map { s ->
                TouchPoint(
                    char = s.char,
                    normalizedX = s.offsetX,
                    normalizedY = s.offsetY,
                    timestamp = s.uptimeMs,
                )
            }
        return DecodeInputHistory(taps = decodeTaps, rawTouches = rawTouches)
    }

    private fun buildGlideHistory(samples: List<ReplayGlideSample>): DecodeInputHistory {
        if (samples.isEmpty()) return DecodeInputHistory()
        val decodeSamples =
            samples.map { s ->
                DecodeGlideSample(
                    x = s.x,
                    y = s.y,
                    timestampMs = s.uptimeMs,
                    keyChar = FluxBoardQwertyGeometry.nearestKey(s.x, s.y),
                )
            }
        val glidePoints =
            decodeSamples.map { s ->
                GlidePoint(x = s.x, y = s.y, key = s.keyChar)
            }
        val baseStroke = buildGlideStroke(glidePoints)
        val rawX = FloatArray(samples.size) { samples[it].x }
        val rawY = FloatArray(samples.size) { samples[it].y }
        val trajectory = buildBloomTrajectory(rawX, rawY, samples.size)
        val legacyStroke =
            GlideStroke(
                keys = baseStroke.keys,
                pivots = baseStroke.pivots,
                dwell = baseStroke.dwell,
                pivotStrength = baseStroke.pivotStrength,
                bloomTrajectory = trajectory,
                keyCentroids = FluxBoardQwertyGeometry.positions,
            )
        return DecodeInputHistory(
            glideSamples = decodeSamples,
            legacyStroke = legacyStroke,
        )
    }

    private fun matchesExpected(
        actual: String,
        expected: String,
    ): Boolean =
        if (expected.any { it.isUpperCase() }) {
            actual == expected
        } else {
            actual.equals(expected, ignoreCase = true)
        }
}
