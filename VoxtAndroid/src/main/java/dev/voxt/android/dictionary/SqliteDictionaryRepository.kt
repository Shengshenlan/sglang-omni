package dev.voxt.android.dictionary

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.Closeable
import org.json.JSONArray

class SqliteDictionaryRepository @JvmOverloads constructor(context: Context, databaseName: String = "voxt_dictionary.db") : DictionaryRepository, Closeable {
    private val helper = object : SQLiteOpenHelper(context.applicationContext, databaseName, null, 1) {
        override fun onCreate(database: SQLiteDatabase) {
            database.execSQL("CREATE TABLE dictionary (id TEXT PRIMARY KEY, term TEXT NOT NULL COLLATE NOCASE UNIQUE, aliases TEXT NOT NULL, phonetic_aliases TEXT NOT NULL)")
        }
        override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            throw IllegalStateException("Unsupported dictionary schema upgrade: $oldVersion to $newVersion")
        }
    }

    override fun get(id: String): DictionaryEntry? = helper.readableDatabase.query("dictionary", null, "id = ?", arrayOf(id), null, null, null).use {
        if (it.moveToFirst()) readEntry(it) else null
    }

    override fun list(keyword: String): List<DictionaryEntry> = helper.readableDatabase.query("dictionary", null, null, null, null, null, "term COLLATE NOCASE ASC").use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val entry = readEntry(cursor)
                if ((listOf(entry.term) + entry.aliases + entry.phoneticAliases).any { it.contains(keyword, ignoreCase = true) }) add(entry)
            }
        }
    }

    override fun upsert(entry: DictionaryEntry): DictionaryEntry {
        val database = helper.writableDatabase
        database.beginTransaction()
        try {
            val duplicateId = database.query("dictionary", arrayOf("id"), "term = ? COLLATE NOCASE", arrayOf(entry.term), null, null, null).use {
                if (it.moveToFirst()) it.getString(0) else null
            }
            require(duplicateId == null || duplicateId == entry.id || get(entry.id) == null) { "Term already exists" }
            val saved = entry.copy(id = duplicateId ?: entry.id)
            val values = ContentValues().apply {
                put("id", saved.id); put("term", saved.term)
                put("aliases", JSONArray(saved.aliases).toString())
                put("phonetic_aliases", JSONArray(saved.phoneticAliases).toString())
            }
            if (database.update("dictionary", values, "id = ?", arrayOf(saved.id)) == 0) database.insertOrThrow("dictionary", null, values)
            database.setTransactionSuccessful()
            return saved
        } finally { database.endTransaction() }
    }

    override fun upsertAll(entries: List<DictionaryEntry>) {
        val database = helper.writableDatabase
        database.beginTransaction()
        try {
            entries.forEach { upsert(it) }
            database.setTransactionSuccessful()
        } finally { database.endTransaction() }
    }

    override fun delete(id: String): Boolean = helper.writableDatabase.delete("dictionary", "id = ?", arrayOf(id)) > 0
    override fun close() { helper.close() }

    private fun readEntry(cursor: Cursor): DictionaryEntry {
        fun text(column: String): String = cursor.getString(cursor.getColumnIndexOrThrow(column))
        fun aliases(column: String): List<String> {
            val values = JSONArray(text(column))
            return (0 until values.length()).map { values.getString(it) }
        }
        return DictionaryEntry(text("term"), aliases("aliases"), aliases("phonetic_aliases"), text("id"))
    }
}
