package dev.voxt.android.app

import android.app.Application
import dev.voxt.android.history.InMemoryHistoryRepository
import dev.voxt.android.llm.AiInput
import dev.voxt.android.llm.AiMode
import dev.voxt.android.llm.AiTurnStatus
import dev.voxt.android.llm.AiWorkflowOrchestrator
import dev.voxt.android.llm.CancellationToken
import dev.voxt.android.llm.HttpResponse
import dev.voxt.android.llm.HttpTransport
import dev.voxt.android.llm.InMemoryApiKeyStore
import dev.voxt.android.llm.LlmEndpointConfig
import dev.voxt.android.llm.OpenAiCompatibleClient
import dev.voxt.android.llm.ResultCardAction
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ImeAiPipelineTest {
    @get:Rule val temporary = TemporaryFolder()
    private val config = LlmEndpointConfig("https://llm.example/v1", "test")

    @Test fun asrPolishOfflineAndFailureAllPreserveHistoryAndCompleteOnboarding() {
        val context = RuntimeEnvironment.getApplication()
        val preferences = AppPreferences(context).apply { saveHistory = true; saveAudio = true }
        val history = InMemoryHistoryRepository()
        val errors = mutableListOf<String>()
        var calls = 0
        var status = 200
        val client = OpenAiCompatibleClient(InMemoryApiKeyStore(), HttpTransport { _, _ ->
            calls++
            HttpResponse(status, """{"choices":[{"message":{"content":"Polished."},"finish_reason":"stop"}]}""")
        })
        var updates = 0
        val pipeline = ImeAiPipeline(AiWorkflowOrchestrator(client), history, preferences, temporary.newFolder(),
            { updates++ }, { errors.add(it) })
        val input = AiInput(AiMode.TRANSCRIBE_POLISH, "raw speech")
        assertEquals("Polished.", pipeline.execute(input, config, true, true).outputText)
        assertTrue(AppPreferences(context).sampleDictationCompleted)
        assertEquals(1, calls)
        val offline = pipeline.execute(input, config, true, false, listOf(shortArrayOf(1, -2)))
        assertEquals("raw speech", offline.outputText)
        assertEquals(AiTurnStatus.RAW_ASR, offline.status)
        assertEquals(1, calls)
        assertEquals("raw speech", pipeline.execute(input, config, false, true).outputText)
        assertEquals(1, calls)
        status = 401
        assertEquals("raw speech", pipeline.execute(input, config, true, true).outputText)
        assertTrue(errors.contains("LLM_AUTH_FAILED"))
        assertEquals(4, history.search().size)
        val cached = history.search().first { it.cachedAudioPath != null }
        assertArrayEquals(byteArrayOf(1, 0, -2, -1), File(cached.cachedAudioPath!!).readBytes())
        assertEquals(4, updates)
        preferences.saveHistory = false
        pipeline.execute(input, config, true, true)
        assertEquals(4, history.search().size)
    }

    @Test fun rewriteActionsGuardEditorAndSelectionAndFollowUpUsesConversation() {
        val preferences = AppPreferences(RuntimeEnvironment.getApplication())
        val history = InMemoryHistoryRepository()
        val requests = mutableListOf<String>()
        val client = OpenAiCompatibleClient(InMemoryApiKeyStore(), HttpTransport { request, _ ->
            requests.add(request.body)
            HttpResponse(200, """{"choices":[{"message":{"content":"Rewritten."},"finish_reason":"stop"}]}""")
        })
        val pipeline = ImeAiPipeline(AiWorkflowOrchestrator(client), history, preferences, temporary.newFolder(), {}, {})
        val input = AiInput(AiMode.REWRITE, "Make it shorter", "Original selection")
        val card = pipeline.execute(input, config, true, true).resultCard!!
        val expected = EditorSelection(10, 3, 21, "Original selection")
        val editor = FakeEditor()
        assertFalse(ResultCardDelivery.apply(card, ResultCardAction.REPLACE, expected, expected.copy(generation = 11), editor))
        assertFalse(ResultCardDelivery.apply(card, ResultCardAction.REPLACE, expected, expected.copy(start = 30, end = 48), editor))
        assertFalse(ResultCardDelivery.apply(card, ResultCardAction.APPEND, expected, expected.copy(text = "Other"), editor))
        assertNull(editor.text)
        assertTrue(ResultCardDelivery.apply(card, ResultCardAction.REPLACE, expected, expected, editor))
        assertEquals("Rewritten.", editor.text)
        assertTrue(ResultCardDelivery.apply(card, ResultCardAction.APPEND, expected, expected, editor))
        assertEquals(21, editor.appendPosition)
        assertTrue(ResultCardDelivery.apply(card, ResultCardAction.COPY, expected, expected.copy(generation = 11), editor))
        assertEquals("Rewritten.", editor.copied)
        assertTrue(ResultCardDelivery.apply(card, ResultCardAction.FOLLOW_UP, expected, expected, editor))
        assertTrue(editor.followedUp)
        pipeline.execute(AiInput(AiMode.REWRITE, "More formal", "Original selection"), config, true, true,
            cancellation = CancellationToken(), followUp = card)
        assertTrue(requests.last().contains("Rewritten."))
        assertTrue(requests.last().contains("More formal"))
        assertEquals(2, history.search().size)
        val offline = pipeline.execute(input, config, true, false)
        assertEquals("Make it shorter", offline.outputText)
        assertEquals(AiTurnStatus.FAILED, offline.status)
        assertNotNull(offline.resultCard)
    }

    @Test fun failedAsrKeepsRetryAudioWithoutCompletingTrialAndCancelledTurnDoesNotCompleteTrial() {
        val preferences = AppPreferences(RuntimeEnvironment.getApplication()).apply { saveAudio = true }
        val history = InMemoryHistoryRepository()
        val client = OpenAiCompatibleClient(InMemoryApiKeyStore(), HttpTransport { _, _ -> error("unexpected request") })
        val pipeline = ImeAiPipeline(AiWorkflowOrchestrator(client), history, preferences, temporary.newFolder(), {}, {})
        pipeline.asrFailed(AiInput(AiMode.TRANSCRIBE_POLISH), config, listOf(shortArrayOf(5)))
        assertFalse(preferences.sampleDictationCompleted)
        assertEquals("ASR_FAILED", history.search().single().errorCode)
        assertTrue(File(history.search().single().cachedAudioPath!!).isFile)
        val cancelled = pipeline.execute(AiInput(AiMode.TRANSCRIBE_POLISH, "ignored"), config, true, true,
            cancellation = CancellationToken().apply { cancel() })
        assertEquals(AiTurnStatus.CANCELLED, cancelled.status)
        assertFalse(preferences.sampleDictationCompleted)
    }

    private class FakeEditor : ResultEditor {
        var text: String? = null
        var copied: String? = null
        var appendPosition: Int? = null
        var followedUp = false
        override fun replace(text: String): Boolean { this.text = text; return true }
        override fun append(text: String, position: Int): Boolean { this.text = text; appendPosition = position; return true }
        override fun copy(text: String) { copied = text }
        override fun followUp() { followedUp = true }
    }
}
