package dev.voxt.android.app

import android.content.Context
import dev.voxt.android.llm.LlmEndpointConfig

/** Stores non-secret configuration only; credentials live in ApiKeyStore. */
class LlmSettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("voxt_llm", Context.MODE_PRIVATE)
    val enabled: Boolean get() = preferences.getBoolean("enabled", false)

    fun load(): LlmEndpointConfig = LlmEndpointConfig(
        baseUrl = preferences.getString("endpoint", "").orEmpty(),
        modelName = preferences.getString("model", "").orEmpty(),
        connectTimeoutMillis = preferences.getInt("connect_timeout", 10_000),
        readTimeoutMillis = preferences.getInt("read_timeout", 60_000),
        requestTimeoutMillis = preferences.getLong("request_timeout", 90_000),
        targetLanguage = preferences.getString("target_language", "English").orEmpty(),
        customPrompt = preferences.getString("custom_prompt", "").orEmpty(),
        polishEnabled = preferences.getBoolean("polish", true),
        stream = preferences.getBoolean("stream", false),
        apiKeyId = preferences.getString("key_id", "default").orEmpty(),
    )

    @Synchronized fun save(config: LlmEndpointConfig, enabled: Boolean) {
        if (config.baseUrl.isNotBlank()) {
            require(java.net.URI(config.chatCompletionsUrl()).scheme == "https") { "LLM_INVALID_CONFIG" }
        }
        require(!enabled || config.isConfigured) { "LLM_INVALID_CONFIG" }
        check(preferences.edit().putString("endpoint", config.baseUrl).putString("model", config.modelName)
            .putInt("connect_timeout", config.connectTimeoutMillis).putInt("read_timeout", config.readTimeoutMillis)
            .putLong("request_timeout", config.requestTimeoutMillis).putString("target_language", config.targetLanguage)
            .putString("custom_prompt", config.customPrompt).putBoolean("polish", config.polishEnabled)
            .putBoolean("stream", config.stream).putString("key_id", config.apiKeyId).putBoolean("enabled", enabled)
            .commit()) { "SETTINGS_WRITE_FAILED" }
    }

    @Synchronized fun cycleTargetLanguage(): String {
        val languages = dev.voxt.android.llm.TargetLanguages.COMMON.values.toList()
        val config = load()
        val next = languages[(languages.indexOf(config.targetLanguage) + 1) % languages.size]
        save(config.copy(targetLanguage = next), enabled)
        return next
    }
}
