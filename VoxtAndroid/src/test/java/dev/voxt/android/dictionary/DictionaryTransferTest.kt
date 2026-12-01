package dev.voxt.android.dictionary

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DictionaryTransferTest {
    private val entries = listOf(DictionaryEntry("SGLang-Omni", listOf("s g lang", "sglang omni"), listOf("思记浪"), "one"),
        DictionaryEntry("张三丰", listOf("张三峰"), id = "two"))

    @Test fun jsonRoundTripPreservesDictionaryAndDesktopExportFormat() {
        assertEquals(entries, DictionaryTransfer.importJson(DictionaryTransfer.exportJson(entries)))
        val legacy = """{"version":3,"categories":[{"name":"Default"}],"entries":[{"term":"SGLang-Omni","replacementTerms":["s g lang"],"categoryNameSnapshot":"Default"}]}"""
        val imported = DictionaryTransfer.importJson(legacy).single()
        assertEquals("SGLang-Omni", imported.term)
        assertEquals(listOf("s g lang"), imported.aliases)
        assertTrue(DictionaryTransfer.toPromptGlossary(listOf(imported)).contains("s g lang"))
    }

    @Test fun plainTextRoundTripHandlesSeparatorsUnicodeAndBackslashes() {
        val unusual = entries + DictionaryEntry("Pipe|Term", listOf("tab\talias", "line\nbreak", "C:\\project|name"), listOf("sound")) +
            DictionaryEntry("left -> right", listOf("x → y"))
        val imported = DictionaryTransfer.importText(DictionaryTransfer.exportText(unusual))
        assertEquals(unusual.map { it.term }, imported.map { it.term })
        assertEquals(unusual.map { it.aliases }, imported.map { it.aliases })
        assertEquals(unusual.map { it.phoneticAliases }, imported.map { it.phoneticAliases })
    }

    @Test fun importsSimpleTermsAndWrongToRightMappingsAndInjectsPhonetics() {
        val imported = DictionaryTransfer.importText("SGLang\n张三峰 -> 张三丰\n语音 → 语言\n")
        assertEquals(listOf("SGLang", "张三丰", "语言"), imported.map { it.term })
        assertEquals(listOf("张三峰"), imported[1].aliases)
        val prompt = JSONArray(DictionaryTransfer.toPromptGlossary(entries))
        val aliases = prompt.getJSONObject(0).getJSONArray("aliases")
        assertEquals("思记浪", aliases.getString(2))
    }

    @Test fun repositoryCrudAndImportMergeKeepOneCanonicalTerm() {
        val repository = InMemoryDictionaryRepository()
        repository.upsertAll(entries)
        val saved = repository.upsert(DictionaryEntry("SGLang-Omni", listOf("new alias")))
        assertEquals("one", saved.id)
        assertEquals(2, repository.list().size)
        assertEquals(listOf(saved), repository.list("new alias"))
        repository.upsert(saved.copy(term = "SGLang Omni"))
        assertEquals("SGLang Omni", repository.get(saved.id)?.term)
        assertTrue(repository.delete(saved.id))
        assertEquals(1, repository.list().size)
    }
}
