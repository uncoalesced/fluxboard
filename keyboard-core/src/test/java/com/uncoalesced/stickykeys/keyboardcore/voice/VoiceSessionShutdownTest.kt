// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.ComponentCallbacks2
import android.content.Context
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceSessionShutdownTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildTestSpecAndManifest(
        payload: ByteArray,
    ): Pair<VoiceModelSpec, VoiceModelManifest> {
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
                supportsDialects = setOf("en-US", "en-GB"),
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
        return spec to manifest
    }

    @Test
    fun `field invalidation drops stale commits and trims memory immediately`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = tempFolder.newFolder("voice_models")
        val store = VoiceModelStore(root)
        val payload = "tinyasr-model-bytes".toByteArray()
        val (spec, manifest) = buildTestSpecAndManifest(payload)
        val stage = tempFolder.newFolder("stage")
        File(stage, "en-ru-uk.tzf").writeBytes(payload)
        assertTrue(store.promoteFromStaging(spec, stage).isSuccess)

        val committed = CopyOnWriteArrayList<String>()
        val firstChunkRead = CountDownLatch(1)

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
                    object : StreamingSpeechRecognizerBackend {
                        override fun startStream(
                            langCode: String,
                            beamWidth: Int,
                        ): Long = 1L

                        override fun feedStream(
                            sessionHandle: Long,
                            samples: FloatArray,
                            length: Int,
                        ): StreamingAsrUpdate {
                            Thread.sleep(300)
                            return StreamingAsrUpdate(
                                committedText = "color test",
                                hasCommit = true,
                            )
                        }

                        override fun finishStream(sessionHandle: Long): StreamingAsrUpdate =
                            StreamingAsrUpdate(committedText = "color test", hasCommit = true)

                        override fun destroyStream(sessionHandle: Long) = Unit

                        override fun transcribe(
                            samples: FloatArray,
                            sampleRate: Int,
                        ): String = "color test"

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
            )

        controller.startSession(
            manifest = manifest,
            spec = spec,
            englishVariant = EnglishVariant.GB,
            isIncognitoOrSensitive = false,
            commitTarget = VoiceCommitTarget({ committed.add(it) }, {}),
        )
        assertTrue(firstChunkRead.await(2, TimeUnit.SECONDS))
        Thread.sleep(80)

        // Switching fields mid-decode invalidates the token; stale transcript must NOT commit
        controller.invalidateAndStopNow()
        Thread.sleep(450)
        assertTrue(committed.isEmpty())
        assertEquals(VoiceSessionState.Idle, controller.state.value)

        // Trim memory releases loaded model immediately
        controller.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        val deadline = System.currentTimeMillis() + 2_000L
        while (controller.isModelLoaded && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        assertFalse(controller.isModelLoaded)
        controller.shutdown()
    }

    @Test
    fun `stopListening commitPending runs second pass and closes composing span`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = tempFolder.newFolder("voice_models_flush")
        val store = VoiceModelStore(root)
        val payload = "tinyasr-flush".toByteArray()
        val (spec, manifest) = buildTestSpecAndManifest(payload)
        val stage = tempFolder.newFolder("stage_flush")
        File(stage, "en-ru-uk.tzf").writeBytes(payload)
        assertTrue(store.promoteFromStaging(spec, stage).isSuccess)

        val finishCalls = AtomicInteger(0)
        val idleLatch = CountDownLatch(1)
        val finishStreamCalls = AtomicInteger(0)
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
                    object : StreamingSpeechRecognizerBackend {
                        override fun startStream(
                            langCode: String,
                            beamWidth: Int,
                        ): Long = 7L

                        override fun feedStream(
                            sessionHandle: Long,
                            samples: FloatArray,
                            length: Int,
                        ): StreamingAsrUpdate =
                            StreamingAsrUpdate(partialText = "flushed", hasPartial = true)

                        override fun finishStream(sessionHandle: Long): StreamingAsrUpdate {
                            finishStreamCalls.incrementAndGet()
                            return StreamingAsrUpdate(
                                committedText = "flushed text",
                                hasCommit = true,
                            )
                        }

                        override fun destroyStream(sessionHandle: Long) = Unit

                        override fun transcribe(
                            samples: FloatArray,
                            sampleRate: Int,
                        ): String = "flushed text"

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
        assertTrue(finishStreamCalls.get() >= 1)
        assertTrue(finishCalls.get() >= 1)
        assertTrue(committed.any { it.contains("flushed text") })
        controller.shutdown()
    }
}
