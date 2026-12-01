package dev.voxt.android.history

import dev.voxt.android.llm.AiInput
import dev.voxt.android.llm.AiMode
import dev.voxt.android.llm.AiTurnResult
import dev.voxt.android.llm.AiTurnStatus
import dev.voxt.android.llm.ChatMessage
import dev.voxt.android.llm.LlmEndpointConfig
import java.util.UUID

data class HistoryRecord @JvmOverloads constructor(
    val mode: AiMode,
    val rawAsrText: String,
    val llmOutput: String? = null,
    val status: AiTurnStatus = AiTurnStatus.SUCCESS,
    val errorCode: String? = null,
    val targetAppPackageName: String? = null,
    val cachedAudioPath: String? = null,
    val selectedText: String? = null,
    val previousTurns: List<ChatMessage> = emptyList(),
    val targetLanguage: String = "English",
    val customPrompt: String = "",
    val timestampMillis: Long = System.currentTimeMillis(),
    val id: String = UUID.randomUUID().toString(),
) {
    init { require(id.isNotBlank() && timestampMillis >= 0) }

    val copyText: String get() = llmOutput?.takeIf { it.isNotBlank() }
        ?: if (mode == AiMode.TRANSLATE) selectedText?.takeIf { it.isNotBlank() } ?: rawAsrText else rawAsrText

    fun aiInput(): AiInput = AiInput(mode, rawAsrText, selectedText, previousTurns, targetAppPackageName, cachedAudioPath)

    companion object {
        @JvmStatic @JvmOverloads
        fun fromResult(result: AiTurnResult, config: LlmEndpointConfig, timestampMillis: Long = System.currentTimeMillis()): HistoryRecord = HistoryRecord(
            mode = result.input.mode,
            rawAsrText = result.input.rawAsrText,
            llmOutput = result.outputText.takeIf { result.status == AiTurnStatus.SUCCESS },
            status = result.status,
            errorCode = result.error?.kind?.name ?: result.rawAsrReason?.name,
            targetAppPackageName = result.input.targetAppPackageName,
            cachedAudioPath = result.input.cachedAudioPath,
            selectedText = result.input.selectedText,
            previousTurns = result.input.previousTurns,
            targetLanguage = config.targetLanguage,
            customPrompt = config.customPrompt,
            timestampMillis = timestampMillis,
        )
    }
}

data class HistoryFilter @JvmOverloads constructor(
    val keyword: String = "",
    val mode: AiMode? = null,
    val status: AiTurnStatus? = null,
    val limit: Int = 100,
    val offset: Int = 0,
) {
    init { require(limit > 0 && offset >= 0) }
}

data class HistoryRetention @JvmOverloads constructor(
    val maxAgeDays: Int = 30,
    val maxRecords: Int = 1000,
    val audioMaxAgeDays: Int = 7,
    val audioMaxBytes: Long = 100L * 1024 * 1024,
) {
    init { require(maxAgeDays >= 0 && maxRecords >= 0 && audioMaxAgeDays >= 0 && audioMaxBytes >= 0) }
}

data class RetentionResult(val deletedRecords: Int, val clearedAudioPaths: Int)
enum class RetryKind { RETRANSCRIBE_AUDIO, RERUN_LLM }
data class HistoryRetryInput(val kind: RetryKind, val input: AiInput, val cachedAudioPath: String?, val targetLanguage: String, val customPrompt: String) {
    fun configuration(current: LlmEndpointConfig): LlmEndpointConfig = current.copy(
        targetLanguage = targetLanguage, customPrompt = customPrompt, polishEnabled = true,
    )
}
