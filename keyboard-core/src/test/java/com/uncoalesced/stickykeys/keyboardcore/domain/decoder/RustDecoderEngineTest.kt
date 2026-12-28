// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

import android.content.Context
import com.uncoalesced.stickykeys.nativecore.DecoderNative
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RustDecoderEngineTest {
    @Test
    fun parseWireCandidatesHandlesValidMalformedAndNonFiniteRows() {
        val wire =
            listOf(
                "hello\t0.92\t0.31\t0\t2\t0.0",
                "bad\tNaN\t0.1\t0\t0\t0.0",
                "short\t0.5",
                "bhai\t0.85\t0.20\t2\t1\t0.0",
                "",
            ).joinToString("\n")

        val parsed = RustDecoderEngine.parseWireCandidates(wire)
        assertEquals(2, parsed.size)
        assertEquals("hello", parsed[0].text)
        assertEquals(CandidateSource.BASE_TRIE, parsed[0].source)
        assertTrue(parsed[0].flags.isExactMatchPromoted)
        assertEquals("bhai", parsed[1].text)
        assertEquals(CandidateSource.PERSONAL, parsed[1].source)
        assertTrue(parsed[1].flags.isVerbatim)
    }

    @Test
    fun normalizeDeltaLocaleMapsAllSupportedEnglishVariants() {
        assertEquals("en_IN", RustDecoderEngine.normalizeDeltaLocale("en-IN"))
        assertEquals("en_AU", RustDecoderEngine.normalizeDeltaLocale("en_AU"))
        assertEquals("en_CA", RustDecoderEngine.normalizeDeltaLocale("en-CA"))
        assertEquals("en_GB", RustDecoderEngine.normalizeDeltaLocale("en-GB"))
        assertEquals("en_GB", RustDecoderEngine.normalizeDeltaLocale("en-NZ"))
        assertEquals("en_GB", RustDecoderEngine.normalizeDeltaLocale("en-SG"))
        assertEquals("en_US", RustDecoderEngine.normalizeDeltaLocale("en-US"))
        assertEquals("en_US", RustDecoderEngine.normalizeDeltaLocale("en-PH"))
    }

    @Test
    fun sensitivePasswordShortCircuitsAndUnavailableNativeReportsDegraded() =
        runTest {
            val engine = RustDecoderEngine(mockk<Context>(relaxed = true))
            assertFalse(engine.isReadyForTouch())
            val secret =
                engine.decode(
                    DecodeRequest(
                        mode = DecodeMode.TAP,
                        typedText = "hunter2",
                        privacyMode = PrivacyMode.SENSITIVE_PASSWORD,
                    ),
                )
            assertTrue(secret.metadata.privacyShortCircuited)
            assertTrue(secret.candidates.isEmpty())

            val degraded =
                engine.decode(
                    DecodeRequest(
                        mode = DecodeMode.TAP,
                        typedText = "helo",
                    ),
                )
            assertTrue(degraded.metadata.degraded)
            assertEquals(
                DecoderNative.PRIVACY_SENSITIVE_PASSWORD,
                RustDecoderEngine.toNativePrivacy(PrivacyMode.SENSITIVE_PASSWORD),
            )
            engine.close()
        }
}
