package dev.voxt.android.models

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicBoolean

data class ModelDownloadProgress(val modelId: String, val downloadedBytes: Long, val totalBytes: Long)
data class LocalModelState(val spec: ModelSpec, val installed: Boolean, val active: Boolean, val downloadedBytes: Long)
data class ModelDiskUsage(val installedBytes: Long, val partialBytes: Long)

class ModelChecksumException : IOException("MODEL_CHECKSUM_MISMATCH")
class ModelDownloadCancellation {
    private val cancelled = AtomicBoolean(false)
    fun cancel() { cancelled.set(true) }
    fun throwIfCancelled() {
        if (cancelled.get() || Thread.currentThread().isInterrupted) throw InterruptedIOException("MODEL_DOWNLOAD_CANCELLED")
    }
}

/** All I/O is caller-driven; invoke mutations on an I/O executor, never the UI thread. */
class ModelManager(
    directory: File,
    catalog: List<ModelSpec> = ModelCatalog.models,
    private val openConnection: (URI) -> HttpURLConnection = { it.toURL().openConnection() as HttpURLConnection },
) {
    private val root = directory.canonicalFile
    private val specifications = catalog.associateBy { it.id }
    private val monitor = Any()

    init { require(specifications.size == catalog.size) }

    fun states(): List<LocalModelState> = specifications.values.map { spec ->
        val installed = installedDirectory(spec).isDirectory
        LocalModelState(spec, installed, installed && activeModelId(spec.kind) == spec.id, partialBytes(spec))
    }

    fun activeModelId(kind: ModelKind): String? {
        val pointer = File(root, "active-${kind.name.lowercase()}")
        if (!pointer.isFile || pointer.length() > 96) return null
        val id = pointer.readText()
        return specifications[id]?.takeIf { it.kind == kind && installedDirectory(it).isDirectory }?.id
    }

    fun modelDirectory(id: String): File? = installedDirectory(specification(id)).takeIf { it.isDirectory }

    fun diskUsage(): ModelDiskUsage = ModelDiskUsage(
        specifications.values.sumOf { spec -> spec.files.sumOf { File(installedDirectory(spec), it.name).length() } },
        specifications.values.sumOf { partialBytes(it) },
    )

    fun downloadFromUserAction(
        id: String,
        cancellation: ModelDownloadCancellation = ModelDownloadCancellation(),
        onProgress: (ModelDownloadProgress) -> Unit = {},
    ): File = withMutationLock {
        val spec = specification(id)
        val installed = installedDirectory(spec)
        if (installed.isDirectory) {
            verifyDirectory(spec, installed)
            return@withMutationLock installed
        }
        val staging = stagingDirectory(spec)
        check(staging.mkdirs() || staging.isDirectory)
        onProgress(ModelDownloadProgress(spec.id, partialBytes(spec).coerceAtMost(spec.sizeBytes), spec.sizeBytes))
        spec.files.forEach { artifact ->
            cancellation.throwIfCancelled()
            val complete = File(staging, artifact.name)
            if (complete.isFile) {
                if (complete.length() == artifact.sizeBytes && ModelChecksumVerifier.verify(complete, artifact.sha256)) return@forEach
                Files.delete(complete.toPath())
            }
            val partial = File(staging, "${artifact.name}.part")
            if (partial.length() > artifact.sizeBytes) Files.delete(partial.toPath())
            if (partial.length() != artifact.sizeBytes) downloadFile(spec, artifact, partial, cancellation, onProgress)
            if (!ModelChecksumVerifier.verify(partial, artifact.sha256)) {
                Files.deleteIfExists(partial.toPath())
                throw ModelChecksumException()
            }
        }
        cancellation.throwIfCancelled()
        val installedModel = publish(spec, staging)
        onProgress(ModelDownloadProgress(spec.id, spec.sizeBytes, spec.sizeBytes))
        installedModel
    }

    fun importBundled(id: String, openAsset: (String) -> InputStream): File = withMutationLock {
        val spec = specification(id)
        require(spec.bundled)
        val installed = installedDirectory(spec)
        if (installed.isDirectory) {
            verifyDirectory(spec, installed)
            return@withMutationLock installed
        }
        val staging = stagingDirectory(spec)
        check(staging.mkdirs() || staging.isDirectory)
        spec.files.forEach { artifact ->
            val partial = File(staging, "${artifact.name}.part")
            openAsset(artifact.name).use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copiedBytes = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        copiedBytes += count
                        if (copiedBytes > artifact.sizeBytes) {
                            Files.deleteIfExists(partial.toPath())
                            throw ModelChecksumException()
                        }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            if (partial.length() != artifact.sizeBytes || !ModelChecksumVerifier.verify(partial, artifact.sha256)) {
                Files.deleteIfExists(partial.toPath())
                throw ModelChecksumException()
            }
        }
        publish(spec, staging)
    }

    /** Caller must release the recognizer before switching/deleting a model it has loaded. */
    fun activate(id: String) = withMutationLock {
        val spec = specification(id)
        verifyDirectory(spec, installedDirectory(spec))
        val pointer = File(root, "active-${spec.kind.name.lowercase()}")
        val pendingPointer = File(root, "${pointer.name}.pending")
        FileOutputStream(pendingPointer).use { output ->
            output.write(spec.id.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        Files.move(pendingPointer.toPath(), pointer.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        Unit
    }

    fun deactivate(kind: ModelKind) = withMutationLock {
        Files.deleteIfExists(File(root, "active-${kind.name.lowercase()}").toPath())
        Unit
    }

    fun delete(id: String) = withMutationLock {
        val spec = specification(id)
        check(activeModelId(spec.kind) != id) { "MODEL_ACTIVE" }
        for (directory in listOf(installedDirectory(spec), stagingDirectory(spec))) {
            if (directory.exists() && !directory.deleteRecursively()) throw IOException("MODEL_DELETE_FAILED")
        }
    }

    private fun downloadFile(
        spec: ModelSpec,
        artifact: ModelFile,
        partial: File,
        cancellation: ModelDownloadCancellation,
        onProgress: (ModelDownloadProgress) -> Unit,
    ) {
        val offsetBytes = partial.length()
        var uri = URI(artifact.downloadUrl)
        var connection: HttpURLConnection? = null
        try {
            for (redirect in 0..5) {
                cancellation.throwIfCancelled()
                check(uri.scheme == "https" && uri.userInfo == null && uri.host != null) { "MODEL_INSECURE_URL" }
                val request = openConnection(uri)
                connection = request
                request.connectTimeout = 15_000
                request.readTimeout = 15_000
                request.instanceFollowRedirects = false
                request.setRequestProperty("Accept-Encoding", "identity")
                if (offsetBytes > 0) request.setRequestProperty("Range", "bytes=$offsetBytes-")
                val status = request.responseCode
                if (status in listOf(301, 302, 303, 307, 308)) {
                    val location = request.getHeaderField("Location") ?: throw IOException("MODEL_REDIRECT_INVALID")
                    uri = uri.resolve(location)
                    request.disconnect()
                    if (redirect == 5) throw IOException("MODEL_REDIRECT_LIMIT")
                    continue
                }
                if (status != 200 && status != 206) throw IOException("MODEL_HTTP_ERROR")
                if (request.getHeaderField("Content-Encoding")?.let { it != "identity" } == true) throw IOException("MODEL_ENCODING_INVALID")
                val append = status == 206
                val startingBytes = if (append) offsetBytes else 0L
                if (append) {
                    val range = request.getHeaderField("Content-Range") ?: ""
                    val match = Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(range)
                        ?: throw IOException("MODEL_RANGE_INVALID")
                    if (match.groupValues[1].toLongOrNull() != offsetBytes ||
                        match.groupValues[2].toLongOrNull() != artifact.sizeBytes - 1 ||
                        match.groupValues[3].toLongOrNull() != artifact.sizeBytes) throw IOException("MODEL_RANGE_INVALID")
                }
                val lengthBytes = request.getHeaderField("Content-Length")?.toLongOrNull()
                if (lengthBytes != null && lengthBytes != artifact.sizeBytes - startingBytes) throw IOException("MODEL_SIZE_INVALID")
                request.inputStream.use { input ->
                    FileOutputStream(partial, append).use { output ->
                        var downloadedBytes = startingBytes
                        val otherBytes = partialBytes(spec) - partial.length()
                        onProgress(ModelDownloadProgress(spec.id, otherBytes + downloadedBytes, spec.sizeBytes))
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            cancellation.throwIfCancelled()
                            val count = input.read(buffer)
                            if (count < 0) break
                            downloadedBytes += count
                            if (downloadedBytes > artifact.sizeBytes) {
                                Files.deleteIfExists(partial.toPath())
                                throw IOException("MODEL_SIZE_INVALID")
                            }
                            output.write(buffer, 0, count)
                            onProgress(ModelDownloadProgress(spec.id, otherBytes + downloadedBytes, spec.sizeBytes))
                        }
                        output.fd.sync()
                        if (downloadedBytes != artifact.sizeBytes) throw IOException("MODEL_DOWNLOAD_INCOMPLETE")
                    }
                }
                return
            }
            throw IOException("MODEL_REDIRECT_LIMIT")
        } finally {
            connection?.disconnect()
        }
    }

    private fun publish(spec: ModelSpec, staging: File): File {
        spec.files.forEach { artifact ->
            val partial = File(staging, "${artifact.name}.part")
            val complete = File(staging, artifact.name)
            if (partial.isFile) Files.move(partial.toPath(), complete.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        verifyDirectory(spec, staging)
        val installed = installedDirectory(spec)
        check(installed.parentFile!!.mkdirs() || installed.parentFile!!.isDirectory)
        Files.move(staging.toPath(), installed.toPath(), StandardCopyOption.ATOMIC_MOVE)
        return installed
    }

    private fun verifyDirectory(spec: ModelSpec, directory: File) {
        spec.files.forEach { artifact ->
            val file = File(directory, artifact.name)
            if (file.length() != artifact.sizeBytes || !ModelChecksumVerifier.verify(file, artifact.sha256)) throw ModelChecksumException()
        }
    }

    private fun specification(id: String): ModelSpec = requireNotNull(specifications[id]) { "MODEL_UNKNOWN" }
    private fun installedDirectory(spec: ModelSpec): File = File(root, "installed/${spec.id}")
    private fun stagingDirectory(spec: ModelSpec): File = File(root, "partial/${spec.id}")
    private fun partialBytes(spec: ModelSpec): Long = spec.files.sumOf {
        File(stagingDirectory(spec), "${it.name}.part").length() + File(stagingDirectory(spec), it.name).length()
    }

    private fun <T> withMutationLock(operation: () -> T): T = synchronized(monitor) {
        check(root.mkdirs() || root.isDirectory)
        RandomAccessFile(File(root, ".lock"), "rw").use { file ->
            file.channel.lock().use { operation() }
        }
    }
}
