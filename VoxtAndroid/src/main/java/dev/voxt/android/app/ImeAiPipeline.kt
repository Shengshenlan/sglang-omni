package dev.voxt.android.app

import dev.voxt.android.history.HistoryRecord
import dev.voxt.android.history.HistoryRepository
import dev.voxt.android.llm.AiInput
import dev.voxt.android.llm.AiMode
import dev.voxt.android.llm.AiTurnResult
import dev.voxt.android.llm.AiTurnStatus
import dev.voxt.android.llm.AiWorkflowOrchestrator
import dev.voxt.android.llm.CancellationToken
import dev.voxt.android.llm.ChatMessage
import dev.voxt.android.llm.ChatRole
import dev.voxt.android.llm.LlmEndpointConfig
import dev.voxt.android.llm.LlmError
import dev.voxt.android.llm.LlmErrorKind
import dev.voxt.android.llm.ResultCardState
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** Called on an I/O worker; history failure must never discard a usable transcript. */
class ImeAiPipeline(
    private val orchestrator: AiWorkflowOrchestrator,
    private val history: HistoryRepository,
    private val preferences: AppPreferences,
    private val audioDirectory: File,
    private val onChanged: () -> Unit,
    private val onError: (String) -> Unit,
) {
    @JvmOverloads
    fun execute(input: AiInput, config: LlmEndpointConfig, enabled: Boolean, networkAvailable: Boolean,
                audio: List<ShortArray> = emptyList(), cancellation: CancellationToken = CancellationToken(),
                followUp: ResultCardState? = null): AiTurnResult {
        val effectiveConfig = if (enabled) config else config.copy(baseUrl = "", polishEnabled = false)
        val turn = try {
            if (followUp == null) orchestrator.execute(input, effectiveConfig, networkAvailable, cancellation)
            else orchestrator.followUp(followUp, input.rawAsrText, effectiveConfig, networkAvailable, cancellation, input.targetAppPackageName)
        } catch (_: Exception) {
            AiTurnResult(input, "", if (cancellation.isCancelled) AiTurnStatus.CANCELLED else AiTurnStatus.FAILED,
                LlmError(if (cancellation.isCancelled) LlmErrorKind.CANCELLED else LlmErrorKind.INVALID_RESPONSE))
        }
        val fallback = followUp?.text ?: input.rawAsrText.ifBlank { input.selectedText.orEmpty() }
        val result = if (turn.status == AiTurnStatus.FAILED && fallback.isNotBlank()) {
            turn.copy(outputText = fallback, resultCard = if (input.mode == AiMode.TRANSCRIBE_POLISH) null else
                ResultCardState(fallback, turn.input.selectedText, turn.input.previousTurns +
                    listOf(ChatMessage(ChatRole.USER, input.rawAsrText), ChatMessage(ChatRole.ASSISTANT, fallback)), input.mode))
        } else turn
        if (result.status != AiTurnStatus.CANCELLED && input.rawAsrText.isNotBlank()) {
            preferences.sampleDictationCompleted = true
        }
        persist(result, config, audio)
        return result
    }

    @JvmOverloads
    fun asrFailed(input: AiInput, config: LlmEndpointConfig, audio: List<ShortArray>, code: String = "ASR_FAILED") {
        persist(AiTurnResult(input, input.rawAsrText, AiTurnStatus.FAILED,
            LlmError(LlmErrorKind.INVALID_RESPONSE)), config, audio, code)
    }

    private fun persist(result: AiTurnResult, config: LlmEndpointConfig, audio: List<ShortArray>, code: String? = null) {
        var cached: File? = null
        try {
            if (preferences.saveHistory) {
                if (preferences.saveAudio && audio.isNotEmpty() && (result.error != null || result.status == AiTurnStatus.FAILED)) {
                    check(audioDirectory.mkdirs() || audioDirectory.isDirectory)
                    cached = File(audioDirectory, "${UUID.randomUUID()}.pcm")
                    FileOutputStream(cached).use { output ->
                        audio.forEach { samples ->
                            val bytes = ByteArray(samples.size * 2)
                            samples.forEachIndexed { index, value ->
                                bytes[index * 2] = value.toByte()
                                bytes[index * 2 + 1] = (value.toInt() shr 8).toByte()
                            }
                            output.write(bytes)
                        }
                        output.fd.sync()
                    }
                }
                val record = HistoryRecord.fromResult(result, config).copy(cachedAudioPath = cached?.absolutePath)
                history.upsert(if (code == null) record else record.copy(errorCode = code))
                cached = null
                history.cleanup(preferences.retention())
            }
            result.error?.let { onError(if (code != null) code else llmDiagnosticCode(it.kind)) }
        } catch (_: Exception) {
            cached?.delete()
            onError("HISTORY_WRITE_FAILED")
        } finally { onChanged() }
    }
}

fun llmDiagnosticCode(kind: LlmErrorKind): String = when (kind) {
    LlmErrorKind.TIMEOUT -> "LLM_TIMEOUT"
    LlmErrorKind.NETWORK_UNREACHABLE -> "LLM_OFFLINE"
    LlmErrorKind.AUTH_FAILED -> "LLM_AUTH_FAILED"
    LlmErrorKind.RATE_LIMITED -> "LLM_RATE_LIMITED"
    LlmErrorKind.MODEL_NOT_FOUND -> "LLM_MODEL_NOT_FOUND"
    LlmErrorKind.CANCELLED -> "LLM_CANCELLED"
    LlmErrorKind.INVALID_RESPONSE -> "LLM_FAILED"
}
