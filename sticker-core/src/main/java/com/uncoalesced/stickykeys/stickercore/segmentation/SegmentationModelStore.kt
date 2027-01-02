// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.segmentation

import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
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
 * Manages local storage, SHA-256 verification, atomic staging, sideload import,
 * deletion, and selected-tier persistence for on-device ONNX segmentation models
 * under `filesDir/segmentation_models/`.
 */
@Singleton
class SegmentationModelStore(
    private val modelsRootDir: File,
    private val prefs: SharedPreferences? = null,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        modelsRootDir = File(context.filesDir, SEGMENTATION_MODELS_DIR),
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    private val stagingRootDir: File get() = File(modelsRootDir, STAGING_DIR)
    private val registryFile: File get() = File(modelsRootDir, REGISTRY_FILE)
    private val lock = Any()

    @Volatile
    private var inMemorySelectedTier: SegmentationTier = SegmentationTier.FAST

    @Volatile
    var activeModelId: String? = null

    @Volatile
    private var sessionReleaseHook: ((String) -> Unit)? = null

    fun registerSessionReleaseHook(hook: (String) -> Unit) {
        sessionReleaseHook = hook
    }

    fun clearSessionReleaseHook(hook: (String) -> Unit) {
        if (sessionReleaseHook === hook) {
            sessionReleaseHook = null
        }
    }

    fun getSelectedTier(): SegmentationTier {
        val stored = prefs?.getString(KEY_SELECTED_TIER, null)
        return if (stored != null) SegmentationTier.fromStored(stored) else inMemorySelectedTier
    }

    fun setSelectedTier(tier: SegmentationTier) {
        inMemorySelectedTier = tier
        prefs?.edit()?.putString(KEY_SELECTED_TIER, tier.name)?.apply()
    }

    /**
     * Resolves the best installed model to use: the user's selected tier if installed,
     * otherwise the highest-quality installed tier, or null if none are downloaded.
     */
    fun resolveInstalledModel(
        manifest: SegmentationManifest,
        preferredTier: SegmentationTier = getSelectedTier(),
    ): SegmentationModelSpec? {
        val installed = installedModelIds(manifest)
        if (installed.isEmpty()) return null
        val preferred = manifest.findByTier(preferredTier)
        if (preferred != null && preferred.id in installed) return preferred
        return manifest.models
            .filter { it.id in installed }
            .maxByOrNull { it.tier.ordinal }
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

    fun modelFile(spec: SegmentationModelSpec): File {
        val primary = spec.files.first()
        return File(modelDir(spec.id), primary.localName)
    }

    fun listInstalledModels(manifest: SegmentationManifest): List<InstalledSegmentationRecord> =
        synchronized(lock) {
            ensureRootDirs()
            val records = readRegistry()
            val valid = mutableListOf<InstalledSegmentationRecord>()
            var changed = false

            for (record in records) {
                val spec = manifest.findModel(record.modelId)
                val dir = modelDir(record.modelId)
                if (spec == null || !dir.isDirectory || !matchesDisk(spec, dir, record)) {
                    if (spec != null && dir.isDirectory && verifyDirectoryIntegrity(spec, dir)) {
                        valid.add(buildRecord(spec, dir))
                        changed = true
                        continue
                    }
                    changed = true
                    if (dir.exists() && record.modelId != activeModelId) {
                        dir.deleteRecursively()
                    }
                    continue
                }
                valid.add(record)
            }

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

    fun installedModelIds(manifest: SegmentationManifest): Set<String> =
        listInstalledModels(manifest).mapTo(HashSet()) { it.modelId }

    fun isModelInstalled(
        manifest: SegmentationManifest,
        modelId: String,
    ): Boolean = modelId in installedModelIds(manifest)

    fun promoteFromStaging(
        spec: SegmentationModelSpec,
        sourceDir: File,
    ): Result<InstalledSegmentationRecord> =
        synchronized(lock) {
            if (!verifyDirectoryIntegrity(spec, sourceDir)) {
                return Result.failure(
                    IllegalStateException(
                        "SHA-256 or byte size verification failed for ${spec.id}",
                    ),
                )
            }
            sessionReleaseHook?.invoke(spec.id)
            if (activeModelId == spec.id) {
                return Result.failure(
                    IllegalStateException("Cannot replace active model ${spec.id} while running"),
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

    fun deleteModel(modelId: String): Boolean =
        synchronized(lock) {
            if (!isSafeId(modelId)) return false
            sessionReleaseHook?.invoke(modelId)
            if (activeModelId == modelId) return false
            val dir = modelDir(modelId)
            val removed = !dir.exists() || dir.deleteRecursively()
            val next = readRegistry().filterNot { it.modelId == modelId }
            writeRegistry(next)
            removed
        }

    /**
     * Imports a user-selected local `.onnx` file via Android SAF. Matches against manifest specs
     * by byte size and/or filename and verifies SHA-256 before atomic promotion.
     */
    fun installSideloadedModel(
        manifest: SegmentationManifest,
        uri: Uri,
        resolver: ContentResolver,
    ): Result<SegmentationModelSpec> {
        val (displayName, reportedSize) = queryDisplayNameAndSize(resolver, uri)
        val maxBytes = manifest.models.maxOfOrNull { it.diskBytes } ?: 0L
        val sizeBytes =
            if (reportedSize != null && reportedSize > 0L) {
                reportedSize
            } else {
                measureUriSize(resolver, uri, maxBytes)
            } ?: return Result.failure(
                IllegalArgumentException("Could not determine selected file size"),
            )

        val name = displayName ?: uri.lastPathSegment.orEmpty()
        val candidate =
            manifest.models.firstOrNull { spec ->
                val f = spec.files.singleOrNull() ?: return@firstOrNull false
                val nameMatch =
                    name.equals(f.localName, ignoreCase = true) ||
                        name.equals(f.releaseAssetName, ignoreCase = true)
                nameMatch && sizeBytes == f.sizeBytes
            } ?: manifest.models.firstOrNull { spec ->
                val f = spec.files.singleOrNull() ?: return@firstOrNull false
                sizeBytes == f.sizeBytes
            } ?: return Result.failure(
                IllegalArgumentException(
                    "Selected file does not match any supported FluxBoard cutout model.",
                ),
            )

        val fileSpec = candidate.files.single()
        val stageDir =
            File(stagingRootDir, "${candidate.id}-sideload-${System.currentTimeMillis()}").apply {
                mkdirs()
            }
        var promoted = false
        return try {
            val dest = File(stageDir, fileSpec.localName)
            resolver.openInputStream(uri)?.use { input ->
                copyWithLimit(input, dest, fileSpec.sizeBytes)
            } ?: return Result.failure(IllegalStateException("Could not open $name"))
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

    fun verifyDirectoryIntegrity(
        spec: SegmentationModelSpec,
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
        spec: SegmentationModelSpec,
        dir: File,
        record: InstalledSegmentationRecord,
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
        spec: SegmentationModelSpec,
        dir: File,
    ): InstalledSegmentationRecord {
        val sizes = HashMap<String, Long>(spec.files.size)
        val mtimes = HashMap<String, Long>(spec.files.size)
        var total = 0L
        for (fSpec in spec.files) {
            val f = File(dir, fSpec.localName)
            sizes[fSpec.localName] = f.length()
            mtimes[fSpec.localName] = f.lastModified()
            total += f.length()
        }
        return InstalledSegmentationRecord(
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

    private fun readRegistry(): List<InstalledSegmentationRecord> {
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
                        InstalledSegmentationRecord(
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

    private fun writeRegistry(records: List<InstalledSegmentationRecord>) {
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
        maxBytes: Long,
    ): Long? =
        runCatching {
            resolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(COPY_BUFFER_BYTES)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) return null
                }
                total
            }
        }.getOrNull()

    companion object {
        const val SEGMENTATION_MODELS_DIR = "segmentation_models"
        private const val PREFS_NAME = "segmentation_prefs"
        private const val KEY_SELECTED_TIER = "selected_tier"
        private const val STAGING_DIR = ".staging"
        private const val REGISTRY_FILE = "installed_models.json"
        private const val COPY_BUFFER_BYTES = 64 * 1024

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
