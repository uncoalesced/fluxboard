// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.replay

import java.util.Locale
import kotlin.math.ceil

/**
 * Prior override or revert action executed before evaluating a Bloom adaptation replay case.
 */
data class ReplayBloomSetup(
    val action: String,
    val previousWord: String?,
    val twoWordsBack: String?,
    val typedWord: String,
    val rejectedCorrection: String,
)

/** One synthetic or recorded tap sample aligned to a FluxBoard key center. */
data class ReplayTapSample(
    val char: Char,
    val offsetX: Float,
    val offsetY: Float,
    val uptimeMs: Long,
)

/** One synthetic or recorded glide sample in FluxBoard key-width coordinates. */
data class ReplayGlideSample(
    val x: Float,
    val y: Float,
    val uptimeMs: Long,
)

/**
 * Engine-agnostic replay test case shared identically between JVM (`ReplayRegressionTest`)
 * and future Rust (`cargo test`) regression runners.
 */
data class ReplayCase(
    val id: String,
    val split: String,
    val mode: String,
    val localeTag: String,
    val previousWord: String? = null,
    val twoWordsBack: String? = null,
    val typedText: String = "",
    val expectedWord: String,
    val expectAutoCommit: Boolean,
    val isBloomAdaptationCase: Boolean = false,
    val bloomSetup: ReplayBloomSetup? = null,
    val tapSamples: List<ReplayTapSample> = emptyList(),
    val glideSamples: List<ReplayGlideSample> = emptyList(),
    val tags: List<String> = emptyList(),
)

/** Container for a versioned JSON replay corpus file. */
data class ReplayCorpus(
    val schemaVersion: Int,
    val corpusName: String,
    val cases: List<ReplayCase>,
)

/** Per-case execution outcome produced by [TrajectoryReplayHarness]. */
data class ReplayCaseResult(
    val case: ReplayCase,
    val topCandidates: List<String>,
    val autoCommittedWord: String?,
    val policyDecisionType: String,
    val top1Hit: Boolean,
    val top3Hit: Boolean,
    val isFalsePositive: Boolean,
    val bloomPassed: Boolean?,
    val elapsedMs: Double,
    val hadInvalidScore: Boolean,
)

/** Aggregate accuracy, adaptation, and latency metrics over a slice of replay cases. */
data class ReplayMetrics(
    val total: Int,
    val top1Hits: Int,
    val top3Hits: Int,
    val autoCommitCount: Int,
    val autoCorrectFalsePositives: Int,
    val bloomAdaptationPasses: Int,
    val bloomAdaptationTotal: Int,
    val p50TapMs: Double,
    val p95TapMs: Double,
    val p99TapMs: Double,
    val p50GlideMs: Double,
    val p95GlideMs: Double,
    val p99GlideMs: Double,
) {
    val top1Rate: Double get() = if (total == 0) 0.0 else top1Hits.toDouble() / total
    val top3Rate: Double get() = if (total == 0) 0.0 else top3Hits.toDouble() / total
    val fpr: Double
        get() = if (total == 0) 0.0 else autoCorrectFalsePositives.toDouble() / total
    val bloomPassRate: Double
        get() =
            if (bloomAdaptationTotal == 0) {
                0.0
            } else {
                bloomAdaptationPasses.toDouble() / bloomAdaptationTotal
            }
}

