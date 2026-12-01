package dev.voxt.android.history

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.voxt.android.llm.AiMode
import dev.voxt.android.llm.AiTurnStatus
import dev.voxt.android.llm.ChatMessage
import dev.voxt.android.llm.ChatRole
import java.io.Closeable
import java.io.File
import org.json.JSONArray

class SqliteHistoryRepository @JvmOverloads constructor(
    context: Context,
    databaseName: String = "voxt_history.db",
    private val audioCacheDirectory: File = File(context.cacheDir, "voxt_audio"),
) : HistoryRepository, Closeable {
    private val helper = object : SQLiteOpenHelper(context.applicationContext, databaseName, null, 1) {
        override fun onCreate(database: SQLiteDatabase) {
            database.execSQL("""
                CREATE TABLE history (
                    id TEXT PRIMARY KEY, timestamp_millis INTEGER NOT NULL, mode TEXT NOT NULL,
                    raw_asr_text TEXT NOT NULL, llm_output TEXT, status TEXT NOT NULL, error_code TEXT,
                    target_app_package TEXT, cached_audio_path TEXT, selected_text TEXT,
                    previous_turns TEXT NOT NULL, target_language TEXT NOT NULL, custom_prompt TEXT NOT NULL
                )
            """.trimIndent())
            database.execSQL("CREATE INDEX history_timestamp ON history(timestamp_millis DESC, id DESC)")
            database.execSQL("CREATE INDEX history_mode_status ON history(mode, status)")
        }
        override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            throw IllegalStateException("Unsupported history schema upgrade: $oldVersion to $newVersion")
        }
    }

    @Synchronized override fun upsert(record: HistoryRecord) {
        val previousAudioPath = get(record.id)?.cachedAudioPath
        val values = ContentValues().apply {
            put("id", record.id); put("timestamp_millis", record.timestampMillis)
            put("mode", record.mode.name); put("raw_asr_text", record.rawAsrText)
            put("llm_output", record.llmOutput); put("status", record.status.name)
            put("error_code", record.errorCode); put("target_app_package", record.targetAppPackageName)
            put("cached_audio_path", record.cachedAudioPath); put("selected_text", record.selectedText)
            put("previous_turns", HistoryExporter.turnsJson(record.previousTurns).toString())
            put("target_language", record.targetLanguage); put("custom_prompt", record.customPrompt)
        }
        val database = helper.writableDatabase
        database.insertWithOnConflict("history", null, values, SQLiteDatabase.CONFLICT_REPLACE).also {
            check(it != -1L) { "Could not save history" }
        }
        if (previousAudioPath != null && previousAudioPath != record.cachedAudioPath) deleteUnreferencedAudio(previousAudioPath)
    }

    override fun get(id: String): HistoryRecord? = helper.readableDatabase.query("history", null, "id = ?", arrayOf(id), null, null, null).use {
        if (it.moveToFirst()) readRecord(it) else null
    }

    override fun search(filter: HistoryFilter): List<HistoryRecord> {
        val clauses = mutableListOf<String>()
        val arguments = mutableListOf<String>()
        filter.mode?.let { clauses.add("mode = ?"); arguments.add(it.name) }
        filter.status?.let { clauses.add("status = ?"); arguments.add(it.name) }
        if (filter.keyword.isNotEmpty()) {
            clauses.add("(raw_asr_text LIKE ? ESCAPE '\\' OR llm_output LIKE ? ESCAPE '\\' OR selected_text LIKE ? ESCAPE '\\')")
            val literal = filter.keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            repeat(3) { arguments.add("%$literal%") }
        }
        return helper.readableDatabase.query("history", null, clauses.takeIf { it.isNotEmpty() }?.joinToString(" AND "),
            arguments.toTypedArray(), null, null, "timestamp_millis DESC, id DESC", "${filter.limit} OFFSET ${filter.offset}").use { cursor ->
            buildList { while (cursor.moveToNext()) add(readRecord(cursor)) }
        }
    }

    @Synchronized override fun delete(id: String): Boolean {
        val record = get(id) ?: return false
        val deleted = helper.writableDatabase.delete("history", "id = ?", arrayOf(id)) > 0
        if (deleted) record.cachedAudioPath?.let { deleteUnreferencedAudio(it) }
        return deleted
    }

    @Synchronized override fun cleanup(retention: HistoryRetention, nowMillis: Long): RetentionResult {
        require(nowMillis >= 0)
        val database = helper.writableDatabase
        val removedAudio = mutableSetOf<String>()
        var removedRecords = 0
        var clearedAudio = 0
        database.beginTransaction()
        try {
            val records = search(HistoryFilter(limit = Int.MAX_VALUE))
            records.forEachIndexed { index, record ->
                if (index >= retention.maxRecords || record.timestampMillis < nowMillis - retention.maxAgeDays * DAY_MILLIS) {
                    removedRecords += database.delete("history", "id = ?", arrayOf(record.id))
                    record.cachedAudioPath?.let { removedAudio.add(it) }
                }
            }
            var retainedBytes = 0L
            val audioRecords = search(HistoryFilter(limit = Int.MAX_VALUE)).filter { it.cachedAudioPath != null }
            audioRecords.groupBy { requireNotNull(it.cachedAudioPath) }.forEach { (path, references) ->
                val file = ownedAudioFile(path)
                val size = file?.takeIf { it.isFile }?.length() ?: 0L
                val newestTimestamp = references.maxOf { it.timestampMillis }
                if (file == null || !file.isFile || newestTimestamp < nowMillis - retention.audioMaxAgeDays * DAY_MILLIS ||
                    size > retention.audioMaxBytes - retainedBytes || retention.audioMaxBytes == 0L) {
                    clearedAudio += database.update("history", ContentValues().apply { putNull("cached_audio_path") }, "cached_audio_path = ?", arrayOf(path))
                    removedAudio.add(path)
                } else retainedBytes += size
            }
            database.setTransactionSuccessful()
        } finally { database.endTransaction() }
        removedAudio.forEach { deleteUnreferencedAudio(it) }
        return RetentionResult(removedRecords, clearedAudio)
    }

    override fun close() { helper.close() }

    private fun ownedAudioFile(path: String): File? {
        val file = File(path).canonicalFile
        val root = audioCacheDirectory.canonicalFile
        return file.takeIf { it.path.startsWith(root.path + File.separator) }
    }

    private fun deleteUnreferencedAudio(path: String) {
        val referenced = helper.readableDatabase.query("history", arrayOf("id"), "cached_audio_path = ?", arrayOf(path), null, null, null, "1").use { it.moveToFirst() }
        if (!referenced) ownedAudioFile(path)?.let { file ->
            if (file.isFile && !file.delete()) throw java.io.IOException("Could not remove cached audio")
        }
    }

    private fun readRecord(cursor: Cursor): HistoryRecord {
        fun text(column: String): String = cursor.getString(cursor.getColumnIndexOrThrow(column))
        fun nullable(column: String): String? = cursor.getColumnIndexOrThrow(column).let { if (cursor.isNull(it)) null else cursor.getString(it) }
        val conversation = JSONArray(text("previous_turns"))
        val turns = (0 until conversation.length()).map { index ->
            val message = conversation.getJSONObject(index)
            ChatMessage(ChatRole.values().first { it.wireName == message.getString("role") }, message.getString("content"))
        }
        return HistoryRecord(mode = AiMode.valueOf(text("mode")), rawAsrText = text("raw_asr_text"),
            llmOutput = nullable("llm_output"), status = AiTurnStatus.valueOf(text("status")), errorCode = nullable("error_code"),
            targetAppPackageName = nullable("target_app_package"), cachedAudioPath = nullable("cached_audio_path"),
            selectedText = nullable("selected_text"), previousTurns = turns, targetLanguage = text("target_language"),
            customPrompt = text("custom_prompt"), timestampMillis = cursor.getLong(cursor.getColumnIndexOrThrow("timestamp_millis")), id = text("id"))
    }
}
