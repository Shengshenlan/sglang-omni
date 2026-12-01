package dev.voxt.android.llm

import java.net.URI

enum class AiMode { TRANSCRIBE_POLISH, TRANSLATE, REWRITE }

data class LlmEndpointConfig @JvmOverloads constructor(
    val baseUrl: String = "",
    val modelName: String = "",
    val connectTimeoutMillis: Int = 10_000,
    val readTimeoutMillis: Int = 60_000,
    val requestTimeoutMillis: Long = 90_000,
    val targetLanguage: String = "English",
    val customPrompt: String = "",
    val polishEnabled: Boolean = true,
    val stream: Boolean = false,
    val apiKeyId: String = "default",
) {
    init {
        require(connectTimeoutMillis > 0 && readTimeoutMillis > 0 && requestTimeoutMillis > 0)
        require(apiKeyId.isNotBlank())
    }

    val isConfigured: Boolean get() = baseUrl.isNotBlank() && modelName.isNotBlank()

    fun chatCompletionsUrl(): String {
        val address = URI(baseUrl.trim().trimEnd('/'))
        require(address.scheme in listOf("http", "https") && !address.host.isNullOrBlank())
        require(address.userInfo == null && address.query == null && address.fragment == null)
        val path = address.path.orEmpty().trimEnd('/')
        val endpointPath = when {
            path.endsWith("/chat/completions") -> path
            path.isEmpty() -> "/v1/chat/completions"
            else -> "$path/chat/completions"
        }
        return URI(address.scheme, null, address.host, address.port, endpointPath, null, null).toASCIIString()
    }

    override fun toString(): String = "LlmEndpointConfig(configured=$isConfigured, polishEnabled=$polishEnabled)"
}

enum class LlmErrorKind {
    NETWORK_UNREACHABLE, AUTH_FAILED, MODEL_NOT_FOUND, TIMEOUT, RATE_LIMITED,
    INVALID_RESPONSE, CANCELLED,
}

data class LlmError(val kind: LlmErrorKind, val httpStatus: Int? = null)

enum class ChatRole(val wireName: String) { SYSTEM("system"), USER("user"), ASSISTANT("assistant") }

data class ChatMessage(val role: ChatRole, val content: String)

data class ChatCompletionRequest(val model: String, val messages: List<ChatMessage>, val stream: Boolean = false)

data class LlmCompletion(val text: String = "", val error: LlmError? = null) {
    val isSuccess: Boolean get() = error == null && text.isNotBlank()
}

data class ConnectionTestResult(val success: Boolean, val error: LlmError? = null)

data class AiInput @JvmOverloads constructor(
    val mode: AiMode,
    val rawAsrText: String = "",
    val selectedText: String? = null,
    val previousTurns: List<ChatMessage> = emptyList(),
    val targetAppPackageName: String? = null,
    val cachedAudioPath: String? = null,
)

enum class AiTurnStatus { SUCCESS, RAW_ASR, FAILED, CANCELLED }
enum class RawAsrReason { POLISH_DISABLED, NOT_CONFIGURED, OFFLINE, LLM_ERROR }
enum class ResultCardAction { REPLACE, APPEND, COPY, FOLLOW_UP }

data class ResultCardState(
    val text: String,
    val originalSelection: String?,
    val conversation: List<ChatMessage>,
    val mode: AiMode,
) {
    val actions: Set<ResultCardAction> get() = buildSet {
        if (!originalSelection.isNullOrBlank()) add(ResultCardAction.REPLACE)
        add(ResultCardAction.APPEND)
        add(ResultCardAction.COPY)
        add(ResultCardAction.FOLLOW_UP)
    }

    fun action(action: ResultCardAction): ResultCardEffect {
        require(action in actions) { "Action is unavailable for this result" }
        return ResultCardEffect(action, if (action == ResultCardAction.FOLLOW_UP) "" else text, originalSelection)
    }
}

// The IME verifies the original editor/selection before applying this effect.
data class ResultCardEffect(val action: ResultCardAction, val text: String, val expectedSelection: String?)

data class AiTurnResult(
    val input: AiInput,
    val outputText: String,
    val status: AiTurnStatus,
    val error: LlmError? = null,
    val rawAsrReason: RawAsrReason? = null,
    val resultCard: ResultCardState? = null,
)

object TargetLanguages {
    @JvmField val COMMON: Map<String, String> = linkedMapOf(
        "zh-Hans" to "Simplified Chinese", "en" to "English", "ja" to "Japanese",
        "ko" to "Korean", "zh-Hant" to "Traditional Chinese", "fr" to "French",
        "de" to "German", "es" to "Spanish",
    )

    fun displayName(language: String): String = COMMON[language] ?: language
}
