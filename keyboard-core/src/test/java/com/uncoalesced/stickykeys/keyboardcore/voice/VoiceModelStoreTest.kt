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
        enBytes: ByteArray,
        frBytes: ByteArray,
    ): VoiceModelManifest =
        VoiceModelManifest(
            schemaVersion = 1,
            baseUrl = TinyAsrManifest.ALLOWED_TINYASR_BASE_URL,
            models =
                listOf(
                    VoiceModelSpec(
                        id = VoiceModelManifest.MODEL_ID_TINYASR_EN,
                        displayName = "TinyASR English",
                        tier = ChipClass.CLASS_A,
                        architecture = VoiceModelArchitecture.TINYASR,
                        languageTag = "en",
                        diskBytes = enBytes.size.toLong(),
                        estimatedRuntimeRamMb = 95,
                        supportsDialects = setOf("en-US"),
                        license = "Apache-2.0",
                        deviceVerified = true,
                        files =
                            listOf(
                                ModelFileSpec(
                                    localName = "model.tzf",
                                    releaseAssetName = "en-ru-uk.tzf",
                                    sizeBytes = enBytes.size.toLong(),
                                    sha256 = sha256(enBytes),
                                ),
                            ),
                    ),
                    VoiceModelSpec(
                        id = "fr-de",
                        displayName = "TinyASR FR/DE",
                        tier = ChipClass.CLASS_A,
                        architecture = VoiceModelArchitecture.TINYASR,
                        languageTag = "fr",
                        diskBytes = frBytes.size.toLong(),
                        estimatedRuntimeRamMb = 95,
                        supportsDialects = setOf("fr", "de"),
                        license = "Apache-2.0",
                        deviceVerified = true,
                        files =
                            listOf(
                                ModelFileSpec(
                                    localName = "model.tzf",
                                    releaseAssetName = "fr-de.tzf",
                                    sizeBytes = frBytes.size.toLong(),
                                    sha256 = sha256(frBytes),
                                ),
                            ),
                    ),
                ),
        )

    @Test
    fun `promoteFromStaging verifies sha256 reconciles tamper and protects activeModelId`() {
        val root = tempFolder.newFolder("voice_models")
        val store = VoiceModelStore(root)
        val enBytes = "tinyasr-en-payload".toByteArray()
        val frBytes = "tinyasr-fr-payload-larger".toByteArray()
        val manifest = testManifest(enBytes, frBytes)
        val enSpec = manifest.findModel(VoiceModelManifest.MODEL_ID_TINYASR_EN)!!

        // Tampered staging file must fail promotion
        val badStage = tempFolder.newFolder("bad_stage")
        File(badStage, "model.tzf").writeBytes("corrupted".toByteArray())
        assertTrue(store.promoteFromStaging(enSpec, badStage).isFailure)
        assertFalse(store.isModelInstalled(manifest, enSpec.id))

        // Valid staging promotes atomically and registers installed record
        val goodStage = tempFolder.newFolder("good_stage")
        File(goodStage, "model.tzf").writeBytes(enBytes)
        assertTrue(store.promoteFromStaging(enSpec, goodStage).isSuccess)
        assertTrue(store.isModelInstalled(manifest, enSpec.id))

        // Active model cannot be deleted while in use
        store.activeModelId = enSpec.id
        assertFalse(store.deleteModel(enSpec.id))
        store.activeModelId = null

        // Tampered installed file is caught and pruned on reconciliation
        File(store.modelDir(enSpec.id), "model.tzf").writeBytes("x".toByteArray())
        assertEquals(emptySet<String>(), store.installedModelIds(manifest))

        // Re-promote clean and verify deleteModel works when inactive
        val cleanStage = tempFolder.newFolder("clean_stage")
        File(cleanStage, "model.tzf").writeBytes(enBytes)
        assertTrue(store.promoteFromStaging(enSpec, cleanStage).isSuccess)
        assertTrue(store.deleteModel(enSpec.id))
        assertFalse(store.isModelInstalled(manifest, enSpec.id))
    }

    @Test
    fun `findMatchingSpec disambiguates packs sharing identical localNames by size`() {
        val root = tempFolder.newFolder("voice_models_disambiguate")
        val store = VoiceModelStore(root)
        val enBytes = "tinyasr-en".toByteArray()
        val frBytes = "tinyasr-fr-with-more-bytes".toByteArray()
        val manifest = testManifest(enBytes, frBytes)

        val frSelected =
            listOf(
                VoiceModelStore.SelectedFile("model.tzf", frBytes.size.toLong()),
            )
        val matched = store.findMatchingSpec(manifest, frSelected)
        assertEquals("fr-de", matched?.id)
    }

    @Test
    fun `installSideloadedFiles copies verifies and cleans up staging on failure`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = tempFolder.newFolder("voice_models_saf")
        val store = VoiceModelStore(root)
        val enBytes = "tinyasr-saf-en".toByteArray()
        val frBytes = "tinyasr-saf-fr-payload".toByteArray()
        val manifest = testManifest(enBytes, frBytes)

        val srcDir = tempFolder.newFolder("saf_src")
        val enFile = File(srcDir, "model.tzf").apply { writeBytes(enBytes) }
        val badDir = File(srcDir, "bad_dir").apply { mkdirs() }
        val corruptFile =
            File(badDir, "model.tzf").apply {
                writeBytes(ByteArray(frBytes.size) { 0x41 })
            }

        Robolectric
            .buildContentProvider(FakeSafProvider::class.java)
            .create("test.saf.provider")
        FakeSafProvider.files["/en/model.tzf"] = enFile
        FakeSafProvider.files["/bad/model.tzf"] = corruptFile

        val res =
            store.installSideloadedFiles(
                manifest = manifest,
                uris = listOf(Uri.parse("content://test.saf.provider/en/model.tzf")),
                resolver = ctx.contentResolver,
            )
        assertTrue(res.exceptionOrNull()?.message ?: "ok", res.isSuccess)
        assertEquals(VoiceModelManifest.MODEL_ID_TINYASR_EN, res.getOrNull()?.id)

        // Tampered file matching exact length must fail SHA-256 and leave zero staging leakage
        val badRes =
            store.installSideloadedFiles(
                manifest = manifest,
                uris = listOf(Uri.parse("content://test.saf.provider/bad/model.tzf")),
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
        val enBytes = "tinyasr-en-payload".toByteArray()
        val frBytes = "tinyasr-fr-payload-larger".toByteArray()
        val manifest = testManifest(enBytes, frBytes)
        val enSpec = manifest.findModel(VoiceModelManifest.MODEL_ID_TINYASR_EN)!!

        val initialStage = tempFolder.newFolder("initial_stage")
        File(initialStage, "model.tzf").writeBytes(enBytes)
        assertTrue(store.promoteFromStaging(enSpec, initialStage).isSuccess)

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
        store.activeModelId = enSpec.id
        val repromoteStage = tempFolder.newFolder("repromote_stage")
        File(repromoteStage, "model.tzf").writeBytes(enBytes)
        assertTrue(store.promoteFromStaging(enSpec, repromoteStage).isSuccess)
        assertEquals(1, releaseCalls)

        // Delete while active invokes releaseActiveSessions() and succeeds once released.
        store.activeModelId = enSpec.id
        assertTrue(store.deleteModel(enSpec.id))
        assertEquals(2, releaseCalls)
        assertFalse(store.isModelInstalled(manifest, enSpec.id))

        // If a session remains active after the hook runs, both delete and promote still fail.
        val restoreStage = tempFolder.newFolder("restore_stage")
        File(restoreStage, "model.tzf").writeBytes(enBytes)
        assertTrue(store.promoteFromStaging(enSpec, restoreStage).isSuccess)

        var stubbornCalls = 0
        store.registerSessionReleaseHook { stubbornCalls++ }
        store.activeModelId = enSpec.id

        val blockedStage = tempFolder.newFolder("blocked_stage")
        File(blockedStage, "model.tzf").writeBytes(enBytes)
        assertTrue(store.promoteFromStaging(enSpec, blockedStage).isFailure)
        assertEquals(1, stubbornCalls)
        assertFalse(store.deleteModel(enSpec.id))
        assertEquals(2, stubbornCalls)
        assertTrue(store.isModelInstalled(manifest, enSpec.id))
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
            // Omit SIZE on /en/model.tzf to exercise measureUriSize() fallback too.
            val reportedSize: Any? =
                if (uri.path == "/en/model.tzf") null else file.length()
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
