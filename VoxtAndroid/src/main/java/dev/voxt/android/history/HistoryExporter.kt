package dev.voxt.android.history

import dev.voxt.android.llm.ChatMessage
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

object HistoryExporter {
    @JvmStatic
    fun jsonLines(records: List<HistoryRecord>): String = records.joinToString("\n", postfix = if (records.isEmpty()) "" else "\n") { record ->
        JSONObject().put("id", record.id).put("timestampMillis", record.timestampMillis)
            .put("timestamp", Instant.ofEpochMilli(record.timestampMillis).toString())
            .put("mode", record.mode.name).put("status", record.status.name)
            .put("rawAsrText", record.rawAsrText).put("llmOutput", record.llmOutput ?: JSONObject.NULL)
            .put("errorCode", record.errorCode ?: JSONObject.NULL)
            .put("targetAppPackageName", record.targetAppPackageName ?: JSONObject.NULL)
            .put("cachedAudioPath", record.cachedAudioPath ?: JSONObject.NULL)
            .put("selectedText", record.selectedText ?: JSONObject.NULL)
            .put("targetLanguage", record.targetLanguage).put("customPrompt", record.customPrompt)
            .put("previousTurns", turnsJson(record.previousTurns)).toString()
    }

    @JvmStatic
    fun markdown(records: List<HistoryRecord>): String = buildString {
        append("# Voxt history\n")
        records.forEach { record ->
            append("\n## ${Instant.ofEpochMilli(record.timestampMillis)} · ${record.mode.name}\n\n")
            append("Status: ${record.status.name}\n")
            record.errorCode?.let { append("\nError: ${inline(it)}\n") }
            record.targetAppPackageName?.let { append("\nApp: ${inline(it)}\n") }
            append("\n### Original speech\n\n${block(record.rawAsrText)}\n")
            record.selectedText?.let { append("\n### Selected text\n\n${block(it)}\n") }
            record.llmOutput?.let { append("\n### Result\n\n${block(it)}\n") }
        }
    }

    internal fun turnsJson(turns: List<ChatMessage>): JSONArray = JSONArray().apply {
        turns.forEach { put(JSONObject().put("role", it.role.wireName).put("content", it.content)) }
    }

    private fun block(text: String): String {
        val longestFence = Regex("`+").findAll(text).maxOfOrNull { it.value.length } ?: 0
        val fence = "`".repeat(maxOf(3, longestFence + 1))
        return "$fence\n$text\n$fence"
    }

    private fun inline(text: String): String = text.replace("\n", " ").replace("\r", " ")
        .replace("\\", "\\\\").replace("`", "\\`").replace("*", "\\*").replace("_", "\\_")
        .replace("<", "&lt;").replace(">", "&gt;").replace("[", "\\[").replace("]", "\\]")
}