/** Full report emitted by [TrajectoryReplayHarness], split by overall, split, and tag. */
data class ReplayReport(
    val engineId: String,
    val overall: ReplayMetrics,
    val bySplit: Map<String, ReplayMetrics>,
    val byTag: Map<String, ReplayMetrics>,
    val results: List<ReplayCaseResult>,
    val invalidScoreCases: List<String>,
) {
    /** Renders a plain ASCII summary table suitable for JVM vs Rust side-by-side comparison. */
    fun formatTable(): String {
        val sb = StringBuilder()
        sb.appendLine("=== TrajectoryReplayHarness Report [$engineId] ===")
        sb.appendLine(
            String.format(
                Locale.US,
                "%-20s %5s %7s %7s %7s %6s %7s %7s %7s %7s %7s %7s",
                "slice",
                "n",
                "top1",
                "top3",
                "fpr",
                "bloom",
                "tapP50",
                "tapP95",
                "tapP99",
                "gldP50",
                "gldP95",
                "gldP99",
            ),
        )
        sb.appendLine("-".repeat(104))
        sb.appendLine(formatRow("overall", overall))
        bySplit.toSortedMap().forEach { (split, metrics) ->
            sb.appendLine(formatRow("split:$split", metrics))
        }
        byTag.toSortedMap().forEach { (tag, metrics) ->
            sb.appendLine(formatRow("tag:$tag", metrics))
        }
        if (invalidScoreCases.isNotEmpty()) {
            sb.appendLine("invalid_scores=${invalidScoreCases.joinToString(",")}")
        }
        return sb.toString()
    }

    private fun formatRow(
        label: String,
        m: ReplayMetrics,
    ): String {
        val bloomText =
            if (m.bloomAdaptationTotal == 0) {
                "-"
            } else {
                "${m.bloomAdaptationPasses}/${m.bloomAdaptationTotal}"
            }
        return String.format(
            Locale.US,
            "%-20s %5d %6.1f%% %6.1f%% %6.1f%% %6s %6.2fms %6.2fms %6.2fms %6.2fms %6.2fms %6.2fms",
            label.take(20),
            m.total,
            m.top1Rate * 100.0,
            m.top3Rate * 100.0,
            m.fpr * 100.0,
            bloomText,
            m.p50TapMs,
            m.p95TapMs,
            m.p99TapMs,
            m.p50GlideMs,
            m.p95GlideMs,
            m.p99GlideMs,
        )
    }
}

/** Computes aggregate [ReplayMetrics] over [results]. */
fun computeReplayMetrics(results: List<ReplayCaseResult>): ReplayMetrics {
    val tapLatencies = results.filter { it.case.mode == "TAP" }.map { it.elapsedMs }.sorted()
    val glideLatencies = results.filter { it.case.mode == "GLIDE" }.map { it.elapsedMs }.sorted()
    val bloomResults = results.filter { it.case.isBloomAdaptationCase }
    return ReplayMetrics(
        total = results.size,
        top1Hits = results.count { it.top1Hit },
        top3Hits = results.count { it.top3Hit },
        autoCommitCount = results.count { it.autoCommittedWord != null },
        autoCorrectFalsePositives = results.count { it.isFalsePositive },
        bloomAdaptationPasses = bloomResults.count { it.bloomPassed == true },
        bloomAdaptationTotal = bloomResults.size,
        p50TapMs = percentile(tapLatencies, 0.50),
        p95TapMs = percentile(tapLatencies, 0.95),
        p99TapMs = percentile(tapLatencies, 0.99),
        p50GlideMs = percentile(glideLatencies, 0.50),
        p95GlideMs = percentile(glideLatencies, 0.95),
        p99GlideMs = percentile(glideLatencies, 0.99),
    )
}

/** Nearest-rank percentile over a pre-sorted list of millisecond samples. */
internal fun percentile(
    sorted: List<Double>,
    q: Double,
): Double {
    if (sorted.isEmpty()) return 0.0
    val clamped = q.coerceIn(0.0, 1.0)
    val rank = ceil(clamped * sorted.size).toInt().coerceIn(1, sorted.size)
    return sorted[rank - 1]
}

/**
 * Dependency-free JSON codec for [ReplayCorpus] files.
 *
 * Avoids relying on Android's `org.json` stubs so the same harness runs identically under
 * Robolectric and plain JVM tests without adding any Gradle dependency.
 */
