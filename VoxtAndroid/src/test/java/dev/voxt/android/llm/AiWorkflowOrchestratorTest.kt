package dev.voxt.android.llm

import dev.voxt.android.dictionary.DictionaryEntry
import dev.voxt.android.dictionary.InMemoryDictionaryRepository
import dev.voxt.android.history.HistoryFilter
import dev.voxt.android.history.InMemoryHistoryRepository
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiWorkflowOrchestratorTest {
    private val config = LlmEndpointConfig("https://example.com/v1", "model")
    private val input = AiInput(AiMode.TRANSCRIBE_POLISH, "嗯 原始 文本")

    @Test fun disabledUnconfiguredAndOfflineNeverCallLlmAndKeepExactAsr() {
        val workflow = AiWorkflowOrchestrator(LlmClient { _, _, _ -> throw AssertionError("LLM must not run") })
        val results = listOf(
            workflow.execute(input, config.copy(polishEnabled = false)),
            workflow.execute(input, LlmEndpointConfig()),
            workflow.execute(input, config, false),
        )
        assertEquals(listOf(RawAsrReason.POLISH_DISABLED, RawAsrReason.NOT_CONFIGURED, RawAsrReason.OFFLINE), results.map { it.rawAsrReason })
        results.forEach { assertEquals(input.rawAsrText, it.outputText); assertEquals(AiTurnStatus.RAW_ASR, it.status) }
    }

    @Test fun failuresFallBackOnceAndPersistRawInputForRetry() {
        listOf(LlmErrorKind.TIMEOUT, LlmErrorKind.AUTH_FAILED, LlmErrorKind.NETWORK_UNREACHABLE,
            LlmErrorKind.INVALID_RESPONSE, LlmErrorKind.RATE_LIMITED).forEach { kind ->
            var calls = 0
            val history = InMemoryHistoryRepository()
            val workflow = AiWorkflowOrchestrator(LlmClient { _, _, _ -> calls++; LlmCompletion(error = LlmError(kind)) }, historyRepository = history)
            val result = workflow.execute(input, config)
            assertEquals(1, calls)
            assertEquals(input.rawAsrText, result.outputText)
            assertEquals(kind, result.error?.kind)
            val stored = history.search(HistoryFilter()).single()
            assertEquals(kind.name, stored.errorCode)
            assertEquals(input.rawAsrText, stored.copyText)
            assertNull(stored.llmOutput)
        }
    }

    @Test fun translateFailureDoesNotInsertAnInstructionOrSourceAsTranslation() {
        val workflow = AiWorkflowOrchestrator(LlmClient { _, _, _ -> LlmCompletion(error = LlmError(LlmErrorKind.TIMEOUT)) })
        val result = workflow.execute(AiInput(AiMode.TRANSLATE, selectedText = "你好"), config)
        assertEquals(AiTurnStatus.FAILED, result.status)
        assertEquals("", result.outputText)
        assertNull(result.resultCard)
    }

    @Test fun rewriteActionsAndFollowUpPreserveContextAndUseOneRequestEach() {
        val requests = mutableListOf<ChatCompletionRequest>()
        val dictionary = InMemoryDictionaryRepository().apply { upsert(DictionaryEntry("SGLang", listOf("s g lang"))) }
        val workflow = AiWorkflowOrchestrator(LlmClient { _, request, _ -> requests.add(request); LlmCompletion("formal answer ${requests.size}") }, dictionary)
        val result = workflow.execute(AiInput(AiMode.REWRITE, "make formal", "original text"), config)
        val card = requireNotNull(result.resultCard)
        assertEquals("formal answer 1", card.action(ResultCardAction.REPLACE).text)
        assertEquals("original text", card.action(ResultCardAction.REPLACE).expectedSelection)
        assertEquals("formal answer 1", card.action(ResultCardAction.APPEND).text)
        assertEquals("formal answer 1", card.action(ResultCardAction.COPY).text)
        assertEquals("", card.action(ResultCardAction.FOLLOW_UP).text)
        assertTrue(requests[0].messages.first().content.contains("SGLang"))
        val second = workflow.followUp(card, "shorter", config)
        assertEquals(2, requests.size)
        assertEquals(card.conversation, requests[1].messages.subList(1, 3))
        assertEquals("shorter", JSONObject(requests[1].messages.last().content).getString("instruction"))
        assertEquals(4, requireNotNull(second.resultCard).conversation.size)
        assertEquals("formal answer 2", second.outputText)
    }

    @Test fun directQuestionCannotReplaceWithoutSelection() {
        val workflow = AiWorkflowOrchestrator(LlmClient { _, _, _ -> LlmCompletion("answer") })
        val card = requireNotNull(workflow.execute(AiInput(AiMode.REWRITE, "question"), config).resultCard)
        assertFalse(card.actions.contains(ResultCardAction.REPLACE))
        assertTrue(card.actions.contains(ResultCardAction.APPEND))
    }

    @Test fun cancellationBeforeOrDuringRequestNeverFallsBackOrPublishesLateAnswer() {
        val cancelled = CancellationToken().apply { cancel() }
        val skipped = AiWorkflowOrchestrator(LlmClient { _, _, _ -> throw AssertionError("LLM must not run") }).execute(input, config, cancellation = cancelled)
        assertEquals(AiTurnStatus.CANCELLED, skipped.status)
        val token = CancellationToken()
        val workflow = AiWorkflowOrchestrator(LlmClient { _, _, cancellation -> cancellation.cancel(); LlmCompletion("late answer") })
        val late = workflow.execute(input, config, cancellation = token)
        assertEquals(AiTurnStatus.CANCELLED, late.status)
        assertEquals("", late.outputText)
        assertNull(late.resultCard)
    }
}
