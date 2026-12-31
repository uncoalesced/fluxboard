// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.ContentResolver
import android.content.Context
import android.content.res.AssetManager
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TinyAsrManifestAndStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun gzip(bytes: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(bytes) }
        return baos.toByteArray()
    }

    @Test
    fun `parses bundled tinyasr manifest with all 12 packs and filters UI to english`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val manifest = TinyAsrManifestLoader.loadFromAssets(ctx.assets)

        assertEquals(1, manifest.schemaVersion)
        assertEquals("tinyasr", manifest.engine)
        assertEquals("Apache-2.0", manifest.license)
        assertEquals("models-tinyasr-v1", manifest.releaseTag)
        assertEquals("silero_vad", manifest.vad.id)
        assertEquals("silero_vad.onnx", manifest.vad.filenameRaw)
        assertEquals(12, manifest.packs.size)

        // Pack-to-language lookup prefers default_enabled en-ru-uk for English.
        assertEquals("en-ru-uk", manifest.findPackForLanguage("en")?.id)
        assertEquals("en-es-it-pt", manifest.findPackForLanguage("es")?.id)
        assertEquals("fr-de", manifest.findPackForLanguage("de")?.id)
        assertEquals("hi-mr-ur", manifest.findPackForLanguage("hi")?.id)
        assertEquals("ta-te-kn-ml", manifest.findPackForLanguage("ta")?.id)
        assertEquals("gu-bn-pa-si-or-as", manifest.findPackForLanguage("bn")?.id)
        assertEquals("zh", manifest.findPackForLanguage("zh")?.id)
        assertEquals("ja", manifest.findPackForLanguage("ja")?.id)
        assertNull(manifest.findPackForLanguage("xx"))

        // EOU metadata matches release configuration.
        assertTrue(manifest.findPackById("en-ru-uk")!!.hasEou)
        assertTrue(manifest.findPackById("en-es-it-pt")!!.hasEou)
        assertFalse(manifest.findPackById("fr-de")!!.hasEou)

        // UI visibility filter exposes only en-ru-uk for beta-03.
        val visible = manifest.uiVisiblePacks(TinyAsrManifest.DEFAULT_UI_LANGUAGES)
        assertEquals(listOf("en-ru-uk"), visible.map { it.id })

        // Expanding supportedUiLanguages unlocks additional packs with zero storage changes.
        val expanded = manifest.uiVisiblePacks(setOf("en", "fr", "ja"))
        assertEquals(setOf("en-ru-uk", "fr-de", "ja"), expanded.map { it.id }.toSet())
    }

    @Test
    fun `validateSingleLanguage enforces single non-empty supported code`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val manifest = TinyAsrManifestLoader.loadFromAssets(ctx.assets)
        val enPack = manifest.findPackById("en-ru-uk")!!

        assertEquals("en", TinyAsrManifest.validateSingleLanguage("en", enPack).getOrNull())
        assertEquals("en", TinyAsrManifest.validateSingleLanguage(" EN ", enPack).getOrNull())
        assertEquals("uk", TinyAsrManifest.validateSingleLanguage("uk", enPack).getOrNull())

        assertTrue(TinyAsrManifest.validateSingleLanguage("", enPack).isFailure)
        assertTrue(TinyAsrManifest.validateSingleLanguage("   ", enPack).isFailure)
        assertTrue(TinyAsrManifest.validateSingleLanguage("en,ru", enPack).isFailure)
        assertTrue(TinyAsrManifest.validateSingleLanguage("en ru", enPack).isFailure)
        assertTrue(TinyAsrManifest.validateSingleLanguage("de", enPack).isFailure)
    }

    @Test
    fun `installGzippedAssetAtomically verifies both gz and raw sha256 and deletes gz`() {
        val root = tempFolder.newFolder("voice_models_gzip")
        val store = VoiceModelStore(root)

        val vadRaw = "fake-silero-vad-onnx-bytes".toByteArray()
        val vadGzBytes = gzip(vadRaw)
        val vadAsset =
            TinyAsrVadAsset(
                id = "silero_vad",
                filenameGz = "silero_vad.onnx.gz",
                filenameRaw = "silero_vad.onnx",
                url = "${TinyAsrManifest.ALLOWED_TINYASR_BASE_URL}silero_vad.onnx.gz",
                license = "MIT",
                gzBytes = vadGzBytes.size.toLong(),
                gzSha256 = sha256(vadGzBytes),
                rawBytes = vadRaw.size.toLong(),
                rawSha256 = sha256(vadRaw),
            )

        val vadGzFile = File(tempFolder.newFolder("dl_vad"), "silero_vad.onnx.gz")
        vadGzFile.writeBytes(vadGzBytes)

        assertFalse(store.isSharedVadInstalled(vadAsset))
        val vadRes = store.installSharedVadFromGzip(vadGzFile, vadAsset)
        assertTrue(vadRes.exceptionOrNull()?.message ?: "ok", vadRes.isSuccess)
        assertTrue(store.isSharedVadInstalled(vadAsset))
        assertFalse("gz archive should be deleted after extraction", vadGzFile.exists())
        assertEquals(vadRaw.toList(), store.sharedVadFile().readBytes().toList())

        // Corrupt gz_sha256 must fail without leaving partial output.
        val badGzFile = File(tempFolder.newFolder("dl_bad"), "pack.tzf.gz")
        badGzFile.writeBytes(vadGzBytes)
        val targetBad = File(root, "bad_pack.tzf")
        val badRes =
            store.installGzippedAssetAtomically(
                gzFile = badGzFile,
                expectedGzBytes = vadGzBytes.size.toLong(),
                expectedGzSha256 = "0".repeat(64),
                expectedRawBytes = vadRaw.size.toLong(),
                expectedRawSha256 = sha256(vadRaw),
                targetFile = targetBad,
            )
        assertTrue(badRes.isFailure)
        assertFalse(targetBad.exists())
    }

    @Test
    fun `streaming controller streams partials runs second pass on EOU and cleans up stream`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = tempFolder.newFolder("voice_models_stream")
        val store = VoiceModelStore(root)

        val packRaw = "fake-tinyasr-tzf".toByteArray()
        val packSha = sha256(packRaw)
        val spec =
            VoiceModelSpec(
                id = "en-ru-uk",
                displayName = "TinyASR English",
                tier = ChipClass.CLASS_A,
                architecture = VoiceModelArchitecture.TINYASR,
                languageTag = "en",
                diskBytes = packRaw.size.toLong(),
                estimatedRuntimeRamMb = 95,
                supportsDialects = setOf("en-US"),
                license = "Apache-2.0",
                deviceVerified = true,
                files =
                    listOf(
                        ModelFileSpec(
                            localName = "en-ru-uk.tzf",
                            releaseAssetName = "en-ru-uk.tzf.gz",
                            sizeBytes = packRaw.size.toLong(),
                            sha256 = packSha,
                        ),
                    ),
                supportedLanguages = listOf("en", "ru", "uk"),
                hasEou = true,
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
        val stage = tempFolder.newFolder("stage_tinyasr")
        File(stage, "en-ru-uk.tzf").writeBytes(packRaw)
        assertTrue(store.promoteFromStaging(spec, stage).isSuccess)

        val composingHistory = CopyOnWriteArrayList<String>()
        val committedSegments = CopyOnWriteArrayList<String>()
        val destroyCount = AtomicInteger(0)
        val finishLatch = CountDownLatch(1)

        val fakeAudio =
            object : PcmAudioSource {
                @Volatile
                private var open = true

                override fun start(): Boolean = true

                override fun readChunk(dest: ShortArray): Int {
                    if (!open) return -1
                    dest.fill(1500)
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

        val fakeStreamingFactory =
            object : VoiceBackendFactory {
                override fun createRecognizer(
                    spec: VoiceModelSpec,
                    modelDir: File,
                    threads: Int,
                ): SpeechRecognizerBackend =
                    object : StreamingSpeechRecognizerBackend {
                        private var feeds = 0

                        override fun startStream(
                            langCode: String,
                            beamWidth: Int,
                        ): Long {
                            assertEquals("en", langCode)
                            assertEquals(4, beamWidth)
                            return 42L
                        }

                        override fun feedStream(
                            sessionHandle: Long,
                            samples: FloatArray,
                            length: Int,
                        ): StreamingAsrUpdate {
                            feeds++
                            return when (feeds) {
                                1 ->
                                    StreamingAsrUpdate(
                                        partialText = "hello",
                                        hasPartial = true,
                                    )
                                2 ->
                                    StreamingAsrUpdate(
                                        partialText = "hello world",
                                        hasPartial = true,
                                        eouDetected = true,
                                        eouProbability = 0.94f,
                                    )
                                else -> StreamingAsrUpdate.EMPTY
                            }
                        }

                        override fun finishStream(sessionHandle: Long): StreamingAsrUpdate =
                            StreamingAsrUpdate(
                                committedText = "Hello, world!",
                                hasCommit = true,
                            )

                        override fun destroyStream(sessionHandle: Long) {
                            destroyCount.incrementAndGet()
                            finishLatch.countDown()
                        }

                        override fun transcribe(
                            samples: FloatArray,
                            sampleRate: Int,
                        ): String = "Hello, world!"

                        override fun close() = Unit
                    }

                override fun createVad(
                    assets: AssetManager,
                    vadAssetPath: String,
                ): VadBackend = error("TinyASR streaming path must not initialize Sherpa VAD")
            }

        val controller =
            VoiceSessionController(
                context = ctx,
                store = store,
                personalizer = VoicePersonalizer(emptyMap()),
                backendFactory = fakeStreamingFactory,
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
                    setComposingText = { composingHistory.add(it) },
                    finishComposingText = {},
                ),
            onSegmentCommitted = { committedSegments.add(it) },
        )

        assertTrue(finishLatch.await(3, TimeUnit.SECONDS))
        assertEquals(1, destroyCount.get())
        assertTrue(composingHistory.any { it == "hello" })
        assertEquals(listOf("Hello, world!"), committedSegments)
        assertNotNull(controller.state.value)
        controller.shutdown()
    }

    private fun buildSyntheticTinyAsrFixture(): Triple<VoiceModelManifest, ByteArray, ByteArray> {
        val tzfRaw = "synthetic-tinyasr-tzf-payload".toByteArray()
        val tzfGz = gzip(tzfRaw)
        val vadRaw = "synthetic-silero-vad-payload".toByteArray()
        val vadGz = gzip(vadRaw)
        val vadAsset =
            TinyAsrVadAsset(
                id = "silero_vad",
                filenameGz = "silero_vad.onnx.gz",
                filenameRaw = "silero_vad.onnx",
                url = "${TinyAsrManifest.ALLOWED_TINYASR_BASE_URL}silero_vad.onnx.gz",
                license = "MIT",
                gzBytes = vadGz.size.toLong(),
                gzSha256 = sha256(vadGz),
                rawBytes = vadRaw.size.toLong(),
                rawSha256 = sha256(vadRaw),
            )
        val pack =
            TinyAsrPackSpec(
                id = "en-ru-uk",
                languages = listOf("en", "ru", "uk"),
                hasEou = true,
                defaultEnabled = true,
                filenameGz = "en-ru-uk.tzf.gz",
                filenameRaw = "en-ru-uk.tzf",
                url = "${TinyAsrManifest.ALLOWED_TINYASR_BASE_URL}en-ru-uk.tzf.gz",
                gzBytes = tzfGz.size.toLong(),
                gzSha256 = sha256(tzfGz),
                rawBytes = tzfRaw.size.toLong(),
                rawSha256 = sha256(tzfRaw),
            )
        val tinyManifest =
            TinyAsrManifest(
                schemaVersion = 1,
                engine = "tinyasr",
                license = "Apache-2.0",
                releaseTag = "models-tinyasr-v1",
                vad = vadAsset,
                packs = listOf(pack),
            )
        val spec = tinyManifest.toVoiceModelSpec(pack)
        val manifest =
            VoiceModelManifest(
                schemaVersion = 1,
                baseUrl = VoiceModelManifest.ALLOWED_MODELS_BASE_URL,
                vad =
                    VoiceVadSpec(
                        id = vadAsset.id,
                        assetPath = vadAsset.filenameRaw,
                        sizeBytes = vadAsset.rawBytes,
                        sha256 = vadAsset.rawSha256,
                        license = vadAsset.license,
                    ),
                models = listOf(spec),
                tinyAsrManifest = tinyManifest,
            )
        return Triple(manifest, tzfGz, vadGz)
    }

    private fun stubSafResolver(entries: Map<Uri, Pair<String, ByteArray>>): ContentResolver {
        val resolver = mockk<ContentResolver>()
        for ((uri, pair) in entries) {
            val (name, bytes) = pair
            every { resolver.query(uri, any(), any(), any(), any()) } answers {
                MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                    addRow(arrayOf<Any>(name, bytes.size.toLong()))
                }
            }
            every { resolver.openInputStream(uri) } answers { ByteArrayInputStream(bytes) }
        }
        return resolver
    }

    @Test
    fun `sideloading tinyasr tzf gz and vad gz installs both assets`() {
        val root = tempFolder.newFolder("sideload_gz_both")
        val store = VoiceModelStore(root)
        val (manifest, tzfGz, vadGz) = buildSyntheticTinyAsrFixture()
        val packUri = Uri.parse("content://test/en-ru-uk.tzf.gz")
        val vadUri = Uri.parse("content://test/silero_vad.onnx.gz")
        val resolver =
            stubSafResolver(
                mapOf(
                    packUri to ("en-ru-uk.tzf.gz" to tzfGz),
                    vadUri to ("silero_vad.onnx.gz" to vadGz),
                ),
            )

        val result = store.installSideloadedFiles(manifest, listOf(packUri, vadUri), resolver)
        assertTrue("Expected sideload success: ${result.exceptionOrNull()}", result.isSuccess)
        assertTrue(store.isSharedVadInstalled(manifest.tinyAsrManifest!!.vad))
        assertTrue(store.isModelInstalled(manifest, "en-ru-uk"))
    }

    @Test
    fun `sideloading tinyasr tzf without shared vad fails explicitly`() {
        val root = tempFolder.newFolder("sideload_missing_vad")
        val store = VoiceModelStore(root)
        val (manifest, tzfGz, _) = buildSyntheticTinyAsrFixture()
        val packUri = Uri.parse("content://test/en-ru-uk.tzf.gz")
        val resolver = stubSafResolver(mapOf(packUri to ("en-ru-uk.tzf.gz" to tzfGz)))

        val result = store.installSideloadedFiles(manifest, listOf(packUri), resolver)
        assertTrue(result.isFailure)
        val msg = result.exceptionOrNull()?.message.orEmpty()
        assertTrue("Expected VAD error message, got: $msg", msg.contains("silero_vad.onnx"))
        assertFalse(store.isModelInstalled(manifest, "en-ru-uk"))
    }

    @Test
    fun `sideloading tinyasr raw tzf succeeds when shared vad is already installed`() {
        val root = tempFolder.newFolder("sideload_existing_vad")
        val store = VoiceModelStore(root)
        val (manifest, _, vadGz) = buildSyntheticTinyAsrFixture()
        val vadAsset = manifest.tinyAsrManifest!!.vad
        val vadGzFile = File(tempFolder.newFolder("pre_vad"), "silero_vad.onnx.gz")
        vadGzFile.writeBytes(vadGz)
        assertTrue(store.installSharedVadFromGzip(vadGzFile, vadAsset).isSuccess)

        val tzfRaw = "synthetic-tinyasr-tzf-payload".toByteArray()
        val packUri = Uri.parse("content://test/en-ru-uk.tzf")
        val resolver = stubSafResolver(mapOf(packUri to ("en-ru-uk.tzf" to tzfRaw)))

        val result = store.installSideloadedFiles(manifest, listOf(packUri), resolver)
        assertTrue("Expected sideload success: ${result.exceptionOrNull()}", result.isSuccess)
        assertTrue(store.isModelInstalled(manifest, "en-ru-uk"))
    }
}
