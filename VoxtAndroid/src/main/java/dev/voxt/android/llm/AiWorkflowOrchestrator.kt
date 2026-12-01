package dev.voxt.android.llm

import dev.voxt.android.dictionary.DictionaryRepository
import dev.voxt.android.history.HistoryRecord
import dev.voxt.android.history.HistoryRepository

// Execute on the IME worker; publish results only while the originating editor/session is current.
class AiWorkflowOrchestrator @JvmOverloads constructor(
    private val client: LlmClient,
    private val dictionaryRepository: DictionaryRepository? = null,
    private val historyRepository: HistoryRepository? = null,
    private val composer: PromptComposer = PromptComposer(),
) {
    @JvmOverloads
    fun execute(input: AiInput, config: LlmEndpointConfig, networkAvailable: Boolean = true,
                cancellation: CancellationToken = CancellationToken()): AiTurnResult {
        val result = process(input, config, networkAvailable, cancellation)
        historyRepository?.upsert(HistoryRecord.fromResult(result, config))
        return result
    }

    @JvmOverloads
    fun followUp(card: ResultCardState, instruction: String, config: LlmEndpointConfig,
                 networkAvailable: Boolean = true, cancellation: CancellationToken = CancellationToken(),
                 targetAppPackageName: String? = null): AiTurnResult = execute(
        AiInput(AiMode.REWRITE, instruction, card.originalSelection, card.conversation,
            targetAppPackageName = targetAppPackageName), config, networkAvailable, cancellation,
    )

    private fun process(input: AiInput, config: LlmEndpointConfig, networkAvailable: Boolean,
                        cancellation: CancellationToken): AiTurnResult {
        if (cancellation.isCancelled || Thread.currentThread().isInterrupted) return failed(input, LlmError(LlmErrorKind.CANCELLED))
        if (input.mode == AiMode.TRANSCRIBE_POLISH && input.rawAsrText.isBlank()) return failed(input, LlmError(LlmErrorKind.INVALID_RESPONSE))
        if (input.mode == AiMode.TRANSCRIBE_POLISH) {
            when {
                !config.polishEnabled -> return raw(input, RawAsrReason.POLISH_DISABLED)
                !config.isConfigured -> return raw(input, RawAsrReason.NOT_CONFIGURED)
                !networkAvailable -> return raw(input, RawAsrReason.OFFLINE, LlmError(LlmErrorKind.NETWORK_UNREACHABLE))
            }
        } else {
            if (!config.isConfigured) return failed(input, LlmError(LlmErrorKind.INVALID_RESPONSE))
            if (!networkAvailable) return failed(input, LlmError(LlmErrorKind.NETWORK_UNREACHABLE))
        }
        val request = try {
            composer.compose(input, config, dictionaryRepository?.list().orEmpty())
        } catch (_: IllegalArgumentException) {
            return failed(input, LlmError(LlmErrorKind.INVALID_RESPONSE))
        }
        val completion = client.complete(config, request, cancellation)
        if (cancellation.isCancelled || Thread.currentThread().isInterrupted) return failed(input, LlmError(LlmErrorKind.CANCELLED))
        if (!completion.isSuccess) {
            val error = completion.error ?: LlmError(LlmErrorKind.INVALID_RESPONSE)
            if (input.mode == AiMode.TRANSCRIBE_POLISH && error.kind != LlmErrorKind.CANCELLED) return raw(input, RawAsrReason.LLM_ERROR, error)
            return failed(input, error)
        }
        val conversation = request.messages.filter { it.role != ChatRole.SYSTEM } + ChatMessage(ChatRole.ASSISTANT, completion.text)
        val card = if (input.mode == AiMode.TRANSCRIBE_POLISH) null else
            ResultCardState(completion.text, input.selectedText?.takeIf { it.isNotBlank() }, conversation, input.mode)
        return AiTurnResult(input, completion.text, AiTurnStatus.SUCCESS, resultCard = card)
    }

    private fun raw(input: AiInput, reason: RawAsrReason, error: LlmError? = null): AiTurnResult =
        AiTurnResult(input, input.rawAsrText, AiTurnStatus.RAW_ASR, error, reason)

    private fun failed(input: AiInput, error: LlmError): AiTurnResult = AiTurnResult(input, "",
        if (error.kind == LlmErrorKind.CANCELLED) AiTurnStatus.CANCELLED else AiTurnStatus.FAILED, error)
}
