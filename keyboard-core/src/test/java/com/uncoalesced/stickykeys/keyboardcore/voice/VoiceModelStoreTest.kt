// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceModelStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun testManifest(
        tinyBytes: ByteArray,
        baseBytes: ByteArray,
        tokensBytes: ByteArray,
    ): VoiceModelManifest =
        VoiceModelManifest(
            schemaVersion = 1,
            baseUrl = VoiceModelManifest.ALLOWED_MODELS_BASE_URL,
            vad =
                VoiceVadSpec(
                    "silero-vad-v5",
                    "voice/silero_vad_v5.onnx",
                    10,
                    "0".repeat(64),
                    "MIT",
                ),
            models =
                listOf(
                    VoiceModelSpec(
                        id = VoiceModelManifest.MODEL_ID_TINY,
                        displayName = "Tiny",
                        tier = ChipClass.CLASS_A,
                        architecture = VoiceModelArchitecture.MOONSHINE_V2,
                        languageTag = "en",
                        diskBytes = (tinyBytes.size + tokensBytes.size).toLong(),
                        estimatedRuntimeRamMb = 140,
                        supportsDialects = setOf("en-US"),
                        license = "MIT",
                        deviceVerified = false,
                        files =
                            listOf(
                                ModelFileSpec(
                                    "encoder_model.ort",
                                    "moonshine-tiny-en-encoder_model.ort",
                                    tinyBytes.size.toLong(),
                                    sha256(tinyBytes),
                                ),
                                ModelFileSpec(
                                    "tokens.txt",
                                    "moonshine-tiny-en-tokens.txt",
                                    tokensBytes.size.toLong(),
                                    sha256(tokensBytes),
                                ),
                            ),
                    ),
                    VoiceModelSpec(
                        id = VoiceModelManifest.MODEL_ID_BASE,
                        displayName = "Base",
                        tier = ChipClass.CLASS_B,
                        architecture = VoiceModelArchitecture.MOONSHINE_V2,
                        languageTag = "en",
                        diskBytes = (baseBytes.size + tokensBytes.size).toLong(),
                        estimatedRuntimeRamMb = 290,
                        supportsDialects = setOf("en-US"),
                        license = "MIT",
                        deviceVerified = false,
                        files =
                            listOf(
                                ModelFileSpec(
                                    "encoder_model.ort",
                                    "moonshine-base-en-encoder_model.ort",
                                    baseBytes.size.toLong(),
                                    sha256(baseBytes),
                                ),
                                ModelFileSpec(
                                    "tokens.txt",
                                    "moonshine-base-en-tokens.txt",
                                    tokensBytes.size.toLong(),
                                    sha256(tokensBytes),
                                ),
                            ),
                    ),
                ),
        )

    @Test
    fun `promoteFromStaging verifies sha256 reconciles tamper and protects activeModelId`() {
        val root = tempFolder.newFolder("voice_models")
        val store = VoiceModelStore(root)
        val tinyEnc = "tiny-encoder-payload".toByteArray()
        val baseEnc = "base-encoder-payload-larger".toByteArray()
        val tokens = "tok\n".toByteArray()
        val manifest = testManifest(tinyEnc, baseEnc, tokens)
        val tinySpec = manifest.findModel(VoiceModelManifest.MODEL_ID_TINY)!!

        // Tampered staging file must fail promotion
        val badStage = tempFolder.newFolder("bad_stage")
        File(badStage, "encoder_model.ort").writeBytes("corrupted".toByteArray())
        File(badStage, "tokens.txt").writeBytes(tokens)
        assertTrue(store.promoteFromStaging(tinySpec, badStage).isFailure)
        assertFalse(store.isModelInstalled(manifest, tinySpec.id))

        // Valid staging promotes atomically and registers installed record
        val goodStage = tempFolder.newFolder("good_stage")
        File(goodStage, "encoder_model.ort").writeBytes(tinyEnc)
        File(goodStage, "tokens.txt").writeBytes(tokens)
        assertTrue(store.promoteFromStaging(tinySpec, goodStage).isSuccess)
        assertTrue(store.isModelInstalled(manifest, tinySpec.id))

        // Active model cannot be deleted while in use
        store.activeModelId = tinySpec.id
        assertFalse(store.deleteModel(tinySpec.id))
        store.activeModelId = null

        // Tampered installed file is caught and pruned on reconciliation
        File(store.modelDir(tinySpec.id), "encoder_model.ort").writeBytes("x".toByteArray())
        assertEquals(emptySet<String>(), store.installedModelIds(manifest))

        // Re-promote clean and verify deleteModel works when inactive
        val cleanStage = tempFolder.newFolder("clean_stage")
        File(cleanStage, "encoder_model.ort").writeBytes(tinyEnc)
        File(cleanStage, "tokens.txt").writeBytes(tokens)
        assertTrue(store.promoteFromStaging(tinySpec, cleanStage).isSuccess)
        assertTrue(store.deleteModel(tinySpec.id))
        assertFalse(store.isModelInstalled(manifest, tinySpec.id))
    }

    @Test
    fun `findMatchingSpec disambiguates tiny vs base sharing identical localNames by size`() {
        val root = tempFolder.newFolder("voice_models_disambiguate")
        val store = VoiceModelStore(root)
        val tinyEnc = "tiny-encoder".toByteArray()
        val baseEnc = "base-encoder-with-more-bytes".toByteArray()
        val tokens = "tok\n".toByteArray()
        val manifest = testManifest(tinyEnc, baseEnc, tokens)

        val baseSelected =
            listOf(
                VoiceModelStore.SelectedFile("encoder_model.ort", baseEnc.size.toLong()),
                VoiceModelStore.SelectedFile("tokens.txt", tokens.size.toLong()),
            )
        val matched = store.findMatchingSpec(manifest, baseSelected)
        assertEquals(VoiceModelManifest.MODEL_ID_BASE, matched?.id)
    }

    @Test
    fun `installSideloadedFiles copies verifies and cleans up staging on failure`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = tempFolder.newFolder("voice_models_saf")
        val store = VoiceModelStore(root)
        val tinyEnc = "tiny-saf-encoder".toByteArray()
        val baseEnc = "base-saf-encoder-payload".toByteArray()
        val tokens = "tok\n".toByteArray()
        val manifest = testManifest(tinyEnc, baseEnc, tokens)

        val srcDir = tempFolder.newFolder("saf_src")
        val encFile = File(srcDir, "encoder_model.ort").apply { writeBytes(tinyEnc) }
        val tokFile = File(srcDir, "tokens.txt").apply { writeBytes(tokens) }
        val badEncDir = File(srcDir, "bad_dir").apply { mkdirs() }
        val corruptFile =
            File(badEncDir, "encoder_model.ort").apply {
                writeBytes(ByteArray(baseEnc.size) { 0x41 })
            }

        Robolectric
            .buildContentProvider(FakeSafProvider::class.java)
            .create("test.saf.provider")
        FakeSafProvider.files["/tiny/encoder_model.ort"] = encFile
        FakeSafProvider.files["/tiny/tokens.txt"] = tokFile
        FakeSafProvider.files["/bad/encoder_model.ort"] = corruptFile

        val res =
            store.installSideloadedFiles(
                manifest = manifest,
                uris =
                    listOf(
                        Uri.parse("content://test.saf.provider/tiny/encoder_model.ort"),
                        Uri.parse("content://test.saf.provider/tiny/tokens.txt"),
                    ),
                resolver = ctx.contentResolver,
            )
        assertTrue(res.exceptionOrNull()?.message ?: "ok", res.isSuccess)
        assertEquals(VoiceModelManifest.MODEL_ID_TINY, res.getOrNull()?.id)

        // Tampered file matching exact length must fail SHA-256 and leave zero staging leakage
        val badRes =
            store.installSideloadedFiles(
                manifest = manifest,
                uris =
                    listOf(
                        Uri.parse("content://test.saf.provider/bad/encoder_model.ort"),
                        Uri.parse("content://test.saf.provider/tiny/tokens.txt"),
                    ),
                resolver = ctx.contentResolver,
            )
        assertTrue(badRes.isFailure)
        val stagingLeftovers = File(root, ".staging").listFiles().orEmpty()
        assertEquals(0, stagingLeftovers.size)
    }

    @Test
    fun `deleteModel and promoteFromStaging invoke releaseActiveSessions when active`() {
        val root = tempFolder.newFolder("voice_models_release_hook")
        val store = VoiceModelStore(root)
        val tinyEnc = "tiny-encoder-payload".toByteArray()
        val baseEnc = "base-encoder-payload-larger".toByteArray()
        val tokens = "tok\n".toByteArray()
        val manifest = testManifest(tinyEnc, baseEnc, tokens)
        val tinySpec = manifest.findModel(VoiceModelManifest.MODEL_ID_TINY)!!

        val initialStage = tempFolder.newFolder("initial_stage")
        File(initialStage, "encoder_model.ort").writeBytes(tinyEnc)
        File(initialStage, "tokens.txt").writeBytes(tokens)
        assertTrue(store.promoteFromStaging(tinySpec, initialStage).isSuccess)

        var releaseCalls = 0
        val releasingHook: () -> Unit = {
            releaseCalls++
            store.activeModelId = null
        }
        store.registerSessionReleaseHook(releasingHook)

        // Unsafe ID must not trigger session release.
        assertFalse(store.deleteModel("../evil"))
        assertEquals(0, releaseCalls)

        // Promote while active invokes releaseActiveSessions() and succeeds once released.
        store.activeModelId = tinySpec.id
        val repromoteStage = tempFolder.newFolder("repromote_stage")
        File(repromoteStage, "encoder_model.ort").writeBytes(tinyEnc)
        File(repromoteStage, "tokens.txt").writeBytes(tokens)
        assertTrue(store.promoteFromStaging(tinySpec, repromoteStage).isSuccess)
        assertEquals(1, releaseCalls)

        // Delete while active invokes releaseActiveSessions() and succeeds once released.
        store.activeModelId = tinySpec.id
        assertTrue(store.deleteModel(tinySpec.id))
        assertEquals(2, releaseCalls)
        assertFalse(store.isModelInstalled(manifest, tinySpec.id))

        // If a session remains active after the hook runs, both delete and promote still fail.
        val restoreStage = tempFolder.newFolder("restore_stage")
        File(restoreStage, "encoder_model.ort").writeBytes(tinyEnc)
        File(restoreStage, "tokens.txt").writeBytes(tokens)
        assertTrue(store.promoteFromStaging(tinySpec, restoreStage).isSuccess)

        var stubbornCalls = 0
        store.registerSessionReleaseHook { stubbornCalls++ }
        store.activeModelId = tinySpec.id

        val blockedStage = tempFolder.newFolder("blocked_stage")
        File(blockedStage, "encoder_model.ort").writeBytes(tinyEnc)
        File(blockedStage, "tokens.txt").writeBytes(tokens)
        assertTrue(store.promoteFromStaging(tinySpec, blockedStage).isFailure)
        assertEquals(1, stubbornCalls)
        assertFalse(store.deleteModel(tinySpec.id))
        assertEquals(2, stubbornCalls)
        assertTrue(store.isModelInstalled(manifest, tinySpec.id))
    }

    class FakeSafProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            val file = files[uri.path] ?: return null
            val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
            // Omit SIZE on tokens.txt to exercise measureUriSize() ContentResolver fallback too
            val reportedSize: Any? =
                if (file.name == "tokens.txt") null else file.length()
            cursor.addRow(arrayOf(file.name, reportedSize))
            return cursor
        }

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? {
            val file = files[uri.path] ?: return null
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        companion object {
            val files = HashMap<String, File>()
        }
    }
}
