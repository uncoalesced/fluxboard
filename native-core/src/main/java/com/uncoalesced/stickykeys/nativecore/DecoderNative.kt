// Engineered by uncoalesced
package com.uncoalesced.stickykeys.nativecore

/**
 * Safe Kotlin JNI bridge for the Rust `decoder` module (`FLC2` / `FLB2` zero-copy `mmap`,
 * spatial tap autocorrect, prefix completions, primitive-array glide beam search, and
 * `BloomOverlay`).
 *
 * Every entry point routes through [FluxBoardNative.runOrFallback] so missing libraries,
 * `-PskipRust=true`, or caught Rust panics degrade cleanly without crashing the IME.
 */
object DecoderNative {
    const val PRIVACY_NORMAL = 0
    const val PRIVACY_INCOGNITO = 1
    const val PRIVACY_SENSITIVE_PASSWORD = 2

    const val FLAG_AUTO_CORRECT_ENABLED = 1 shl 0
    const val FLAG_STARTS_CLAUSE = 1 shl 1
    const val FLAG_CAP_SENTENCE = 1 shl 2

    fun abiVersion(): Int? =
        FluxBoardNative.runOrFallback(fallback = { null }) {
            nativeAbiVersion()
        }

    @Suppress("LongParameterList")
    fun createFromFds(
        coreFd: Int,
        coreOffset: Long,
        coreLen: Long,
        deltaFd: Int = -1,
        deltaOffset: Long = 0L,
        deltaLen: Long = 0L,
        bigramFd: Int = -1,
        bigramOffset: Long = 0L,
        bigramLen: Long = 0L,
    ): Long =
        FluxBoardNative.runOrFallback(fallback = { 0L }) {
            nativeCreateFromFds(
                coreFd = coreFd,
                coreOffset = coreOffset,
                coreLen = coreLen,
                deltaFd = deltaFd,
                deltaOffset = deltaOffset,
                deltaLen = deltaLen,
                bigramFd = bigramFd,
                bigramOffset = bigramOffset,
                bigramLen = bigramLen,
            )
        }

    fun createFromBuffers(
        coreBytes: ByteArray,
        deltaBytes: ByteArray? = null,
        bigramBytes: ByteArray? = null,
    ): Long =
        FluxBoardNative.runOrFallback(fallback = { 0L }) {
            nativeCreateFromBuffers(
                coreBytes = coreBytes,
                deltaBytes = deltaBytes,
                bigramBytes = bigramBytes,
            )
        }

    fun destroy(handle: Long) {
        if (handle <= 0L) return
        FluxBoardNative.runOrFallback(fallback = { Unit }) {
            nativeDestroy(handle)
        }
    }

    fun setKeyLayout(
        handle: Long,
        layoutIdHash: Long,
        chars: IntArray,
        xs: FloatArray,
        ys: FloatArray,
    ): Boolean {
        if (handle <= 0L) return false
        return FluxBoardNative.runOrFallback(fallback = { false }) {
            nativeSetKeyLayout(
                handle = handle,
                layoutIdHash = layoutIdHash,
                chars = chars,
                xs = xs,
                ys = ys,
            )
        }
    }

    fun setPrivacyMode(
        handle: Long,
        mode: Int,
    ) {
        if (handle <= 0L) return
        FluxBoardNative.runOrFallback(fallback = { Unit }) {
            nativeSetPrivacyMode(handle = handle, mode = mode)
        }
    }

    @Suppress("LongParameterList")
    fun decodeTap(
        handle: Long,
        typedText: String,
        prevWord: String?,
        twoWordsBack: String?,
        tapChars: IntArray? = null,
        tapOffXs: FloatArray? = null,
        tapOffYs: FloatArray? = null,
        tapTimestamps: LongArray? = null,
        maxCandidates: Int,
        flags: Int,
        privacyMode: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        if (handle <= 0L) return null
        return FluxBoardNative.runOrFallback(fallback = { null }) {
            nativeDecodeTap(
                handle = handle,
                typedText = typedText,
                prevWord = prevWord,
                twoWordsBack = twoWordsBack,
                tapChars = tapChars,
                tapOffXs = tapOffXs,
                tapOffYs = tapOffYs,
                tapTimestamps = tapTimestamps,
                maxCandidates = maxCandidates,
                flags = flags,
                privacyMode = privacyMode,
                nowMs = nowMs,
            )
        }
    }

