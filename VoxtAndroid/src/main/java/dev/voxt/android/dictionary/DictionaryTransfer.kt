package dev.voxt.android.dictionary

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

object DictionaryTransfer {
    @JvmStatic
    fun exportJson(entries: List<DictionaryEntry>): String {
        val values = JSONArray()
        entries.forEach { entry ->
            values.put(JSONObject().put("id", entry.id).put("term", entry.term)
                .put("replacementTerms", JSONArray(entry.aliases))
                .put("phoneticAliases", JSONArray(entry.phoneticAliases)))
        }
        return JSONObject().put("version", 3).put("entries", values).toString(2)
    }

    @JvmStatic
    fun importJson(text: String): List<DictionaryEntry> {
        require(text.length <= MAX_IMPORT_CHARACTERS) { "Dictionary import is too large" }
        val trimmed = text.trim().removePrefix("\uFEFF")
        val values = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed).getJSONArray("entries")
        require(values.length() <= MAX_ENTRIES) { "Too many dictionary entries" }
        return (0 until values.length()).map { index ->
            val value = values.getJSONObject(index)
            val aliases = value.optJSONArray("replacementTerms") ?: value.optJSONArray("aliases")
            DictionaryEntry(
                term = value.getString("term").trim(),
                aliases = strings(aliases),
                phoneticAliases = strings(value.optJSONArray("phoneticAliases")),
                id = value.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            )
        }.distinctBy { it.term.lowercase(java.util.Locale.ROOT) }
    }

    @JvmStatic
    fun exportText(entries: List<DictionaryEntry>): String = entries.joinToString("\n") { entry ->
        listOf(escape(entry.term), entry.aliases.joinToString("|") { escape(it) },
            entry.phoneticAliases.joinToString("|") { escape(it) }).joinToString("\t").trimEnd('\t')
    }

    @JvmStatic
    fun importText(text: String): List<DictionaryEntry> {
        require(text.length <= MAX_IMPORT_CHARACTERS) { "Dictionary import is too large" }
        val lines = text.removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.toList()
        require(lines.size <= MAX_ENTRIES) { "Too many dictionary entries" }
        return lines.map { line ->
            val columns = splitEscaped(line, '\t')
            require(columns.size <= 3) { "Expected term, aliases and phonetic aliases" }
            if (columns.size == 1 && (line.contains(" -> ") || line.contains(" → "))) {
                val mapping = line.split(if (line.contains(" -> ")) " -> " else " → ", limit = 2)
                DictionaryEntry(term = unescape(mapping[1]).trim(), aliases = listOf(unescape(mapping[0]).trim()))
            } else {
                DictionaryEntry(term = unescape(columns[0]).trim(),
                    aliases = columns.getOrNull(1)?.let { aliases(it) }.orEmpty(),
                    phoneticAliases = columns.getOrNull(2)?.let { aliases(it) }.orEmpty())
            }
        }.distinctBy { it.term.lowercase(java.util.Locale.ROOT) }
    }

    @JvmStatic
    fun toPromptGlossary(entries: List<DictionaryEntry>): String {
        val values = JSONArray()
        entries.forEach { entry -> values.put(JSONObject().put("term", entry.term)
            .put("aliases", JSONArray((entry.aliases + entry.phoneticAliases).distinct()))) }
        return values.toString()
    }

    private fun strings(values: JSONArray?): List<String> = if (values == null) emptyList() else
        (0 until values.length()).map { values.getString(it).trim() }.filter { it.isNotBlank() }.distinct()

    private fun aliases(text: String): List<String> = splitEscaped(text, '|').map { unescape(it).trim() }.filter { it.isNotBlank() }.distinct()

    private fun escape(text: String): String = text.replace("\\", "\\\\").replace("\t", "\\t")
        .replace("\n", "\\n").replace("\r", "\\r").replace("|", "\\|").replace("→", "\\u2192")
        .replace(" -> ", " \\u002d> ")

    private fun splitEscaped(text: String, delimiter: Char): List<String> {
        val parts = mutableListOf<String>()
        val part = StringBuilder()
        var escaped = false
        text.forEach { character ->
            if (character == delimiter && !escaped) { parts.add(part.toString()); part.clear() }
            else part.append(character)
            escaped = !escaped && character == '\\'
        }
        parts.add(part.toString())
        return parts
    }

    private fun unescape(text: String): String {
        val result = StringBuilder()
        var index = 0
        while (index < text.length) {
            val character = text[index++]
            if (character != '\\' || index == text.length) { result.append(character); continue }
            when (val escaped = text[index++]) {
                't' -> result.append('\t')
                'n' -> result.append('\n')
                'r' -> result.append('\r')
                '\\', '|' -> result.append(escaped)
                'u' -> {
                    val code = text.substring(index, minOf(index + 4, text.length))
                    if (code == "2192" || code == "002d") { result.append(code.toInt(16).toChar()); index += 4 }
                    else result.append("\\u")
                }
                else -> result.append('\\').append(escaped)
            }
        }
        return result.toString()
    }

    private const val MAX_IMPORT_CHARACTERS = 1_048_576
    private const val MAX_ENTRIES = 5000
}
