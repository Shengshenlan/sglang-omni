package dev.voxt.android.core

/** Implementations own one native stream; callers serialize calls off the UI thread. */
interface AsrEngine : AutoCloseable {
    fun start(sessionId: Long, sampleRateHz: Int = 16_000)
    fun acceptPcm16(sessionId: Long, samples: ShortArray, sampleCount: Int): AsrPartialResult
    fun finish(sessionId: Long): AsrPartialResult
    fun cancel(sessionId: Long)
    override fun close()
}

data class AsrPartialResult(val sessionId: Long, val text: String, val isFinal: Boolean = false) {
    override fun toString(): String = "AsrPartialResult(sessionId=$sessionId, isFinal=$isFinal)"
}

data class LlmConfig(
    val baseUrl: String,
    val model: String,
    val apiKeyAlias: String,
    val timeoutMillis: Long = 30_000,
) {
    init {
        require(timeoutMillis > 0)
    }

    override fun toString(): String = "LlmConfig(timeoutMillis=$timeoutMillis)"
}

data class ComposedPrompt(val systemText: String, val userText: String) {
    override fun toString(): String = "ComposedPrompt(redacted)"
}

data class LlmResult(
    val sessionId: Long,
    val text: String = "",
    val errorCode: SessionErrorCode? = null,
) {
    override fun toString(): String = "LlmResult(sessionId=$sessionId, errorCode=$errorCode)"
}

/** One call per Composing entry; no automatic retries, redirects, or fallback providers. */
interface LlmClient {
    suspend fun complete(sessionId: Long, config: LlmConfig, prompt: ComposedPrompt): LlmResult
    fun cancel(sessionId: Long)
}

/** Pure composition of mode, language, dictionary, selection, and custom instructions. */
interface PromptComposer {
    fun compose(request: SessionRequest, rawText: String, dictionary: List<DictionaryTerm>): ComposedPrompt
}

data class HistoryEntry(
    val id: String,
    val createdAtEpochMillis: Long,
    val session: SessionSnapshot,
) {
    override fun toString(): String = "HistoryEntry(redacted)"
}

/** Upsert by stable entry ID, including failure snapshots, before replacing recoverable data. */
interface HistoryStore {
    suspend fun upsert(entry: HistoryEntry)
    suspend fun find(id: String): HistoryEntry?
    suspend fun list(limit: Int = 50, offset: Int = 0): List<HistoryEntry>
    suspend fun delete(id: String)
}

data class DictionaryTerm(val id: String, val text: String, val aliases: List<String> = emptyList()) {
    override fun toString(): String = "DictionaryTerm(redacted)"
}

interface DictionaryStore {
    suspend fun list(): List<DictionaryTerm>
    suspend fun upsert(term: DictionaryTerm)
    suspend fun delete(id: String)
}

data class ModelFile(val relativePath: String, val downloadUrl: String, val sha256: String, val sizeBytes: Long)

data class ModelDescriptor(
    val id: String,
    val version: String,
    val displayName: String,
    val license: String,
    val sampleRateHz: Int,
    val files: List<ModelFile>,
)

/** Installed means every pinned file has passed size and SHA-256 verification. */
interface ModelCatalog {
    fun list(): List<ModelDescriptor>
    suspend fun isInstalled(modelId: String): Boolean
}
