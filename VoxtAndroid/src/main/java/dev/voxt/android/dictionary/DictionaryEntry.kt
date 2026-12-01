package dev.voxt.android.dictionary

import java.util.UUID

data class DictionaryEntry @JvmOverloads constructor(
    val term: String,
    val aliases: List<String> = emptyList(),
    val phoneticAliases: List<String> = emptyList(),
    val id: String = UUID.randomUUID().toString(),
) {
    init {
        require(id.isNotBlank() && term.isNotBlank()) { "Dictionary term and ID are required" }
        require(aliases.none { it.isBlank() } && phoneticAliases.none { it.isBlank() })
    }
}
