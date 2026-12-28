// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

/**
 * Engine-agnostic, suspendable, and cooperatively cancellable decoder contract.
 *
 * Implementations must remain safe under cancellation, honor [PrivacyMode.SENSITIVE_PASSWORD]
 * without reading or mutating learned state, and never mutate global decoder parameters.
 */
interface DecoderEngine {
    /** Stable identifier for diagnostics and fallback verification (e.g. "kotlin-bloom"). */
    val engineId: String

    /** True when the engine can serve touch/glide decoding without blocking on initialization. */
    fun isReadyForTouch(): Boolean

    /** True when the engine can serve literal/non-correcting lookups. */
    fun isReadyForLiteral(): Boolean

    /**
     * Optional lightweight warm-up signal emitted on finger-down to prime prefix/context caches
     * before lift. Implementations should return immediately when not ready.
     */
    suspend fun preemptiveWarm(
        context: ContextSequence,
        firstChar: Char?,
    )

    /** Runs a single immutable decode request and returns scored candidates with metadata. */
    suspend fun decode(request: DecodeRequest): DecodeResponse

    /** Loads assets/indices required for [localeTag]. */
    suspend fun warmup(localeTag: String)
}
