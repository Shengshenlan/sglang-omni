package dev.voxt.android.history

import android.content.Context
import dev.voxt.android.llm.AiMode
import dev.voxt.android.llm.AiTurnStatus
import dev.voxt.android.llm.ChatMessage
import dev.voxt.android.llm.ChatRole
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class SqliteHistoryRepositoryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun saveReopenFilterLiteralSearchUpdateAndDeleteUseRealSqlite() {
        val databaseName = "history-${UUID.randomUUID()}.db"
        val record = HistoryRecord(AiMode.TRANSLATE, "hello 100%_", "你好", AiTurnStatus.SUCCESS,
            targetAppPackageName = "dev.editor", selectedText = "source", targetLanguage = "zh-Hans",
            previousTurns = listOf(ChatMessage(ChatRole.USER, "first"), ChatMessage(ChatRole.ASSISTANT, "answer")))
        try {
            SqliteHistoryRepository(context, databaseName).use { repository ->
                repository.upsert(record)
                repository.upsert(record.copy(id = "other", rawAsrText = "hello 100xx", llmOutput = null, status = AiTurnStatus.FAILED))
            }
            SqliteHistoryRepository(context, databaseName).use { repository ->
                assertEquals(record, repository.get(record.id))
                assertEquals(listOf(record), repository.search(HistoryFilter(keyword = "%_", mode = AiMode.TRANSLATE, status = AiTurnStatus.SUCCESS)))
                assertEquals(1, repository.search(HistoryFilter(status = AiTurnStatus.FAILED)).size)
                repository.upsert(record.copy(llmOutput = "updated"))
                assertEquals("updated", repository.get(record.id)?.llmOutput)
                assertEquals(2, repository.search(HistoryFilter()).size)
                assertTrue(repository.delete(record.id))
                assertNull(repository.get(record.id))
            }
        } finally { context.deleteDatabase(databaseName) }
    }

    @Test fun retentionHonorsAudioBudgetAndNeverDeletesFilesOutsideOwnedCache() {
        val databaseName = "history-${UUID.randomUUID()}.db"
        val root = File(context.cacheDir, "audio-${UUID.randomUUID()}").apply { mkdirs() }
        val oldAudio = File(root, "old.wav").apply { writeBytes(ByteArray(8)) }
        val newAudio = File(root, "new.wav").apply { writeBytes(ByteArray(8)) }
        val externalAudio = File(context.cacheDir, "external-${UUID.randomUUID()}.wav").apply { writeBytes(ByteArray(8)) }
        try {
            SqliteHistoryRepository(context, databaseName, root).use { repository ->
                val old = HistoryRecord(AiMode.TRANSCRIBE_POLISH, "old", timestampMillis = 5 * DAY_MILLIS, cachedAudioPath = oldAudio.absolutePath)
                val latest = old.copy(id = "latest", timestampMillis = 6 * DAY_MILLIS, cachedAudioPath = newAudio.absolutePath)
                val external = old.copy(id = "external", timestampMillis = 7 * DAY_MILLIS, cachedAudioPath = externalAudio.absolutePath)
                listOf(old, latest, external).forEach { repository.upsert(it) }
                val result = repository.cleanup(HistoryRetention(maxAgeDays = 30, maxRecords = 10, audioMaxAgeDays = 30, audioMaxBytes = 8), 8 * DAY_MILLIS)
                assertEquals(2, result.clearedAudioPaths)
                assertFalse(oldAudio.exists())
                assertTrue(newAudio.exists())
                assertTrue(externalAudio.exists())
                assertNull(repository.get(old.id)?.cachedAudioPath)
                assertEquals(newAudio.absolutePath, repository.get(latest.id)?.cachedAudioPath)
                assertEquals(2, repository.cleanup(HistoryRetention(maxRecords = 1), 8 * DAY_MILLIS).deletedRecords)
                assertFalse(newAudio.exists())
            }
        } finally { context.deleteDatabase(databaseName); root.deleteRecursively(); externalAudio.delete() }
    }

    @Test fun sharedAudioRemainsUntilLastReferenceIsDeleted() {
        val databaseName = "history-${UUID.randomUUID()}.db"
        val root = File(context.cacheDir, "shared-${UUID.randomUUID()}").apply { mkdirs() }
        val audio = File(root, "recording.wav").apply { writeText("audio") }
        try {
            SqliteHistoryRepository(context, databaseName, root).use { repository ->
                val record = HistoryRecord(AiMode.TRANSCRIBE_POLISH, "hello", cachedAudioPath = audio.absolutePath)
                repository.upsert(record)
                repository.upsert(record.copy(id = "retry"))
                repository.delete(record.id)
                assertTrue(audio.exists())
                repository.delete("retry")
                assertFalse(audio.exists())
            }
        } finally { context.deleteDatabase(databaseName); root.deleteRecursively() }
    }
}
