// Engineered by uncoalesced
package com.uncoalesced.stickykeys.nativecore

/**
 * Thrown when `libfluxboard_core.so` intercepts an internal panic or reports a
 * boundary failure across JNI so native panics never abort the host process.
 */
class NativeCoreException
    @JvmOverloads
    constructor(
        message: String,
        cause: Throwable? = null,
    ) : RuntimeException(message, cause)
