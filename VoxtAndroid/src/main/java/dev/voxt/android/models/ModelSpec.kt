package dev.voxt.android.models

import java.net.URI

enum class ModelKind { ASR, PUNCTUATION }

data class ModelFile(
    val name: String,
    val sizeBytes: Long,
    val sha256: String,
    val downloadUrl: String,
) {
    init {
        require(name.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*")))
        require(sizeBytes > 0)
        require(sha256.matches(Regex("[a-fA-F0-9]{64}")))
        val uri = URI(downloadUrl)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null)
    }
}

data class ModelSpec(
    val id: String,
    val displayName: String,
    val languages: List<String>,
    val kind: ModelKind,
    val quantization: String,
    val files: List<ModelFile>,
    val bundled: Boolean = false,
    val recommended: Boolean = false,
    val recommendation: String,
    val licenseUrl: String,
) {
    init {
        require(id.matches(Regex("[a-z0-9][a-z0-9.-]{0,95}")))
        require(files.isNotEmpty() && files.map { it.name }.distinct().size == files.size)
    }

    val sizeBytes: Long get() = files.sumOf { it.sizeBytes }
    val sha256: String get() = files.first().sha256
    val downloadUrl: String get() = files.first().downloadUrl
}
