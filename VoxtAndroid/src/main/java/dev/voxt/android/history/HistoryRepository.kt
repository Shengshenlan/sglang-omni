package dev.voxt.android.history

import dev.voxt.android.llm.AiMode
import java.io.File

interface HistoryRepository {
    fun upsert(record: HistoryRecord)
    fun get(id: String): HistoryRecord?
    fun search(filter: HistoryFilter = HistoryFilter()): List<HistoryRecord>
    fun delete(id: String): Boolean
    fun cleanup(retention: HistoryRetention, nowMillis: Long = System.currentTimeMillis()): RetentionResult

    fun buildRetryInput(id: String, kind: RetryKind): HistoryRetryInput {
        val record = requireNotNull(get(id)) { "History record no longer exists" }
        if (kind == RetryKind.RETRANSCRIBE_AUDIO) {
            require(record.cachedAudioPath?.let { File(it).isFile } == true) { "Cached audio is unavailable" }
        } else {
            require(record.rawAsrText.isNotBlank() || (record.mode == AiMode.TRANSLATE && !record.selectedText.isNullOrBlank())) { "No text is available; transcribe cached audio first" }
        }
        return HistoryRetryInput(kind, record.aiInput(), record.cachedAudioPath, record.targetLanguage, record.customPrompt)
    }
}

class InMemoryHistoryRepository : HistoryRepository {
    private val records = linkedMapOf<String, HistoryRecord>()
    @Synchronized override fun upsert(record: HistoryRecord) { records[record.id] = record }
    @Synchronized override fun get(id: String): HistoryRecord? = records[id]
    @Synchronized override fun search(filter: HistoryFilter): List<HistoryRecord> = records.values.filter { record ->
        (filter.mode == null || record.mode == filter.mode) && (filter.status == null || record.status == filter.status) &&
            listOf(record.rawAsrText, record.llmOutput.orEmpty(), record.selectedText.orEmpty()).any { it.contains(filter.keyword, ignoreCase = true) }
    }.sortedWith(compareByDescending<HistoryRecord> { it.timestampMillis }.thenByDescending { it.id })
        .drop(filter.offset).take(filter.limit)

    @Synchronized override fun delete(id: String): Boolean = records.remove(id) != null
    @Synchronized override fun cleanup(retention: HistoryRetention, nowMillis: Long): RetentionResult {
        val ordered = search(HistoryFilter(limit = Int.MAX_VALUE))
        val expired = ordered.filterIndexed { index, record ->
            index >= retention.maxRecords || record.timestampMillis < nowMillis - retention.maxAgeDays * DAY_MILLIS
        }
        expired.forEach { records.remove(it.id) }
        val audioExpired = records.values.filter { it.cachedAudioPath != null &&
            (retention.audioMaxBytes == 0L || it.timestampMillis < nowMillis - retention.audioMaxAgeDays * DAY_MILLIS) }
        audioExpired.forEach { records[it.id] = it.copy(cachedAudioPath = null) }
        return RetentionResult(expired.size, audioExpired.size)
    }
}

internal const val DAY_MILLIS = 86_400_000L
