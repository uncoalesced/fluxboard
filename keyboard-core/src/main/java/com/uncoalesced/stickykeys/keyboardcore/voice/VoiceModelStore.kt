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
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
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
    private var cachedVerifiedVad: VerifiedVadCache? = null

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

    fun sharedVadDir(): File = File(modelsRootDir, SHARED_VAD_DIR)

    fun sharedVadFile(filenameRaw: String = SHARED_VAD_FILENAME): File {
        require(isSafeId(filenameRaw)) { "Unsafe VAD filename: $filenameRaw" }
        return File(sharedVadDir(), filenameRaw)
    }

    fun tinyAsrModelFile(
        packId: String,
        filenameRaw: String = "$packId.tzf",
    ): File {
        require(isSafeId(filenameRaw)) { "Unsafe TinyASR filename: $filenameRaw" }
        return File(modelDir(packId), filenameRaw)
    }

    fun isSharedVadInstalled(vad: TinyAsrVadAsset): Boolean =
        synchronized(lock) {
            val f = sharedVadFile(vad.filenameRaw)
            if (!f.isFile) {
                cachedVerifiedVad = null
                return false
            }
            val length = f.length()
            if (length != vad.rawBytes) {
                cachedVerifiedVad = null
                return false
            }
            val path = f.absolutePath
            val mtime = f.lastModified()
            val cached = cachedVerifiedVad
            if (cached != null &&
                cached.path == path &&
                cached.length == length &&
                cached.lastModified == mtime &&
                cached.expectedSha256.equals(vad.rawSha256, ignoreCase = true)
            ) {
                return true
            }
            val verified = sha256Hex(f).equals(vad.rawSha256, ignoreCase = true)
            cachedVerifiedVad =
                if (verified) {
                    VerifiedVadCache(
                        path = path,
                        length = length,
                        lastModified = mtime,
                        expectedSha256 = vad.rawSha256,
                    )
                } else {
                    null
                }
            verified
        }

    /**
     * Verifies a downloaded `.gz` archive against [expectedGzBytes] and [expectedGzSha256],
     * stream-decompresses it to a temporary file while checking [expectedRawBytes] and
     * [expectedRawSha256], atomically renames the verified output to [targetFile], and
     * deletes [gzFile].
     */
    fun installGzippedAssetAtomically(
        gzFile: File,
        expectedGzBytes: Long,
        expectedGzSha256: String,
        expectedRawBytes: Long,
        expectedRawSha256: String,
        targetFile: File,
    ): Result<File> =
        runCatching {
            if (!gzFile.isFile || gzFile.length() != expectedGzBytes) {
                throw IllegalStateException(
                    "Compressed size mismatch for ${gzFile.name}: " +
                        "expected $expectedGzBytes, got ${gzFile.length()}",
                )
            }
            val actualGzHash = sha256Hex(gzFile)
            if (!actualGzHash.equals(expectedGzSha256, ignoreCase = true)) {
                throw IllegalStateException("Compressed SHA-256 mismatch for ${gzFile.name}")
            }

            targetFile.parentFile?.mkdirs()
            val tmpRaw = File(targetFile.parentFile, "${targetFile.name}.tmp")
            if (tmpRaw.exists()) tmpRaw.delete()

            val digest = MessageDigest.getInstance("SHA-256")
            var rawTotal = 0L
            val buf = ByteArray(COPY_BUFFER_BYTES)
            try {
                GZIPInputStream(gzFile.inputStream().buffered()).use { gzipIn ->
                    FileOutputStream(tmpRaw).use { rawOut ->
                        while (true) {
                            val n = gzipIn.read(buf)
                            if (n <= 0) break
                            rawTotal += n
                            if (rawTotal > expectedRawBytes) {
                                throw IllegalStateException(
                                    "Decompressed size exceeded $expectedRawBytes bytes for ${targetFile.name}",
                                )
                            }
                            digest.update(buf, 0, n)
                            rawOut.write(buf, 0, n)
                        }
                    }
                }
                if (rawTotal != expectedRawBytes) {
                    throw IllegalStateException(
                        "Decompressed size mismatch for ${targetFile.name}: " +
                            "expected $expectedRawBytes, got $rawTotal",
                    )
                }
                val actualRawHash = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualRawHash.equals(expectedRawSha256, ignoreCase = true)) {
                    throw IllegalStateException(
                        "Decompressed SHA-256 mismatch for ${targetFile.name}",
                    )
                }
                Files.move(
                    tmpRaw.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
                gzFile.delete()
                targetFile
            } catch (t: Throwable) {
                if (tmpRaw.exists()) tmpRaw.delete()
                throw t
            }
        }

    fun installSharedVadFromGzip(
        gzFile: File,
        vad: TinyAsrVadAsset,
    ): Result<File> =
        synchronized(lock) {
            cachedVerifiedVad = null
            ensureRootDirs()
            installGzippedAssetAtomically(
                gzFile = gzFile,
                expectedGzBytes = vad.gzBytes,
                expectedGzSha256 = vad.gzSha256,
                expectedRawBytes = vad.rawBytes,
                expectedRawSha256 = vad.rawSha256,
                targetFile = sharedVadFile(vad.filenameRaw),
            )
        }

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

    fun installedModelIds(manifest: VoiceModelManifest): Set<String> {
        val records = listInstalledModels(manifest)
        val hasTinyAsrRecord =
            records.any { record ->
                manifest.findModel(record.modelId)?.architecture == VoiceModelArchitecture.TINYASR
            }
        val tinyAsrVad = manifest.tinyAsrManifest?.vad
        val vadReady = !hasTinyAsrRecord || tinyAsrVad == null || isSharedVadInstalled(tinyAsrVad)
        return records
            .filter { record ->
                val spec = manifest.findModel(record.modelId)
                spec != null &&
                    (spec.architecture != VoiceModelArchitecture.TINYASR || vadReady)
            }.mapTo(HashSet()) { it.modelId }
    }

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

        // Disambiguate models that share identical localNames (Moonshine Tiny vs Base) by exact
        // size, falling back to a bounded ContentResolver read when OpenableColumns.SIZE is absent.
        val maxAllowedFileBytes = maxManifestFileBytes(manifest)
        val resolvedUris =
            selectedUris.map { item ->
                if (item.sizeBytes != null && item.sizeBytes > 0L) {
                    item
                } else {
                    val measured = measureUriSize(resolver, item.uri, maxAllowedFileBytes)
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

        val vadAsset =
            if (candidate.architecture == VoiceModelArchitecture.TINYASR) {
                manifest.tinyAsrManifest?.vad
            } else {
                null
            }
        var vadMatch: SelectedUri? = null
        var vadMatchIsGzip = false
        if (vadAsset != null && !isSharedVadInstalled(vadAsset)) {
            val rawVad =
                resolvedUris.firstOrNull { item ->
                    item.name == vadAsset.filenameRaw && item.sizeBytes == vadAsset.rawBytes
                }
            val gzVad =
                resolvedUris.firstOrNull { item ->
                    item.name == vadAsset.filenameGz && item.sizeBytes == vadAsset.gzBytes
                }
            if (rawVad != null) {
                vadMatch = rawVad
                vadMatchIsGzip = false
            } else if (gzVad != null) {
                vadMatch = gzVad
                vadMatchIsGzip = true
            } else {
                return Result.failure(
                    IllegalArgumentException(
                        "TinyASR requires ${vadAsset.filenameRaw} " +
                            "(or ${vadAsset.filenameGz}) alongside ${candidate.id}.tzf",
                    ),
                )
            }
        }

        val stageDir =
            File(stagingRootDir, "${candidate.id}-sideload-${System.currentTimeMillis()}")
        stageDir.mkdirs()
        var promoted = false
        return try {
            if (vadAsset != null && vadMatch != null) {
                if (vadMatchIsGzip) {
                    val gzVadFile = File(stageDir, vadAsset.filenameGz)
                    resolver.openInputStream(vadMatch.uri)?.use { input ->
                        copyWithLimit(input, gzVadFile, vadAsset.gzBytes)
                    } ?: return Result.failure(
                        IllegalStateException("Could not open ${vadMatch.name}"),
                    )
                    installSharedVadFromGzip(gzVadFile, vadAsset).getOrThrow()
                } else {
                    val rawVadStage = File(stageDir, vadAsset.filenameRaw)
                    resolver.openInputStream(vadMatch.uri)?.use { input ->
                        copyWithLimit(input, rawVadStage, vadAsset.rawBytes)
                    } ?: return Result.failure(
                        IllegalStateException("Could not open ${vadMatch.name}"),
                    )
                    if (rawVadStage.length() != vadAsset.rawBytes ||
                        !sha256Hex(rawVadStage).equals(vadAsset.rawSha256, ignoreCase = true)
                    ) {
                        throw IllegalStateException(
                            "SHA-256 or byte size verification failed for ${vadAsset.filenameRaw}",
                        )
                    }
                    synchronized(lock) {
                        cachedVerifiedVad = null
                        ensureRootDirs()
                        val targetVad = sharedVadFile(vadAsset.filenameRaw)
                        targetVad.parentFile?.mkdirs()
                        Files.move(
                            rawVadStage.toPath(),
                            targetVad.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    }
                }
            }

            for (fileSpec in candidate.files) {
                val rawMatch =
                    resolvedUris.firstOrNull { item ->
                        val nameMatches =
                            item.name == fileSpec.localName ||
                                item.name == fileSpec.releaseAssetName
                        nameMatches && item.sizeBytes == fileSpec.sizeBytes
                    }
                val gzBytes = fileSpec.compressedSizeBytes
                val gzSha = fileSpec.compressedSha256
                val gzMatch =
                    if (gzBytes != null && !gzSha.isNullOrBlank()) {
                        resolvedUris.firstOrNull { item ->
                            item.name == fileSpec.releaseAssetName && item.sizeBytes == gzBytes
                        }
                    } else {
                        null
                    }
                if (rawMatch != null) {
                    val dest = File(stageDir, fileSpec.localName)
                    resolver.openInputStream(rawMatch.uri)?.use { input ->
                        copyWithLimit(input, dest, fileSpec.sizeBytes)
                    } ?: return Result.failure(
                        IllegalStateException("Could not open ${rawMatch.name}"),
                    )
                } else if (gzMatch != null && gzBytes != null && !gzSha.isNullOrBlank()) {
                    val gzDest = File(stageDir, fileSpec.releaseAssetName)
                    resolver.openInputStream(gzMatch.uri)?.use { input ->
                        copyWithLimit(input, gzDest, gzBytes)
                    } ?: return Result.failure(
                        IllegalStateException("Could not open ${gzMatch.name}"),
                    )
                    installGzippedAssetAtomically(
                        gzFile = gzDest,
                        expectedGzBytes = gzBytes,
                        expectedGzSha256 = gzSha,
                        expectedRawBytes = fileSpec.sizeBytes,
                        expectedRawSha256 = fileSpec.sha256,
                        targetFile = File(stageDir, fileSpec.localName),
                    ).getOrThrow()
                } else {
                    return Result.failure(
                        IllegalArgumentException("Missing required file: ${fileSpec.localName}"),
                    )
                }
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
                    val rawMatches =
                        (
                            item.name == fileSpec.localName ||
                                item.name == fileSpec.releaseAssetName
                        ) &&
                            item.sizeBytes == fileSpec.sizeBytes
                    val gzMatches =
                        fileSpec.compressedSizeBytes != null &&
                            item.name == fileSpec.releaseAssetName &&
                            item.sizeBytes == fileSpec.compressedSizeBytes
                    rawMatches || gzMatches
                }
            }
        }

    private fun maxManifestFileBytes(manifest: VoiceModelManifest): Long {
        var maxBytes = 0L
        for (model in manifest.models) {
            for (file in model.files) {
                if (file.sizeBytes > maxBytes) maxBytes = file.sizeBytes
                val gz = file.compressedSizeBytes
                if (gz != null && gz > maxBytes) maxBytes = gz
            }
        }
        manifest.tinyAsrManifest?.vad?.let { vad ->
            if (vad.rawBytes > maxBytes) maxBytes = vad.rawBytes
            if (vad.gzBytes > maxBytes) maxBytes = vad.gzBytes
        }
        return maxBytes
    }

    private data class VerifiedVadCache(
        val path: String,
        val length: Long,
        val lastModified: Long,
        val expectedSha256: String,
    )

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
        maxBytes: Long,
    ): Long? {
        if (maxBytes <= 0L) return null
        return runCatching {
            resolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(COPY_BUFFER_BYTES)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        return@use null
                    }
                }
                total
            }
        }.getOrNull()
    }

    companion object {
        const val VOICE_MODELS_DIR = "voice_models"
        const val SHARED_VAD_DIR = "silero_vad"
        const val SHARED_VAD_FILENAME = "silero_vad.onnx"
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
