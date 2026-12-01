package dev.voxt.android.history

import dev.voxt.android.llm.AiMode
import dev.voxt.android.llm.AiTurnStatus
import dev.voxt.android.llm.LlmEndpointConfig
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryRepositoryTest {
    @Test fun crudSearchFiltersAndRetentionPreserveRetryInputs() {
        val repository = InMemoryHistoryRepository()
        val old = HistoryRecord(AiMode.TRANSCRIBE_POLISH, "old", timestampMillis = 1)
        val failed = HistoryRecord(AiMode.TRANSLATE, "", status = AiTurnStatus.FAILED, errorCode = "TIMEOUT",
            selectedText = "你好 100%", targetLanguage = "ja", customPrompt = "formal", timestampMillis = 10 * DAY_MILLIS)
        val newest = HistoryRecord(AiMode.REWRITE, "question", llmOutput = "100% answer", timestampMillis = 11 * DAY_MILLIS)
        listOf(old, failed, newest).forEach { repository.upsert(it) }
        assertEquals(listOf(newest, failed), repository.search(HistoryFilter(keyword = "100%")))
        assertEquals(listOf(failed), repository.search(HistoryFilter(mode = AiMode.TRANSLATE, status = AiTurnStatus.FAILED)))
        val retry = repository.buildRetryInput(failed.id, RetryKind.RERUN_LLM)
        assertEquals("你好 100%", retry.input.selectedText)
        assertEquals("ja", retry.configuration(LlmEndpointConfig()).targetLanguage)
        assertEquals("formal", retry.customPrompt)
        repository.upsert(newest.copy(llmOutput = "updated"))
        assertEquals("updated", repository.get(newest.id)?.copyText)
        assertEquals(1, repository.cleanup(HistoryRetention(maxAgeDays = 20, maxRecords = 2), 12 * DAY_MILLIS).deletedRecords)
        assertNull(repository.get(old.id))
        assertTrue(repository.delete(failed.id))
        assertFalse(repository.delete(failed.id))
    }

    @Test fun cachedAudioRetryChecksFileStillExists() {
        val file = File.createTempFile("voxt-history", ".wav")
        val repository = InMemoryHistoryRepository()
        val record = HistoryRecord(AiMode.TRANSCRIBE_POLISH, "", status = AiTurnStatus.FAILED, errorCode = "ASR_FAILED", cachedAudioPath = file.absolutePath)
        repository.upsert(record)
        try { assertEquals(file.absolutePath, repository.buildRetryInput(record.id, RetryKind.RETRANSCRIBE_AUDIO).cachedAudioPath) }
        finally { file.delete() }
        try {
            repository.buildRetryInput(record.id, RetryKind.RETRANSCRIBE_AUDIO)
            throw AssertionError("Missing cached audio must not be retried")
        } catch (_: IllegalArgumentException) { }
    }
}
