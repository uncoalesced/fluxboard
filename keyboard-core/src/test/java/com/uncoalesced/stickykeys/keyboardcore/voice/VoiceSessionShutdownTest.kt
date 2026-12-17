// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.AssetManager
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceSessionShutdownTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `field invalidation drops stale commits trims memory and demotes slow decodes`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = tempFolder.newFolder("voice_models")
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
                        "silero-vad-v5",
                        "voice/silero_vad_v5.onnx",
                        1,
                        "0".repeat(64),
                        "MIT",
                    ),
                models = listOf(spec),
            )
        val stage = tempFolder.newFolder("stage")
        File(stage, "encoder_model.ort").writeBytes(payload)
        assertTrue(store.promoteFromStaging(spec, stage).isSuccess)

        val committed = CopyOnWriteArrayList<String>()
        val demoted = AtomicReference<String?>(null)
        val firstChunkRead = CountDownLatch(1)
        val decodeDelayMs = 560L

        val fakeAudio =
            object : PcmAudioSource {
                @Volatile
                private var open = true

                override fun start(): Boolean = true

                override fun readChunk(dest: ShortArray): Int {
                    if (!open) return -1
                    dest.fill(1000)
                    firstChunkRead.countDown()
                    Thread.sleep(20)
                    return dest.size
                }

                override fun stop() {
                    open = false
                }

                override fun close() {
                    open = false
                }
            }

        val fakeFactory =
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
                        ): String {
                            Thread.sleep(decodeDelayMs)
                            return "color test"
                        }

                        override fun close() = Unit
                    }

                override fun createVad(
                    assets: AssetManager,
                    vadAssetPath: String,
                ): VadBackend =
                    object : VadBackend {
                        private var emitted = 0

                        override fun acceptWaveform(samples: FloatArray) {
                            emitted++
                        }

                        override fun isSpeechDetected(): Boolean = true

                        override fun hasSegment(): Boolean = emitted == 1

                        override fun popSegment(): FloatArray = FloatArray(512) { 0.1f }

                        override fun flush() = Unit

                        override fun reset() = Unit

                        override fun close() = Unit
                    }
            }

        val varcon =
            VoicePersonalizer.parseVarconStream(
                "color\tcolour\tcolour\tcolour".byteInputStream(),
            )
        val personalizer = VoicePersonalizer(varcon)
        val controller =
            VoiceSessionController(
                context = ctx,
                store = store,
                personalizer = personalizer,
                backendFactory = fakeFactory,
                audioSourceFactory = { fakeAudio },
                commitDispatcher = { it() },
                onLatencyDemotion = { demoted.set(it) },
            )

        controller.startSession(
            manifest = manifest,
            spec = spec,
            englishVariant = EnglishVariant.GB,
            isIncognitoOrSensitive = false,
            commitTarget = VoiceCommitTarget({ committed.add(it) }, {}),
        )
        assertTrue(firstChunkRead.await(2, TimeUnit.SECONDS))
        Thread.sleep(150)

        // Switching fields mid-decode invalidates the token; stale transcript must NOT commit
        controller.invalidateAndStopNow()
        Thread.sleep(700)
        assertTrue(committed.isEmpty())
        assertEquals(VoiceSessionState.Idle, controller.state.value)

        // Trim memory releases loaded model immediately
        controller.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        val deadline = System.currentTimeMillis() + 2_000L
        while (controller.isModelLoaded && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        assertFalse(controller.isModelLoaded)
    }

    @Test
    fun `two consecutive decodes exceeding 500ms trigger lower-tier latency demotion`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = tempFolder.newFolder("voice_models_demote")
        val store = VoiceModelStore(root)
        val payload = "base-model-bytes".toByteArray()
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
                        "silero-vad-v5",
                        "voice/silero_vad_v5.onnx",
                        1,
                        "0".repeat(64),
                        "MIT",
                    ),
                models = listOf(spec),
            )
        val stage = tempFolder.newFolder("stage_demote")
        File(stage, "encoder_model.ort").writeBytes(payload)
        assertTrue(store.promoteFromStaging(spec, stage).isSuccess)

        val demotedLatch = CountDownLatch(1)
        val demoted = AtomicReference<String?>(null)
        val fakeAudio =
            object : PcmAudioSource {
                @Volatile
                private var open = true

                override fun start(): Boolean = true

                override fun readChunk(dest: ShortArray): Int {
                    if (!open) return -1
                    dest.fill(1200)
                    Thread.sleep(10)
                    return dest.size
                }

                override fun stop() {
                    open = false
                }

                override fun close() {
                    open = false
                }
            }
        val slowFactory =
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
                        ): String {
                            Thread.sleep(530)
                            return "slow transcript"
                        }

                        override fun close() = Unit
                    }

                override fun createVad(
                    assets: AssetManager,
                    vadAssetPath: String,
                ): VadBackend =
                    object : VadBackend {
                        private var count = 0

                        override fun acceptWaveform(samples: FloatArray) {
                            count++
                        }

                        override fun isSpeechDetected(): Boolean = true

                        override fun hasSegment(): Boolean = count == 1 || count == 2

                        override fun popSegment(): FloatArray = FloatArray(512) { 0.2f }

                        override fun flush() = Unit

                        override fun reset() = Unit

                        override fun close() = Unit
                    }
            }
        val controller =
            VoiceSessionController(
                context = ctx,
                store = store,
                personalizer = VoicePersonalizer(emptyMap()),
                backendFactory = slowFactory,
                audioSourceFactory = { fakeAudio },
                commitDispatcher = { it() },
                onLatencyDemotion = { lower ->
                    demoted.set(lower)
                    demotedLatch.countDown()
                },
            )
        controller.startSession(
            manifest = manifest,
            spec = spec,
            englishVariant = EnglishVariant.US,
            isIncognitoOrSensitive = false,
            commitTarget = VoiceCommitTarget({}, {}),
        )
        assertTrue(demotedLatch.await(5, TimeUnit.SECONDS))
        assertEquals(VoiceModelManifest.MODEL_ID_TINY, demoted.get())
        controller.shutdown()
    }

    @Test
    fun `stopListening commitPending flushes tail and closes composing span`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = tempFolder.newFolder("voice_models_flush")
        val store = VoiceModelStore(root)
        val payload = "tiny-flush".toByteArray()
        val digest =
            MessageDigest
                .getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }
        val spec =
            VoiceModelSpec(
                id = VoiceModelManifest.MODEL_ID_TINY,
                displayName = "Tiny",
                tier = ChipClass.CLASS_A,
                architecture = VoiceModelArchitecture.MOONSHINE_V2,
                languageTag = "en",
                diskBytes = payload.size.toLong(),
                estimatedRuntimeRamMb = 140,
                supportsDialects = setOf("en-US"),
                license = "MIT",
                deviceVerified = false,
                files =
                    listOf(
                        ModelFileSpec(
                            "encoder_model.ort",
                            "tiny.ort",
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
                        "silero-vad-v5",
                        "voice/silero_vad_v5.onnx",
                        1,
                        "0".repeat(64),
                        "MIT",
                    ),
                models = listOf(spec),
            )
        val stage = tempFolder.newFolder("stage_flush")
        File(stage, "encoder_model.ort").writeBytes(payload)
        assertTrue(store.promoteFromStaging(spec, stage).isSuccess)

        val finishCalls = AtomicInteger(0)
        val idleLatch = CountDownLatch(1)
        val flushedOnce = AtomicInteger(0)
        val firstRead = CountDownLatch(1)
        val fakeAudio =
            object : PcmAudioSource {
                @Volatile
                private var open = true

                override fun start(): Boolean = true

                override fun readChunk(dest: ShortArray): Int {
                    if (!open) return -1
                    dest.fill(500)
                    firstRead.countDown()
                    Thread.sleep(15)
                    return dest.size
                }

                override fun stop() {
                    open = false
                }

                override fun close() {
                    open = false
                }
            }
        val factory =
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
                        ): String = "flushed text"

                        override fun close() = Unit
                    }

                override fun createVad(
                    assets: AssetManager,
                    vadAssetPath: String,
                ): VadBackend =
                    object : VadBackend {
                        private var pendingFlush = false

                        override fun acceptWaveform(samples: FloatArray) = Unit

                        override fun isSpeechDetected(): Boolean = true

                        override fun hasSegment(): Boolean = pendingFlush

                        override fun popSegment(): FloatArray? {
                            if (!pendingFlush) return null
                            pendingFlush = false
                            return FloatArray(512) { 0.1f }
                        }

                        override fun flush() {
                            flushedOnce.incrementAndGet()
                            pendingFlush = true
                        }

                        override fun reset() = Unit

                        override fun close() = Unit
                    }
            }
        val committed = CopyOnWriteArrayList<String>()
        val controller =
            VoiceSessionController(
                context = ctx,
                store = store,
                personalizer = VoicePersonalizer(emptyMap()),
                backendFactory = factory,
                audioSourceFactory = { fakeAudio },
                commitDispatcher = { it() },
            )
        controller.startSession(
            manifest = manifest,
            spec = spec,
            englishVariant = EnglishVariant.US,
            isIncognitoOrSensitive = false,
            commitTarget =
                VoiceCommitTarget(
                    setComposingText = { committed.add(it) },
                    finishComposingText = {
                        finishCalls.incrementAndGet()
                        idleLatch.countDown()
                    },
                ),
        )
        assertTrue(firstRead.await(2, TimeUnit.SECONDS))
        Thread.sleep(80)
        controller.stopListening(commitPending = true)
        assertTrue(idleLatch.await(3, TimeUnit.SECONDS))
        assertTrue(flushedOnce.get() >= 1)
        assertTrue(finishCalls.get() >= 1)
        assertTrue(committed.any { it.contains("flushed text") })
        controller.shutdown()
    }

    @Test
    fun `single false-positive vad frame resets after silence instead of decoding silence`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = tempFolder.newFolder("voice_models_silence")
        val store = VoiceModelStore(root)
        val payload = "tiny-silence".toByteArray()
        val digest =
            MessageDigest
                .getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }
        val spec =
            VoiceModelSpec(
                id = VoiceModelManifest.MODEL_ID_TINY,
                displayName = "Tiny",
                tier = ChipClass.CLASS_A,
                architecture = VoiceModelArchitecture.MOONSHINE_V2,
                languageTag = "en",
                diskBytes = payload.size.toLong(),
                estimatedRuntimeRamMb = 140,
                supportsDialects = setOf("en-US"),
                license = "MIT",
                deviceVerified = false,
                files =
                    listOf(
                        ModelFileSpec(
                            "encoder_model.ort",
                            "tiny.ort",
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
                        "silero-vad-v5",
                        "voice/silero_vad_v5.onnx",
                        1,
                        "0".repeat(64),
                        "MIT",
                    ),
                models = listOf(spec),
            )
        val stage = tempFolder.newFolder("stage_silence")
        File(stage, "encoder_model.ort").writeBytes(payload)
        assertTrue(store.promoteFromStaging(spec, stage).isSuccess)

        val transcribeCalls = AtomicInteger(0)
        val fedSilenceLatch = CountDownLatch(1)
        val finishLatch = CountDownLatch(1)
        var chunkCounter = 0
        val audio =
            object : PcmAudioSource {
                @Volatile
                private var open = true

                override fun start(): Boolean = true

                override fun readChunk(dest: ShortArray): Int {
                    if (!open) return -1
                    dest.fill(0)
                    chunkCounter++
                    if (chunkCounter >= 40) {
                        fedSilenceLatch.countDown()
                    }
                    Thread.sleep(5)
                    return dest.size
                }

                override fun stop() {
                    open = false
                }

                override fun close() {
                    open = false
                }
            }
        val factory =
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
                        ): String {
                            transcribeCalls.incrementAndGet()
                            return "spurious"
                        }

                        override fun close() = Unit
                    }

                override fun createVad(
                    assets: AssetManager,
                    vadAssetPath: String,
                ): VadBackend =
                    object : VadBackend {
                        private var frames = 0

                        override fun acceptWaveform(samples: FloatArray) {
                            frames++
                        }

                        override fun isSpeechDetected(): Boolean = frames == 1

                        override fun hasSegment(): Boolean = false

                        override fun popSegment(): FloatArray? = null

                        override fun flush() = Unit

                        override fun reset() = Unit

                        override fun close() = Unit
                    }
            }
        val controller =
            VoiceSessionController(
                context = ctx,
                store = store,
                personalizer = VoicePersonalizer(emptyMap()),
                backendFactory = factory,
                audioSourceFactory = { audio },
                commitDispatcher = { it() },
            )
        controller.startSession(
            manifest = manifest,
            spec = spec,
            englishVariant = EnglishVariant.US,
            isIncognitoOrSensitive = false,
            commitTarget = VoiceCommitTarget({}, { finishLatch.countDown() }),
        )
        assertTrue(fedSilenceLatch.await(3, TimeUnit.SECONDS))
        Thread.sleep(60)
        controller.stopListening(commitPending = true)
        assertTrue(finishLatch.await(3, TimeUnit.SECONDS))
        assertEquals(0, transcribeCalls.get())
        controller.shutdown()
    }
}
