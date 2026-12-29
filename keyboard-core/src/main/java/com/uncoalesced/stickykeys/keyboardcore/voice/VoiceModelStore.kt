// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages local storage, SHA-256 integrity, atomic staging, sideloading,
 * and reconciliation for offline STT models under `filesDir/voice_models/`.
 */
@Singleton
class VoiceModelStore(
    private val modelsRootDir: File,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(File(context.filesDir, VOICE_MODELS_DIR))

    private val stagingRootDir: File get() = File(modelsRootDir, STAGING_DIR)
    private val registryFile: File get() = File(modelsRootDir, REGISTRY_FILE)
    private val lock = Any()

    @Volatile
    var activeModelId: String? = null

    @Volatile
    private var sessionReleaseHook: (() -> Unit)? = null

    fun registerSessionReleaseHook(hook: () -> Unit) {
        sessionReleaseHook = hook
    }

    fun clearSessionReleaseHook(hook: () -> Unit) {
        if (sessionReleaseHook === hook) {
            sessionReleaseHook = null
        }
    }

    fun releaseActiveSessions() {
        sessionReleaseHook?.invoke()
    }

    fun modelDir(modelId: String): File {
        require(isSafeId(modelId)) { "Unsafe model id: $modelId" }
        return File(modelsRootDir, modelId)
    }

    fun stagingDir(modelId: String): File {
        require(isSafeId(modelId)) { "Unsafe model id: $modelId" }
        return File(stagingRootDir, modelId)
    }

    fun partialDownloadFile(
        modelId: String,
        localName: String,
    ): File = File(stagingDir(modelId), "$localName.part")

    /**
     * Reconciles `installed_models.json` with disk sizes and mtimes so partial/corrupted
     * or manually removed directories cannot pass as installed.
     */
    fun listInstalledModels(manifest: VoiceModelManifest): List<InstalledModelRecord> =
        synchronized(lock) {
            ensureRootDirs()
            val records = readRegistry()
            val valid = mutableListOf<InstalledModelRecord>()
            var changed = false

            for (record in records) {
                val spec = manifest.findModel(record.modelId)
                val dir = modelDir(record.modelId)
                if (spec == null || !dir.isDirectory) {
                    changed = true
                    if (dir.exists() && record.modelId != activeModelId) {
                        dir.deleteRecursively()
                    }
                    continue
                }
                if (!matchesDisk(spec, dir, record)) {
                    // Re-verify SHA-256 before deleting: filesystem mtime drift (backup/restore,
                    // OTA, or copy) must not wipe a valid installed voice model.
                    if (verifyDirectoryIntegrity(spec, dir)) {
                        valid.add(buildRecord(spec, dir))
                        changed = true
                        continue
                    }
                    changed = true
                    if (record.modelId != activeModelId) {
                        dir.deleteRecursively()
                    }
                    continue
                }
                valid.add(record)
            }

            // Pick up valid on-disk dirs missing from registry (e.g. restored/interrupted write).
            val registeredIds = valid.mapTo(HashSet()) { it.modelId }
            for (spec in manifest.models) {
                if (spec.id in registeredIds) continue
                val dir = modelDir(spec.id)
                if (dir.isDirectory && verifyDirectoryIntegrity(spec, dir)) {
                    valid.add(buildRecord(spec, dir))
                    changed = true
                }
            }

            if (changed) {
                writeRegistry(valid)
            }
            valid
        }

    fun installedModelIds(manifest: VoiceModelManifest): Set<String> =
        listInstalledModels(manifest).mapTo(HashSet()) { it.modelId }

    fun isModelInstalled(
        manifest: VoiceModelManifest,
        modelId: String,
    ): Boolean = modelId in installedModelIds(manifest)

    /**
     * Atomically promotes a verified staging directory into `voice_models/<modelId>/`.
     */
    fun promoteFromStaging(
        spec: VoiceModelSpec,
        sourceDir: File,
    ): Result<InstalledModelRecord> {
        if (isSafeId(spec.id) && activeModelId == spec.id) {
            releaseActiveSessions()
        }
        return synchronized(lock) {
            if (!verifyDirectoryIntegrity(spec, sourceDir)) {
                return Result.failure(
                    IllegalStateException(
                        "SHA-256 or byte size verification failed for ${spec.id}",
                    ),
                )
            }
            if (activeModelId == spec.id) {
                return Result.failure(
                    IllegalStateException("Cannot replace active model ${spec.id} while decoding"),
                )
            }
            ensureRootDirs()
            val target = modelDir(spec.id)
            val backup = File(modelsRootDir, "${spec.id}.bak")
            if (backup.exists()) backup.deleteRecursively()
            val backedUp = target.exists() && target.renameTo(backup)
            if (!backedUp && target.exists()) {
                target.deleteRecursively()
            }
            val updatedRecord =
                try {
                    if (!sourceDir.renameTo(target)) {
                        target.mkdirs()
                        for (fileSpec in spec.files) {
                            val src = File(sourceDir, fileSpec.localName)
                            val dst = File(target, fileSpec.localName)
                            src.copyTo(dst, overwrite = true)
                        }
                        sourceDir.deleteRecursively()
                    }
                    val record = buildRecord(spec, target)
                    val next = readRegistry().filterNot { it.modelId == spec.id } + record
                    writeRegistry(next)
                    record
                } catch (t: Throwable) {
                    if (target.exists()) target.deleteRecursively()
                    if (backedUp && backup.exists()) {
                        backup.renameTo(target)
                    }
                    throw t
                }
            if (backup.exists()) backup.deleteRecursively()

            Result.success(updatedRecord)
        }
    }

    /**
     * Deletes a downloaded model. Returns false if the model is currently active in memory.
     */
    fun deleteModel(modelId: String): Boolean {
        if (!isSafeId(modelId)) return false
        if (activeModelId == modelId) {
            releaseActiveSessions()
        }
        return synchronized(lock) {
            if (activeModelId == modelId) return false
            val dir = modelDir(modelId)
            val removed = !dir.exists() || dir.deleteRecursively()
            val next = readRegistry().filterNot { it.modelId == modelId }
            writeRegistry(next)
            removed
        }
    }

    /**
     * Imports user-selected model files via Android SAF (`OpenMultipleDocuments`).
     * Matches each selected file against manifest specs by filename (`localName` or
     * `releaseAssetName`) and verifies SHA-256 + exact byte length before installing.
     */
    fun installSideloadedFiles(
        manifest: VoiceModelManifest,
        uris: List<Uri>,
        resolver: ContentResolver,
    ): Result<VoiceModelSpec> {
        if (uris.isEmpty()) {
            return Result.failure(IllegalArgumentException("No files selected"))
        }

        // Group URIs with display filename and optional provider-reported byte size
        val selectedUris =
            uris.map { uri ->
                val (name, size) = queryDisplayNameAndSize(resolver, uri)
                SelectedUri(name ?: uri.lastPathSegment.orEmpty(), size, uri)
            }

        // Disambiguate models that share identical localNames (Moonshine Tiny vs Base) by exact size,
        // falling back to reading ContentResolver length only when a provider omits OpenableColumns.SIZE.
        val resolvedUris =
            selectedUris.map { item ->
                if (item.sizeBytes != null && item.sizeBytes > 0L) {
                    item
                } else {
                    val measured = measureUriSize(resolver, item.uri)
                    item.copy(sizeBytes = measured)
                }
            }

        val resolvedItems =
            resolvedUris.map { SelectedFile(it.name, it.sizeBytes) }
        val candidate =
            findMatchingSpec(manifest, resolvedItems) ?: return Result.failure(
                IllegalArgumentException(
                    "Selected files do not form a complete FluxBoard voice model set. " +
                        "Select all model files cleanly (encoder, decoder, tokens).",
                ),
            )

        val stageDir =
            File(stagingRootDir, "${candidate.id}-sideload-${System.currentTimeMillis()}")
        stageDir.mkdirs()
        var promoted = false
        return try {
            for (fileSpec in candidate.files) {
                val match =
                    resolvedUris.firstOrNull { item ->
                        val nameMatches =
                            item.name == fileSpec.localName ||
                                item.name == fileSpec.releaseAssetName
                        nameMatches && item.sizeBytes == fileSpec.sizeBytes
                    } ?: return Result.failure(
                        IllegalArgumentException("Missing required file: ${fileSpec.localName}"),
                    )
                val dest = File(stageDir, fileSpec.localName)
                resolver.openInputStream(match.uri)?.use { input ->
                    copyWithLimit(input, dest, fileSpec.sizeBytes)
                } ?: return Result.failure(
                    IllegalStateException("Could not open ${match.name}"),
                )
            }
            val outcome = promoteFromStaging(candidate, stageDir)
            promoted = outcome.isSuccess
            outcome.map { candidate }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            if (!promoted) {
                stageDir.deleteRecursively()
            }
        }
    }

    fun cleanupAbandonedStaging(activeDownloadModelIds: Set<String> = emptySet()) {
        synchronized(lock) {
            if (!stagingRootDir.isDirectory) return
            val cutoffMs = System.currentTimeMillis() - STALE_STAGING_MS
            stagingRootDir.listFiles()?.forEach { child ->
                if (child.name in activeDownloadModelIds) return@forEach
                val newestMtime =
                    if (child.isDirectory) {
                        val childMax = child.listFiles()?.maxOfOrNull { it.lastModified() }
                        maxOf(child.lastModified(), childMax ?: 0L)
                    } else {
                        child.lastModified()
                    }
                if (newestMtime < cutoffMs) {
                    child.deleteRecursively()
                }
            }
        }
    }

    fun verifyDirectoryIntegrity(
        spec: VoiceModelSpec,
        dir: File,
    ): Boolean {
        for (fileSpec in spec.files) {
            val f = File(dir, fileSpec.localName)
            if (!f.isFile || f.length() != fileSpec.sizeBytes) return false
            if (!sha256Hex(f).equals(fileSpec.sha256, ignoreCase = true)) return false
        }
        return true
    }

    private fun matchesDisk(
        spec: VoiceModelSpec,
        dir: File,
        record: InstalledModelRecord,
    ): Boolean {
        for (fileSpec in spec.files) {
            val f = File(dir, fileSpec.localName)
            if (!f.isFile || f.length() != fileSpec.sizeBytes) return false
            if (record.fileSizes[fileSpec.localName] != f.length()) return false
            if (record.fileMtimes[fileSpec.localName] != f.lastModified()) return false
        }
        return true
    }

    private fun buildRecord(
        spec: VoiceModelSpec,
        dir: File,
    ): InstalledModelRecord {
        val sizes = HashMap<String, Long>(spec.files.size)
        val mtimes = HashMap<String, Long>(spec.files.size)
        var total = 0L
        for (fSpec in spec.files) {
            val f = File(dir, fSpec.localName)
            sizes[fSpec.localName] = f.length()
            mtimes[fSpec.localName] = f.lastModified()
            total += f.length()
        }
        return InstalledModelRecord(
            modelId = spec.id,
            installedAtEpochMs = System.currentTimeMillis(),
            totalBytes = total,
            fileSizes = sizes,
            fileMtimes = mtimes,
        )
    }

    private fun ensureRootDirs() {
        modelsRootDir.mkdirs()
        stagingRootDir.mkdirs()
    }

    private fun readRegistry(): List<InstalledModelRecord> {
        if (!registryFile.isFile) return emptyList()
        return runCatching {
            val root = JSONObject(registryFile.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("installed") ?: return emptyList()
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val sizesObj = obj.getJSONObject("fileSizes")
                    val mtimesObj = obj.getJSONObject("fileMtimes")
                    val sizes = HashMap<String, Long>()
                    val mtimes = HashMap<String, Long>()
                    sizesObj.keys().forEach { k -> sizes[k] = sizesObj.getLong(k) }
                    mtimesObj.keys().forEach { k -> mtimes[k] = mtimesObj.getLong(k) }
                    add(
                        InstalledModelRecord(
                            modelId = obj.getString("modelId"),
                            installedAtEpochMs = obj.getLong("installedAtEpochMs"),
                            totalBytes = obj.getLong("totalBytes"),
                            fileSizes = sizes,
                            fileMtimes = mtimes,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeRegistry(records: List<InstalledModelRecord>) {
        ensureRootDirs()
        val arr = JSONArray()
        for (r in records) {
            val obj =
                JSONObject().apply {
                    put("modelId", r.modelId)
                    put("installedAtEpochMs", r.installedAtEpochMs)
                    put("totalBytes", r.totalBytes)
                    put("fileSizes", JSONObject(r.fileSizes))
                    put("fileMtimes", JSONObject(r.fileMtimes))
                }
            arr.put(obj)
        }
        val tmp = File(modelsRootDir, "$REGISTRY_FILE.tmp")
        tmp.writeText(JSONObject().put("installed", arr).toString(2), Charsets.UTF_8)
        Files.move(
            tmp.toPath(),
            registryFile.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
        )
    }

    private fun copyWithLimit(
        input: InputStream,
        dest: File,
        expectedBytes: Long,
    ) {
        val buf = ByteArray(COPY_BUFFER_BYTES)
        var total = 0L
        dest.outputStream().use { out ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > expectedBytes) {
                    throw IllegalArgumentException(
                        "File exceeds expected $expectedBytes bytes (${dest.name})",
                    )
                }
                out.write(buf, 0, read)
            }
        }
    }

    internal data class SelectedFile(
        val name: String,
        val sizeBytes: Long?,
    )

    internal fun findMatchingSpec(
        manifest: VoiceModelManifest,
        selected: List<SelectedFile>,
    ): VoiceModelSpec? =
        manifest.models.firstOrNull { spec ->
            spec.files.all { fileSpec ->
                selected.any { item ->
                    val nameMatches =
                        item.name == fileSpec.localName ||
                            item.name == fileSpec.releaseAssetName
                    nameMatches && item.sizeBytes == fileSpec.sizeBytes
                }
            }
        }

    private data class SelectedUri(
        val name: String,
        val sizeBytes: Long?,
        val uri: Uri,
    )

    private fun queryDisplayNameAndSize(
        resolver: ContentResolver,
        uri: Uri,
    ): Pair<String?, Long?> {
        val cursor =
            runCatching {
                resolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null,
                )
            }.getOrNull()
        return cursor?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIdx >= 0 && !c.isNull(nameIdx)) c.getString(nameIdx) else null
                val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else null
                name to size
            } else {
                null to null
            }
        } ?: (null to null)
    }

    private fun measureUriSize(
        resolver: ContentResolver,
        uri: Uri,
    ): Long? =
        runCatching {
            resolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(COPY_BUFFER_BYTES)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                }
                total
            }
        }.getOrNull()

    companion object {
        const val VOICE_MODELS_DIR = "voice_models"
        private const val STAGING_DIR = ".staging"
        private const val REGISTRY_FILE = "installed_models.json"
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private const val STALE_STAGING_MS = 60 * 60 * 1000L

        fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(COPY_BUFFER_BYTES)
            file.inputStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        private fun isSafeId(id: String): Boolean =
            id.isNotBlank() && !id.contains('/') && !id.contains('\\') && !id.contains("..")
    }
}