object ReplayCorpusCodec {
    fun parseCorpus(json: String): ReplayCorpus {
        val root = JsonReader(json).parseObject()
        val schemaVersion = root.reqInt("schemaVersion")
        val corpusName = root.reqString("corpusName")
        val casesRaw = root.reqArray("cases")
        val cases = casesRaw.map { parseCase(it.asObject()) }
        return ReplayCorpus(
            schemaVersion = schemaVersion,
            corpusName = corpusName,
            cases = cases,
        )
    }

    private fun parseCase(obj: Map<String, Any?>): ReplayCase {
        val id = obj.reqString("id")
        val split = obj.reqString("split")
        require(split == "tuning" || split == "held_out") {
            "Case '$id' has invalid split '$split' (expected 'tuning' or 'held_out')"
        }
        val mode = obj.reqString("mode")
        require(mode == "TAP" || mode == "GLIDE") {
            "Case '$id' has invalid mode '$mode' (expected 'TAP' or 'GLIDE')"
        }
        return ReplayCase(
            id = id,
            split = split,
            mode = mode,
            localeTag = obj.optString("localeTag") ?: "en-US",
            previousWord = obj.optString("previousWord"),
            twoWordsBack = obj.optString("twoWordsBack"),
            typedText = obj.optString("typedText") ?: "",
            expectedWord = obj.reqString("expectedWord"),
            expectAutoCommit = obj.optBool("expectAutoCommit") ?: false,
            isBloomAdaptationCase = obj.optBool("isBloomAdaptationCase") ?: false,
            bloomSetup = obj.optObject("bloomSetup")?.let(::parseBloomSetup),
            tapSamples =
                obj.optArray("tapSamples")?.map { parseTapSample(it.asObject()) }.orEmpty(),
            glideSamples =
                obj.optArray("glideSamples")?.map { parseGlideSample(it.asObject()) }.orEmpty(),
            tags = obj.optArray("tags")?.map { it.asString() }.orEmpty(),
        )
    }

    private fun parseBloomSetup(obj: Map<String, Any?>): ReplayBloomSetup =
        ReplayBloomSetup(
            action = obj.reqString("action"),
            previousWord = obj.optString("previousWord"),
            twoWordsBack = obj.optString("twoWordsBack"),
            typedWord = obj.reqString("typedWord"),
            rejectedCorrection = obj.reqString("rejectedCorrection"),
        )

    private fun parseTapSample(obj: Map<String, Any?>): ReplayTapSample {
        val ch = obj.reqString("char")
        require(ch.length == 1) { "tapSample.char must be a single character, got '$ch'" }
        return ReplayTapSample(
            char = ch[0],
            offsetX = obj.reqDouble("offsetX").toFloat(),
            offsetY = obj.reqDouble("offsetY").toFloat(),
            uptimeMs = obj.reqLong("uptimeMs"),
        )
    }

    private fun parseGlideSample(obj: Map<String, Any?>): ReplayGlideSample =
        ReplayGlideSample(
            x = obj.reqDouble("x").toFloat(),
            y = obj.reqDouble("y").toFloat(),
            uptimeMs = obj.reqLong("uptimeMs"),
        )

    @Suppress("UNCHECKED_CAST")
    private fun Any?.asObject(): Map<String, Any?> =
        this as? Map<String, Any?> ?: error("Expected JSON object, got $this")

    private fun Any?.asString(): String =
        this as? String ?: error("Expected JSON string, got $this")

    private fun Map<String, Any?>.reqString(key: String): String =
        this[key] as? String ?: error("Missing or non-string field '$key'")

    private fun Map<String, Any?>.optString(key: String): String? =
        when (val value = this[key]) {
            null -> null
            is String -> value
            else -> error("Field '$key' must be string or null")
        }

    private fun Map<String, Any?>.optBool(key: String): Boolean? =
        when (val value = this[key]) {
            null -> null
            is Boolean -> value
            else -> error("Field '$key' must be boolean or null")
        }

