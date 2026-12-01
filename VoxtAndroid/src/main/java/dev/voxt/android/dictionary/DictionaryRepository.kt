package dev.voxt.android.dictionary

interface DictionaryRepository {
    fun get(id: String): DictionaryEntry?
    fun list(keyword: String = ""): List<DictionaryEntry>
    fun upsert(entry: DictionaryEntry): DictionaryEntry
    fun upsertAll(entries: List<DictionaryEntry>)
    fun delete(id: String): Boolean
}

class InMemoryDictionaryRepository : DictionaryRepository {
    private val entries = linkedMapOf<String, DictionaryEntry>()

    @Synchronized override fun get(id: String): DictionaryEntry? = entries[id]
    @Synchronized override fun list(keyword: String): List<DictionaryEntry> = entries.values.filter { entry ->
        (listOf(entry.term) + entry.aliases + entry.phoneticAliases).any { it.contains(keyword, ignoreCase = true) }
    }.sortedBy { it.term }

    @Synchronized override fun upsert(entry: DictionaryEntry): DictionaryEntry {
        val duplicate = entries.values.find { it.term.equals(entry.term, ignoreCase = true) && it.id != entry.id }
        require(duplicate == null || entry.id !in entries) { "Term already exists" }
        val saved = entry.copy(id = duplicate?.id ?: entry.id)
        entries[saved.id] = saved
        return saved
    }

    @Synchronized override fun upsertAll(entries: List<DictionaryEntry>) {
        val previous = this.entries.toMap()
        try { entries.forEach { upsert(it) } } catch (error: IllegalArgumentException) {
            this.entries.clear()
            this.entries.putAll(previous)
            throw error
        }
    }

    @Synchronized override fun delete(id: String): Boolean = entries.remove(id) != null
}