    @Suppress("LongParameterList")
    fun decodeGlide(
        handle: Long,
        xs: FloatArray,
        ys: FloatArray,
        timestamps: LongArray,
        prevWord: String?,
        twoWordsBack: String?,
        maxCandidates: Int,
        flags: Int,
        privacyMode: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        if (handle <= 0L) return null
        return FluxBoardNative.runOrFallback(fallback = { null }) {
            nativeDecodeGlide(
                handle = handle,
                xs = xs,
                ys = ys,
                timestamps = timestamps,
                prevWord = prevWord,
                twoWordsBack = twoWordsBack,
                maxCandidates = maxCandidates,
                flags = flags,
                privacyMode = privacyMode,
                nowMs = nowMs,
            )
        }
    }

    @Suppress("LongParameterList")
    fun decodeCompletions(
        handle: Long,
        prefix: String,
        prevWord: String?,
        twoWordsBack: String?,
        maxCandidates: Int,
        privacyMode: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        if (handle <= 0L) return null
        return FluxBoardNative.runOrFallback(fallback = { null }) {
            nativeDecodeCompletions(
                handle = handle,
                prefix = prefix,
                prevWord = prevWord,
                twoWordsBack = twoWordsBack,
                maxCandidates = maxCandidates,
                privacyMode = privacyMode,
                nowMs = nowMs,
            )
        }
    }

    @Suppress("LongParameterList")
    fun recordCommit(
        handle: Long,
        word: String,
        prevWord: String?,
        twoWordsBack: String?,
        increment: Int = 1,
        nowMs: Long = System.currentTimeMillis(),
        privacyMode: Int = PRIVACY_NORMAL,
    ) {
        if (handle <= 0L) return
        FluxBoardNative.runOrFallback(fallback = { Unit }) {
            nativeRecordCommit(
                handle = handle,
                word = word,
                prevWord = prevWord,
                twoWordsBack = twoWordsBack,
                increment = increment,
                nowMs = nowMs,
                privacyMode = privacyMode,
            )
        }
    }

    @Suppress("LongParameterList")
    fun recordOverrideOrRevert(
        handle: Long,
        typedWord: String,
        rejectedCorrection: String,
        prevWord: String?,
        twoWordsBack: String?,
        nowMs: Long = System.currentTimeMillis(),
        privacyMode: Int = PRIVACY_NORMAL,
    ) {
        if (handle <= 0L) return
        FluxBoardNative.runOrFallback(fallback = { Unit }) {
            nativeRecordOverrideOrRevert(
                handle = handle,
                typedWord = typedWord,
                rejectedCorrection = rejectedCorrection,
                prevWord = prevWord,
                twoWordsBack = twoWordsBack,
                nowMs = nowMs,
                privacyMode = privacyMode,
            )
        }
    }

    @Suppress("LongParameterList")
    fun recordSpatialSample(
        handle: Long,
        layoutIdHash: Long,
        ch: Int,
        dx: Float,
        dy: Float,
        isGlide: Boolean,
        privacyMode: Int = PRIVACY_NORMAL,
    ) {
        if (handle <= 0L) return
        FluxBoardNative.runOrFallback(fallback = { Unit }) {
            nativeRecordSpatialSample(
                handle = handle,
                layoutIdHash = layoutIdHash,
                ch = ch,
                dx = dx,
                dy = dy,
                isGlide = isGlide,
                privacyMode = privacyMode,
            )
        }
    }

    fun clearBloom(handle: Long) {
        if (handle <= 0L) return
        FluxBoardNative.runOrFallback(fallback = { Unit }) {
            nativeClearBloom(handle)
        }
    }