    private fun Map<String, Any?>.reqInt(key: String): Int =
        (this[key] as? Number)?.toInt() ?: error("Missing or non-numeric field '$key'")

    private fun Map<String, Any?>.reqLong(key: String): Long =
        (this[key] as? Number)?.toLong() ?: error("Missing or non-numeric field '$key'")

    private fun Map<String, Any?>.reqDouble(key: String): Double =
        (this[key] as? Number)?.toDouble() ?: error("Missing or non-numeric field '$key'")

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.reqArray(key: String): List<Any?> =
        this[key] as? List<Any?> ?: error("Missing or non-array field '$key'")

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.optArray(key: String): List<Any?>? =
        when (val value = this[key]) {
            null -> null
            is List<*> -> value
            else -> error("Field '$key' must be array or null")
        }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.optObject(key: String): Map<String, Any?>? =
        when (val value = this[key]) {
            null -> null
            is Map<*, *> -> value as Map<String, Any?>
            else -> error("Field '$key' must be object or null")
        }
}

/** Minimal strict RFC 8259 recursive-descent JSON reader. */
private class JsonReader(
    private val input: String,
) {
    private var pos = 0

    fun parseObject(): Map<String, Any?> {
        skipWhitespace()
        expect('{')
        val map = linkedMapOf<String, Any?>()
        skipWhitespace()
        if (peek() == '}') {
            pos++
            return map
        }
        while (true) {
            skipWhitespace()
            val key = parseString()
            skipWhitespace()
            expect(':')
            val value = parseValue()
            map[key] = value
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                '}' -> {
                    pos++
                    return map
                }
                else -> error("Expected ',' or '}' at index $pos")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        expect('[')
        val list = mutableListOf<Any?>()
        skipWhitespace()
        if (peek() == ']') {
            pos++
            return list
        }
        while (true) {
            list.add(parseValue())
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                ']' -> {
                    pos++
                    return list
                }
                else -> error("Expected ',' or ']' at index $pos")
            }
        }
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        return when (val c = peek()) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            '-', in '0'..'9' -> parseNumber()
            else -> error("Unexpected character '$c' at index $pos")
        }
    }

    private fun parseString(): String {
        expect('"')
        val sb = StringBuilder()
        while (pos < input.length) {
            val c = input[pos++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= input.length) error("Unterminated escape at index $pos")
                    val esc = input[pos++]
                    when (esc) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            val end = pos + 4
                            if (end > input.length) error("Invalid unicode escape at index $pos")
                            val code = input.substring(pos, end).toInt(16)
                            sb.append(code.toChar())
                            pos = end
                        }
                        else -> error("Unknown escape '\\$esc' at index $pos")
                    }
                }
                else -> sb.append(c)
            }
        }
        error("Unterminated string literal")
    }

    private fun parseNumber(): Number {
        val start = pos
        if (peek() == '-') pos++
        while (pos < input.length && input[pos] in '0'..'9') pos++
        var isFloat = false
        if (pos < input.length && input[pos] == '.') {
            isFloat = true
            pos++
            while (pos < input.length && input[pos] in '0'..'9') pos++
        }
        if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
            isFloat = true
            pos++
            if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) pos++
            while (pos < input.length && input[pos] in '0'..'9') pos++
        }
        val token = input.substring(start, pos)
        return if (isFloat) token.toDouble() else token.toLong()
    }

    private fun parseLiteral(
        literal: String,
        value: Any?,
    ): Any? {
        if (!input.startsWith(literal, pos)) {
            error("Expected '$literal' at index $pos")
        }
        pos += literal.length
        return value
    }

    private fun skipWhitespace() {
        while (pos < input.length && input[pos].isWhitespace()) pos++
    }

    private fun expect(ch: Char) {
        if (pos >= input.length || input[pos] != ch) {
            error("Expected '$ch' at index $pos")
        }
        pos++
    }

    private fun peek(): Char {
        if (pos >= input.length) error("Unexpected end of JSON input")
        return input[pos]
    }
}
