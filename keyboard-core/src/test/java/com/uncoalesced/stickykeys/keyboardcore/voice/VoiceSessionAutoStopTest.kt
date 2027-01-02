// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceSessionAutoStopTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `software agc boosts soft distant voice while leaving quiet noise unamplified`() {
        val agc = SoftwareAgc()
        val quietFloor = FloatArray(512) { 0.002f }
        val beforeFloor = quietFloor.copyOf()
        agc.processFrame(quietFloor)
        assertTrue(quietFloor.contentEquals(beforeFloor))

        val softSpeech = FloatArray(512) { idx -> if (idx % 2 == 0) 0.03f else -0.03f }
        var outRms = 0f
        repeat(6) {
            outRms = agc.processFrame(softSpeech)
        }
        assertTrue("Expected AGC to lift quiet speech >= 0.08 RMS, was $outRms", outRms >= 0.08f)
        assertTrue(
            "Expected soft limiter to prevent clipping <= 1.0",
            softSpeech.all { abs(it) <= 1f },
        )
    }

    @Test
    fun `voice session auto stops after configured silence delay and triggers haptic callback`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = tempFolder.newFolder("voice_autostop")
        val store = VoiceModelStore(root)
        val payload = "tinyasr-model-bytes".toByteArray()
        val digest =
            MessageDigest
                .getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }
        val spec =
            VoiceModelSpec(
                id = VoiceModelManifest.MODEL_ID_TINYASR_EN,
                displayName = "TinyASR English",
                tier = ChipClass.CLASS_A,
                architecture = VoiceModelArchitecture.TINYASR,
                languageTag = "en",
                diskBytes = payload.size.toLong(),
                estimatedRuntimeRamMb = 95,
                supportsDialects = setOf("en-US"),
                license = "Apache-2.0",
                deviceVerified = true,
                files =
                    listOf(
                        ModelFileSpec(
                            localName = "en-ru-uk.tzf",
                            releaseAssetName = "en-ru-uk.tzf.gz",
                            sizeBytes = payload.size.toLong(),
                            sha256 = digest,
                        ),
                    ),
                supportedLanguages = listOf("en", "ru", "uk"),
                hasEou = true,
            )
        val manifest =
            VoiceModelManifest(
                schemaVersion = 1,
                baseUrl = TinyAsrManifest.ALLOWED_TINYASR_BASE_URL,
                models = listOf(spec),
            )
        val stage = tempFolder.newFolder("stage")
        File(stage, "en-ru-uk.tzf").writeBytes(payload)
        assertTrue(store.promoteFromStaging(spec, stage).isSuccess)

        val autoStoppedLatch = CountDownLatch(1)
        val autoStopFired = AtomicBoolean(false)
        val backend =
            object : VoiceBackendFactory {
                override fun createRecognizer(
                    spec: VoiceModelSpec,
                    modelDir: File,
                    threads: Int,
                ): SpeechRecognizerBackend =
                    object : StreamingSpeechRecognizerBackend {
                        private var fed = 0

                        override fun startStream(
                            langCode: String,
                            beamWidth: Int,
                        ): Long = 1L

                        override fun feedStream(
                            sessionHandle: Long,
                            samples: FloatArray,
                            length: Int,
                        ): StreamingAsrUpdate {
                            fed++
                            return if (fed == 2) {
                                StreamingAsrUpdate(partialText = "hello world", hasPartial = true)
                            } else {
                                StreamingAsrUpdate.EMPTY
                            }
                        }

                        override fun finishStream(sessionHandle: Long): StreamingAsrUpdate =
                            StreamingAsrUpdate(committedText = "hello world", hasCommit = true)

                        override fun destroyStream(sessionHandle: Long) = Unit

                        override fun transcribe(
                            samples: FloatArray,
                            sampleRate: Int,
                        ): String = "hello world"

                        override fun close() = Unit
                    }
            }

        val fakeAudioSource =
            object : PcmAudioSource {
                @Volatile
                private var open = true
                private var reads = 0

                override fun start(): Boolean = true

                override fun readChunk(dest: ShortArray): Int {
                    if (!open) return -1
                    reads++
                    Thread.sleep(15)
                    val amp: Short = if (reads <= 3) 2200 else 10
                    dest.fill(amp)
                    return dest.size
                }

                override fun stop() {
                    open = false
                }

                override fun close() {
                    open = false
                }
            }

        val controller =
            VoiceSessionController(
                context = ctx,
                store = store,
                personalizer = VoicePersonalizer(emptyMap(), null),
                backendFactory = backend,
                audioSourceFactory = { fakeAudioSource },
                commitDispatcher = { block -> block() },
            )

        val committed = CopyOnWriteArrayList<String>()
        controller.startSession(
            manifest = manifest,
            spec = spec,
            englishVariant = EnglishVariant.US,
            isIncognitoOrSensitive = false,
            commitTarget = VoiceCommitTarget({}, {}),
            silenceTimeoutMs = 1_000L,
            onAutoStopHaptic = {
                autoStopFired.set(true)
                autoStoppedLatch.countDown()
            },
            onSegmentCommitted = { committed.add(it) },
        )

        assertTrue(
            "Expected silence auto-stop callback within 5s",
            autoStoppedLatch.await(5, TimeUnit.SECONDS),
        )
        assertTrue(autoStopFired.get())
        // Wait briefly for second-pass finishStream commit after auto-stop.
        val deadline = System.currentTimeMillis() + 2_000L
        while (committed.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        assertEquals(listOf("hello world"), committed.toList())
        controller.invalidateAndStopNow()
        controller.releaseLoadedModelsBlocking()
    }
}