    fun hydrateBloom(
        handle: Long,
        wirePayload: String,
    ) {
        if (handle <= 0L || wirePayload.isEmpty()) return
        FluxBoardNative.runOrFallback(fallback = { Unit }) {
            nativeHydrateBloom(handle = handle, wirePayload = wirePayload)
        }
    }

    fun updateThreshold(
        handle: Long,
        offset: Float,
    ) {
        if (handle <= 0L) return
        FluxBoardNative.runOrFallback(fallback = { Unit }) {
            nativeUpdateThreshold(handle = handle, offset = offset)
        }
    }

    @JvmStatic
    private external fun nativeAbiVersion(): Int

    @JvmStatic
    @Suppress("LongParameterList")
    private external fun nativeCreateFromFds(
        coreFd: Int,
        coreOffset: Long,
        coreLen: Long,
        deltaFd: Int,
        deltaOffset: Long,
        deltaLen: Long,
        bigramFd: Int,
        bigramOffset: Long,
        bigramLen: Long,
    ): Long

    @JvmStatic
    private external fun nativeCreateFromBuffers(
        coreBytes: ByteArray,
        deltaBytes: ByteArray?,
        bigramBytes: ByteArray?,
    ): Long

    @JvmStatic
    private external fun nativeDestroy(handle: Long)

    @JvmStatic
    private external fun nativeSetKeyLayout(
        handle: Long,
        layoutIdHash: Long,
        chars: IntArray,
        xs: FloatArray,
        ys: FloatArray,
    ): Boolean

    @JvmStatic
    private external fun nativeSetPrivacyMode(
        handle: Long,
        mode: Int,
    )

    @JvmStatic
    @Suppress("LongParameterList")
    private external fun nativeDecodeTap(
        handle: Long,
        typedText: String,
        prevWord: String?,
        twoWordsBack: String?,
        tapChars: IntArray?,
        tapOffXs: FloatArray?,
        tapOffYs: FloatArray?,
        tapTimestamps: LongArray?,
        maxCandidates: Int,
        flags: Int,
        privacyMode: Int,
        nowMs: Long,
    ): String?

    @JvmStatic
    @Suppress("LongParameterList")
    private external fun nativeDecodeGlide(
        handle: Long,
        xs: FloatArray,
        ys: FloatArray,
        timestamps: LongArray,
        prevWord: String?,
        twoWordsBack: String?,
        maxCandidates: Int,
        flags: Int,
        privacyMode: Int,
        nowMs: Long,
    ): String?

    @JvmStatic
    @Suppress("LongParameterList")
    private external fun nativeDecodeCompletions(
        handle: Long,
        prefix: String,
        prevWord: String?,
        twoWordsBack: String?,
        maxCandidates: Int,
        privacyMode: Int,
        nowMs: Long,
    ): String?

    @JvmStatic
    @Suppress("LongParameterList")
    private external fun nativeRecordCommit(
        handle: Long,
        word: String,
        prevWord: String?,
        twoWordsBack: String?,
        increment: Int,
        nowMs: Long,
        privacyMode: Int,
    )

    @JvmStatic
    @Suppress("LongParameterList")
    private external fun nativeRecordOverrideOrRevert(
        handle: Long,
        typedWord: String,
        rejectedCorrection: String,
        prevWord: String?,
        twoWordsBack: String?,
        nowMs: Long,
        privacyMode: Int,
    )

    @JvmStatic
    @Suppress("LongParameterList")
    private external fun nativeRecordSpatialSample(
        handle: Long,
        layoutIdHash: Long,
        ch: Int,
        dx: Float,
        dy: Float,
        isGlide: Boolean,
        privacyMode: Int,
    )

    @JvmStatic
    private external fun nativeClearBloom(handle: Long)

    @JvmStatic
    private external fun nativeHydrateBloom(
        handle: Long,
        wirePayload: String,
    )

    @JvmStatic
    private external fun nativeUpdateThreshold(
        handle: Long,
        offset: Float,
    )
}
