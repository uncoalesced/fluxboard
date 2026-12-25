// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.Context
import android.content.res.AssetManager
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
        val payload = "tiny-model-bytes".toByteArray()
        val digest =
            MessageDigest
                .getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }
        val spec =
            VoiceModelSpec(
                id = VoiceModelManifest.MODEL_ID_BASE,
                displayName = "Base",
                tier = ChipClass.CLASS_B,
                architecture = VoiceModelArchitecture.MOONSHINE_V2,
                languageTag = "en",
                diskBytes = payload.size.toLong(),
                estimatedRuntimeRamMb = 290,
                supportsDialects = setOf("en-US"),
                license = "MIT",
                deviceVerified = false,
                files =
                    listOf(
                        ModelFileSpec(
                            "encoder_model.ort",
                            "base.ort",
                            payload.size.toLong(),
                            digest,
                        ),
                    ),
            )
        val manifest =
            VoiceModelManifest(
                schemaVersion = 1,
                baseUrl = VoiceModelManifest.ALLOWED_MODELS_BASE_URL,
                vad =
                    VoiceVadSpec(
                        id = "silero-vad-v5",
                        assetPath = "voice/silero_vad_v5.onnx",
                        sizeBytes = 1,
                        sha256 = "0".repeat(64),
                        license = "MIT",
                    ),
                models = listOf(spec),
            )
        val stage = tempFolder.newFolder("stage")
        File(stage, "encoder_model.ort").writeBytes(payload)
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
                    object : SpeechRecognizerBackend {
                        override fun transcribe(
                            samples: FloatArray,
                            sampleRate: Int,
                        ): String = "hello world"

                        override fun close() = Unit
                    }

                override fun createVad(
                    assets: AssetManager,
                    vadAssetPath: String,
                ): VadBackend =
                    object : VadBackend {
                        private var fed = 0
                        private var popped = false

                        override fun acceptWaveform(samples: FloatArray) {
                            fed++
                        }

                        override fun isSpeechDetected(): Boolean = fed <= 3

                        override fun hasSegment(): Boolean = fed == 3 && !popped

                        override fun popSegment(): FloatArray =
                            if (!popped) {
                                popped = true
                                FloatArray(3200) { 0.1f }
                            } else {
                                FloatArray(0)
                            }

                        override fun flush() = Unit

                        override fun reset() {
                            fed = 0
                            popped = false
                        }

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
                    Thread.sleep(20)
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
        assertEquals(listOf("hello world"), committed.toList())
        controller.invalidateAndStopNow()
        controller.releaseLoadedModelsBlocking()
    }
}
