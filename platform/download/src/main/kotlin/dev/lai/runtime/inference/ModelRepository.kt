package dev.lai.runtime.inference

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.StatFs
import dev.lai.runtime.core.LaiJson
import dev.lai.runtime.privacy.DataClass
import dev.lai.runtime.privacy.DataFlowDirection
import dev.lai.runtime.privacy.LocalFirstPolicy
import dev.lai.runtime.privacy.NetworkDecision
import dev.lai.runtime.privacy.NetworkPurpose
import dev.lai.runtime.privacy.NetworkRequest
import dev.lai.runtime.workspace.ModelReclassificationPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class ModelRepository private constructor(
    context: Context,
    private val networkPolicy: LocalFirstPolicy,
    private val client: OkHttpClient,
) {
    constructor(context: Context) : this(context, LocalFirstPolicy(), defaultHttpClient())

    private val modelDir = File(context.noBackupFilesDir, "models").apply { mkdirs() }
    private val registryFile = File(modelDir, "registry.json")
    private val registryBackupFile = File(modelDir, "registry.json.bak")

    suspend fun list(): List<InstalledModel> = withContext(Dispatchers.IO) { readRegistry() }

    /**
     * Idempotently upgrades already-installed models whose SHA-256 now matches a canonical
     * reviewed-catalog id different from what they're currently registered under (docs/
     * device-results/2026-09-04-redmi-turbo-4-pro-opencl-revalidation.md — a model imported by an
     * older build, before the catalog recognized its digest, otherwise stays on a filename-derived
     * id forever). Pure decision in [ModelReclassificationPolicy]; only writes the registry file
     * when at least one entry actually changed, so a no-op pass never touches disk. Never renames
     * the underlying model file — only [InstalledModel.id] changes, [InstalledModel.fileName]
     * (what actually resolves the file) is untouched, so a currently-loaded model's open session
     * is unaffected; the caller is responsible for remapping any id-keyed state it holds (e.g. an
     * active model id) using the returned [ModelReclassificationPolicy.Plan.idRemap].
     */
    suspend fun reclassify(reviewedBySha256: Map<String, String>): ModelReclassificationPolicy.Plan =
        withContext(Dispatchers.IO) {
            val plan = ModelReclassificationPolicy().reclassify(readRegistry(), reviewedBySha256)
            if (plan.idRemap.isNotEmpty()) writeRegistry(plan.updatedRegistry)
            plan
        }

    suspend fun download(
        spec: ModelSpec,
        onProgress: (DownloadProgress) -> Unit = {},
    ): Result<InstalledModel> = withContext(Dispatchers.IO) {
        val job = coroutineContext[Job]
        val stillWanted: () -> Boolean = { job?.isActive != false }
        runCatchingCancellable {
            validateDownload(spec)
            modelDir.mkdirs()
            val partialFile = File(modelDir, "${spec.id}.gguf.part")
            var existingBytes = partialFile.takeIf(File::exists)?.length() ?: 0L
            if (existingBytes > MAX_MODEL_BYTES || spec.expectedBytes?.let { existingBytes > it } == true) {
                check(partialFile.delete()) { "Could not remove an oversized model staging file" }
                existingBytes = 0L
            }
            // A staging file that already has the full reviewed size is verified directly. Asking
            // the server for bytes past the end only produces HTTP 416 on every retry, which used
            // to leave a complete (or corrupt) download stuck forever.
            val alreadyComplete = existingBytes > 0 && spec.expectedBytes == existingBytes
            if (!alreadyComplete) {
                ensureStorageAvailable(spec.expectedBytes?.minus(existingBytes)?.coerceAtLeast(0))
                transfer(spec, partialFile, existingBytes, stillWanted, onProgress)
            }
            verifyAndActivate(
                id = spec.id,
                displayName = spec.displayName,
                expectedSha256 = requireNotNull(spec.sha256),
                expectedBytes = spec.expectedBytes,
                partialFile = partialFile,
                sourceLabel = spec.url,
            )
        }
    }

    private fun transfer(
        spec: ModelSpec,
        partialFile: File,
        existingBytes: Long,
        stillWanted: () -> Boolean,
        onProgress: (DownloadProgress) -> Unit,
    ) {
        val request = Request.Builder()
            .url(spec.url)
            .header("User-Agent", "LAI-Android/0.4")
            .apply { if (existingBytes > 0) header("Range", "bytes=$existingBytes-") }
            .build()
        val call = client.newCall(request)
        call.execute().use { response ->
            val decision = decideResume(
                existingBytes = existingBytes,
                responseCode = response.code,
                contentRangeStart = parseContentRangeStart(response.header("Content-Range")),
            )
            if (decision == ResumeDecision.RESTART_STAGING) {
                // The server ignored or mis-answered our Range request. Appending would splice
                // unrelated bytes into the staging file; start over from byte zero next attempt.
                partialFile.delete()
                throw IOException("Server did not resume at byte $existingBytes; restarting download")
            }
            check(response.isSuccessful) { "Download failed with HTTP ${response.code}" }
            reviewArtifactNetwork(response.request.url.toString(), requireNotNull(spec.sha256))
            val append = decision == ResumeDecision.APPEND
            if (!append && partialFile.exists()) partialFile.delete()
            val base = if (append) existingBytes else 0L
            val transferLimit = transferLimit(spec.expectedBytes, base)
            val responseBytes = response.body?.contentLength()?.takeIf { it >= 0 }
            responseBytes?.let { length ->
                check(length <= transferLimit - base) {
                    "Model response exceeds the allowed artifact size"
                }
            }
            val total = responseBytes?.plus(base) ?: spec.expectedBytes
            response.body?.byteStream()?.use { input ->
                try {
                    streamToPartial(input, partialFile, append, base, total, transferLimit, stillWanted, onProgress)
                } catch (error: StreamLimitExceededException) {
                    partialFile.delete()
                    throw error
                } catch (error: CancellationException) {
                    // Pause/cancel: stop the socket now instead of letting an orphaned thread keep
                    // appending to a staging file that a new attempt may also be writing.
                    call.cancel()
                    throw error
                }
            } ?: error("Server returned an empty body")
        }
    }

    suspend fun importModel(
        spec: ModelImportSpec,
        contentResolver: ContentResolver,
        uri: Uri,
        onProgress: (DownloadProgress) -> Unit = {},
    ): Result<InstalledModel> = withContext(Dispatchers.IO) {
        val job = coroutineContext[Job]
        runCatchingCancellable {
            validateIdentity(spec.id, spec.displayName, spec.sha256)
            validateExpectedBytes(spec.expectedBytes)
            modelDir.mkdirs()
            val partialFile = File(modelDir, "${spec.id}.gguf.part")
            if (partialFile.exists()) check(partialFile.delete()) { "Could not replace previous import staging file" }
            val providerLength = contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
                descriptor.length.takeIf { it >= 0 }
            }
            val total = spec.expectedBytes ?: providerLength
            validateExpectedBytes(total)
            ensureStorageAvailable(total)
            val limit = transferLimit(total, base = 0L)
            contentResolver.openInputStream(uri)?.use { input ->
                try {
                    streamToPartial(
                        input,
                        partialFile,
                        append = false,
                        base = 0,
                        total = total,
                        maxTotalBytes = limit,
                        stillWanted = { job?.isActive != false },
                        onProgress = onProgress,
                    )
                } catch (error: StreamLimitExceededException) {
                    partialFile.delete()
                    throw error
                }
            } ?: error("Android could not open the selected model file")
            verifyAndActivate(
                id = spec.id,
                displayName = spec.displayName,
                expectedSha256 = spec.sha256,
                expectedBytes = spec.expectedBytes,
                partialFile = partialFile,
                sourceLabel = LOCAL_IMPORT_SOURCE,
            )
        }
    }

    suspend fun resolve(model: InstalledModel): File = withContext(Dispatchers.IO) {
        File(modelDir, model.fileName).also { check(it.isFile) { "Model file is missing" } }
    }

    suspend fun exportModel(
        model: InstalledModel,
        contentResolver: ContentResolver,
        destination: Uri,
        onProgress: (DownloadProgress) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val source = File(modelDir, model.fileName)
            check(source.isFile && source.length() == model.bytes) { "Installed model file is missing or changed" }
            val digest = MessageDigest.getInstance("SHA-256")
            contentResolver.openOutputStream(destination, "w")?.buffered()?.use { output ->
                source.inputStream().buffered().use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var copied = 0L
                    var lastReport = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        copied += count
                        if (copied - lastReport >= PROGRESS_STEP_BYTES) {
                            onProgress(DownloadProgress(copied, model.bytes))
                            lastReport = copied
                        }
                    }
                    output.flush()
                    check(copied == model.bytes) { "Retained model copy is incomplete" }
                    onProgress(DownloadProgress(copied, model.bytes))
                }
            } ?: error("Android could not open the selected model destination")
            val streamedDigest = digest.digest().joinToString("") { "%02x".format(it) }
            check(streamedDigest == model.sha256) { "Installed model changed during export" }
            val retainedDigest = contentResolver.openInputStream(destination)?.buffered()?.use { input -> sha256(input) }
                ?: error("Android could not reopen the retained model copy for verification")
            check(retainedDigest == model.sha256) { "Retained model copy failed SHA-256 verification" }
        }
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        val models = readRegistry()
        val target = models.firstOrNull { it.id == id } ?: return@withContext false
        File(modelDir, target.fileName).delete()
        File(modelDir, "${target.id}.gguf.part").delete()
        writeRegistry(models.filterNot { it.id == id })
        true
    }

    /**
     * Removes the resumable `.part` staging file for a model that was never installed.
     * Used when the user CANCELS (not pauses) a background download: pause keeps the partial
     * so a re-enqueue continues via HTTP Range; cancel must not leave orphaned gigabytes.
     */
    suspend fun discardPartial(id: String): Boolean = withContext(Dispatchers.IO) {
        File(modelDir, "$id.gguf.part").delete()
    }

    private fun ensureStorageAvailable(requiredBytes: Long?) {
        val available = StatFs(modelDir.absolutePath).availableBytes
        val required = requiredBytes?.let {
            if (it > Long.MAX_VALUE - STORAGE_RESERVE_BYTES) Long.MAX_VALUE else it + STORAGE_RESERVE_BYTES
        } ?: STORAGE_RESERVE_BYTES
        check(available >= required) {
            "Not enough storage: ${required / 1_048_576} MB required including safety reserve, " +
                "${available / 1_048_576} MB available"
        }
    }

    /** Maximum final staging size, preserving the storage reserve even when length metadata is absent. */
    private fun transferLimit(expectedBytes: Long?, base: Long): Long {
        validateExpectedBytes(expectedBytes)
        expectedBytes?.let { return it }
        val available = StatFs(modelDir.absolutePath).availableBytes
        val writable = (available - STORAGE_RESERVE_BYTES).coerceAtLeast(0L)
        check(writable > 0L) { "Not enough storage while preserving the safety reserve" }
        val storageBound = if (base > Long.MAX_VALUE - writable) Long.MAX_VALUE else base + writable
        return minOf(storageBound, MAX_MODEL_BYTES).also {
            check(it >= base) { "Existing model staging file exceeds the transfer limit" }
        }
    }

    private fun validateExpectedBytes(expectedBytes: Long?) {
        expectedBytes?.let {
            require(it in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                "Model size must be between $MIN_MODEL_BYTES and $MAX_MODEL_BYTES bytes"
            }
        }
    }

    private fun streamToPartial(
        input: InputStream,
        partialFile: File,
        append: Boolean,
        base: Long,
        total: Long?,
        maxTotalBytes: Long,
        stillWanted: () -> Boolean,
        onProgress: (DownloadProgress) -> Unit,
    ) {
        FileOutputStream(partialFile, append).buffered().use { output ->
            copyBounded(
                input = input,
                output = output,
                base = base,
                maxTotalBytes = maxTotalBytes,
                stillWanted = stillWanted,
            ) { transferred ->
                onProgress(DownloadProgress(transferred, total))
            }
            output.flush()
        }
    }

    private fun verifyAndActivate(
        id: String,
        displayName: String,
        expectedSha256: String,
        expectedBytes: Long?,
        partialFile: File,
        sourceLabel: String,
    ): InstalledModel {
        // Any integrity failure discards the staging file. Keeping it made every retry resume onto
        // the same corrupt bytes, so the download could never succeed again.
        fun reject(message: String): Nothing {
            partialFile.delete()
            throw IllegalStateException(message)
        }
        val digest = sha256(partialFile)
        if (digest != expectedSha256.lowercase()) reject("SHA-256 mismatch; staged file was not activated")
        expectedBytes?.let { expected ->
            if (partialFile.length() != expected) {
                reject("Artifact size mismatch: expected $expected, received ${partialFile.length()}")
            }
        }
        if (partialFile.length() <= 4) reject("Selected model is empty")
        val magicOk = FileInputStream(partialFile).use { stream ->
            val magic = ByteArray(4)
            stream.read(magic) == 4 && magic.contentEquals("GGUF".encodeToByteArray())
        }
        if (!magicOk) reject("Selected file is not a GGUF model")
        val finalFile = File(modelDir, "$id.gguf")
        if (finalFile.exists()) check(finalFile.delete()) { "Could not replace existing model" }
        check(partialFile.renameTo(finalFile)) { "Could not atomically activate model file" }
        val installed = InstalledModel(
            id = id,
            displayName = displayName,
            fileName = finalFile.name,
            bytes = finalFile.length(),
            sha256 = digest,
            sourceUrl = sourceLabel,
            installedAtEpochMs = System.currentTimeMillis(),
        )
        writeRegistry(readRegistry().filterNot { it.id == installed.id } + installed)
        return installed
    }

    private fun validateDownload(spec: ModelSpec) {
        val expectedDigest = requireNotNull(spec.sha256) { "A reviewed SHA-256 is required" }
        validateIdentity(spec.id, spec.displayName, expectedDigest)
        validateExpectedBytes(spec.expectedBytes)
        reviewArtifactNetwork(spec.url, expectedDigest)
    }

    private fun validateIdentity(id: String, displayName: String, sha256: String) {
        require(ID.matches(id)) { "Model id must contain lowercase letters, numbers, dot, underscore, or dash" }
        require(displayName.isNotBlank()) { "Display name is required" }
        require(sha256.matches(SHA256)) { "Invalid SHA-256" }
    }

    private fun reviewArtifactNetwork(url: String, sha256: String) {
        val decision = networkPolicy.review(
            NetworkRequest(
                direction = DataFlowDirection.INBOUND,
                purpose = NetworkPurpose.MODEL_ARTIFACT,
                dataClass = DataClass.PUBLIC_ARTIFACT,
                url = url,
                explicitUserAction = true,
                expectedSha256 = sha256,
            ),
        )
        require(decision is NetworkDecision.Allow) { (decision as NetworkDecision.Deny).reason }
    }

    /**
     * Reads the installed-model registry. A missing or unreadable primary file falls back to the
     * last good backup, so a crash during a write or a corrupt file no longer hides every installed
     * model (the model files themselves were never lost).
     */
    private fun readRegistry(): List<InstalledModel> =
        decodeRegistry(registryFile) ?: decodeRegistry(registryBackupFile) ?: emptyList()

    private fun decodeRegistry(file: File): List<InstalledModel>? = runCatching {
        if (!file.isFile) null
        else LaiJson.decodeFromString(ListSerializer(InstalledModel.serializer()), file.readText())
    }.getOrNull()

    private fun writeRegistry(models: List<InstalledModel>) {
        val temporary = File(modelDir, "registry.json.tmp")
        FileOutputStream(temporary).use { output ->
            output.write(LaiJson.encodeToString(ListSerializer(InstalledModel.serializer()), models).toByteArray())
            output.fd.sync()
        }
        // Keep the previous good registry, then replace atomically: rename() over an existing file
        // is atomic on Android, so there is no window in which no registry exists.
        if (decodeRegistry(registryFile) != null) registryFile.copyTo(registryBackupFile, overwrite = true)
        check(temporary.renameTo(registryFile)) { "Could not save the installed-model registry" }
    }

    private fun sha256(file: File): String = file.inputStream().buffered().use { input -> sha256(input) }

    private fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        private const val LOCAL_IMPORT_SOURCE = "local-import"

        /**
         * Progress is reported at most once per 512 KiB so a long export cannot flood the UI
         * state flow. Removed by mistake in `dcc42d2` while the retained-copy call site still
         * referenced it, which broke `:platform:download:compileDebugKotlin` on main.
         */
        private const val PROGRESS_STEP_BYTES = 512L * 1024L
        private const val STORAGE_RESERVE_BYTES = 256L * 1024L * 1024L
        private const val MIN_MODEL_BYTES = 5L
        private const val MAX_MODEL_BYTES = 8L * 1024L * 1024L * 1024L
        private val ID = Regex("^[a-z0-9][a-z0-9._-]{1,63}$")
        private val SHA256 = Regex("^[a-fA-F0-9]{64}$")
    }
}
