// Engineered by uncoalesced
package com.uncoalesced.stickykeys.nativecore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FluxBoardNativeTest {
    @Test
    fun missingNativeLibraryFallsBackSafely() {
        assertFalse(FluxBoardNative.isLoaded)
        assertNull(FluxBoardNative.coreVersion())
        assertNull(FluxBoardNative.probePanicGuard())
        val fallbackValue = FluxBoardNative.runOrFallback(fallback = { "kotlin" }) { "native" }
        assertEquals("kotlin", fallbackValue)
    }

    @Test
    fun nativeCoreExceptionExposesSingleStringConstructorForJni() {
        val ctor = NativeCoreException::class.java.getConstructor(String::class.java)
        assertNotNull(ctor)
        val instance = ctor.newInstance("boom")
        assertEquals("boom", instance.message)
        assertNull(instance.cause)
    }
}
