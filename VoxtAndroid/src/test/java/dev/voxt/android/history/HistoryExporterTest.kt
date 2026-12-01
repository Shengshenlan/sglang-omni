package dev.voxt.android.history

import dev.voxt.android.llm.AiMode
import dev.voxt.android.llm.AiTurnStatus
import dev.voxt.android.llm.ChatMessage
import dev.voxt.android.llm.ChatRole
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryExporterTest {
    private val record = HistoryRecord(AiMode.REWRITE, "原文\n\"quoted\"", "```\nanswer\n```", AiTurnStatus.SUCCESS,
        targetAppPackageName = "dev.test.app", selectedText = "选中\\文字", previousTurns = listOf(
            ChatMessage(ChatRole.USER, "first"), ChatMessage(ChatRole.ASSISTANT, "answer")), timestampMillis = 0, id = "record-1")

    @Test fun jsonLinesKeepsUnicodeNewlinesNullsAndConversationWithoutBreakingRecords() {
        val output = HistoryExporter.jsonLines(listOf(record, record.copy(id = "record-2", llmOutput = null, status = AiTurnStatus.RAW_ASR, errorCode = "TIMEOUT")))
        val lines = output.trimEnd().lines()
        assertEquals(2, lines.size)
        val first = JSONObject(lines[0])
        assertEquals(record.rawAsrText, first.getString("rawAsrText"))
        assertEquals(record.selectedText, first.getString("selectedText"))
        assertEquals("1970-01-01T00:00:00Z", first.getString("timestamp"))
        assertEquals("answer", first.getJSONArray("previousTurns").getJSONObject(1).getString("content"))
        assertTrue(first.isNull("cachedAudioPath"))
        assertTrue(JSONObject(lines[1]).isNull("llmOutput"))
        assertEquals("TIMEOUT", JSONObject(lines[1]).getString("errorCode"))
    }

    @Test fun markdownFencesCannotBeBrokenByUserContent() {
        val output = HistoryExporter.markdown(listOf(record))
        assertTrue(output.contains("## 1970-01-01T00:00:00Z · REWRITE"))
        assertTrue(output.contains("Status: SUCCESS"))
        assertTrue(output.contains("````\n```\nanswer\n```\n````"))
        assertTrue(output.contains("### Selected text"))
        assertTrue(output.contains(record.rawAsrText))
        assertFalse(output.contains("null"))
        assertEquals("", HistoryExporter.jsonLines(emptyList()))
    }
}
