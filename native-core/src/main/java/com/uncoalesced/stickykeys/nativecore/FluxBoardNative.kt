// Engineered by uncoalesced
package com.uncoalesced.stickykeys.nativecore

/**
 * Lazy, safe loader and JNI entry point for the shared FluxBoard Rust library.
 *
 * Loading failures (for example on JVM unit tests or builds invoked with
 * `-PskipRust=true`) are captured instead of crashing so callers can fall back
 * to pure-Kotlin implementations.
 */
object FluxBoardNative {
    private const val LIBRARY_NAME = "fluxboard_core"

    @Volatile
    private var loadAttempted: Boolean = false

    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var loadFailure: Throwable? = null

    val isLoaded: Boolean
        get() = if (loadAttempted) loaded else ensureLoaded()

    fun lastLoadError(): Throwable? {
        ensureLoaded()
        return loadFailure
    }

    fun coreVersion(): String? =
        runOrFallback(fallback = { null }) {
            nativeCoreVersion()
        }

    fun probePanicGuard(): String? =
        runOrFallback(fallback = { null }) {
            nativeProbePanicGuard()
        }

    inline fun <T> runOrFallback(
        fallback: () -> T,
        block: () -> T,
    ): T {
        if (!isLoaded) return fallback()
        return try {
            block()
        } catch (_: NativeCoreException) {
            fallback()
        } catch (_: UnsatisfiedLinkError) {
            fallback()
        }
    }

    @Synchronized
    private fun ensureLoaded(): Boolean {
        if (loadAttempted) return loaded
        return try {
            System.loadLibrary(LIBRARY_NAME)
            loaded = true
            true
        } catch (err: UnsatisfiedLinkError) {
            loadFailure = err
            loaded = false
            false
        } finally {
            loadAttempted = true
        }
    }

    @JvmStatic
    private external fun nativeCoreVersion(): String?

    @JvmStatic
    private external fun nativeProbePanicGuard(): String?
}
