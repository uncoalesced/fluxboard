// Engineered by uncoalesced
package com.uncoalesced.stickykeys.nativecore

/**
 * Safe Kotlin JNI bridge for the Rust `tinyasr_bridge` module inside `libfluxboard_core.so`.
 *
 * Every entry point checks [FluxBoardNative.isLoaded] and catches `NativeCoreException` /
 * `UnsatisfiedLinkError` so JVM unit tests and `-PskipRust=true` builds degrade cleanly.
 */
object TinyAsrNative {
    const val DEFAULT_BEAM_WIDTH = 4

    fun load(
        asrPath: String,
        vadPath: String,
    ): Long =
        FluxBoardNative.runOrFallback(fallback = { 0L }) {
            nativeTinyAsrLoad(asrPath = asrPath, vadPath = vadPath)
        }

    fun configureThreads(handle: Long): Int {
        if (handle <= 0L) return 0
        return FluxBoardNative.runOrFallback(fallback = { 0 }) {
            nativeTinyAsrConfigureThreads(handle = handle)
        }
    }

    fun supportedLanguages(modelHandle: Long): List<String> {
        if (modelHandle <= 0L) return emptyList()
        return FluxBoardNative.runOrFallback(fallback = { emptyList() }) {
            nativeTinyAsrSupportedLanguages(modelHandle = modelHandle)?.toList().orEmpty()
        }
    }

    fun sessionStart(
        modelHandle: Long,
        langCode: String,
        beamWidth: Int = DEFAULT_BEAM_WIDTH,
    ): Long {
        if (modelHandle <= 0L) return 0L
        return FluxBoardNative.runOrFallback(fallback = { 0L }) {
            nativeTinyAsrSessionStart(
                modelHandle = modelHandle,
                langCode = langCode,
                beamWidth = beamWidth,
            )
        }
    }

    fun sessionFeed(
        sessionHandle: Long,
        pcmFloat: FloatArray,
        length: Int = pcmFloat.size,
    ): String? {
        if (sessionHandle <= 0L) return null
        return FluxBoardNative.runOrFallback(fallback = { null }) {
            nativeTinyAsrSessionFeed(
                sessionHandle = sessionHandle,
                pcmFloat = pcmFloat,
                length = length.coerceIn(0, pcmFloat.size),
            )
        }
    }

    fun sessionFinish(sessionHandle: Long): String? {
        if (sessionHandle <= 0L) return null
        return FluxBoardNative.runOrFallback(fallback = { null }) {
            nativeTinyAsrSessionFinish(sessionHandle = sessionHandle)
        }
    }

    fun sessionDestroy(sessionHandle: Long) {
        if (sessionHandle <= 0L) return
        FluxBoardNative.runOrFallback(fallback = { Unit }) {
            nativeTinyAsrSessionDestroy(sessionHandle = sessionHandle)
        }
    }

    fun unload(modelHandle: Long) {
        if (modelHandle <= 0L) return
        FluxBoardNative.runOrFallback(fallback = { Unit }) {
            nativeTinyAsrUnload(modelHandle = modelHandle)
        }
    }

    @JvmStatic
    private external fun nativeTinyAsrLoad(
        asrPath: String,
        vadPath: String,
    ): Long

    @JvmStatic
    private external fun nativeTinyAsrConfigureThreads(handle: Long): Int

    @JvmStatic
    private external fun nativeTinyAsrSupportedLanguages(modelHandle: Long): Array<String>?

    @JvmStatic
    private external fun nativeTinyAsrSessionStart(
        modelHandle: Long,
        langCode: String,
        beamWidth: Int,
    ): Long

    @JvmStatic
    private external fun nativeTinyAsrSessionFeed(
        sessionHandle: Long,
        pcmFloat: FloatArray,
        length: Int,
    ): String?

    @JvmStatic
    private external fun nativeTinyAsrSessionFinish(sessionHandle: Long): String?

    @JvmStatic
    private external fun nativeTinyAsrSessionDestroy(sessionHandle: Long)

    @JvmStatic
    private external fun nativeTinyAsrUnload(modelHandle: Long)
}
