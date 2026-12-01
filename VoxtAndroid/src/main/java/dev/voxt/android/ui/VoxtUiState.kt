package dev.voxt.android.ui

import dev.voxt.android.models.LocalModelState
import dev.voxt.android.models.ModelCatalog
import dev.voxt.android.models.ModelDownloadProgress

data class HistoryItemUi(val id: String, val original: String, val result: String, val timeLabel: String, val canRetry: Boolean = true, val mode: String = "", val status: String = "")
data class DictionaryItemUi(val id: String, val phrase: String, val replacement: String)
data class AiServiceUiState(
    val enabled: Boolean = false,
    val endpoint: String = "",
    val model: String = "",
    val hasApiKey: Boolean = false,
    val testing: Boolean = false,
    val status: String = "尚未配置",
    val polishEnabled: Boolean = true,
)
data class PrivacyUiState(val saveHistory: Boolean = true, val saveAudio: Boolean = false,
    val autoInsert: Boolean = false, val holdToTalk: Boolean = false,
    val idleUnloadTimeoutMillis: Long = 180_000, val retentionDays: Int = 30)
class ExportDocument(val name: String, val mimeType: String, val text: String, val id: String = java.util.UUID.randomUUID().toString()) {
    override fun toString(): String = "ExportDocument(redacted)"
}
data class ModelsUiState(
    val models: List<LocalModelState> = ModelCatalog.models.map { LocalModelState(it, false, false, 0) },
    val progress: ModelDownloadProgress? = null,
    val busyModelId: String? = null,
    val installedBytes: Long = 0,
    val partialBytes: Long = 0,
)
data class VoxtUiState(
    val onboarding: OnboardingState = OnboardingState(),
    val models: ModelsUiState = ModelsUiState(),
    val aiService: AiServiceUiState = AiServiceUiState(),
    val history: List<HistoryItemUi> = emptyList(),
    val recentHistory: List<HistoryItemUi> = emptyList(),
    val exportDocument: ExportDocument? = null,
    val copyText: String? = null,
    val pendingAudioRetryId: String? = null,
    val dictionary: List<DictionaryItemUi> = emptyList(),
    val privacy: PrivacyUiState = PrivacyUiState(),
    val repositoriesConnected: Boolean = false,
    val status: String = "离线听写 · 在输入框中切换到 Voxt 开始",
    val notice: String? = null,
    val recentErrorCodes: List<String> = emptyList(),
)

sealed interface VoxtAction {
    data object Refresh : VoxtAction
    data object ConsumeExport : VoxtAction
    data object ConsumeCopy : VoxtAction
    data class SearchHistory(val keyword: String, val mode: dev.voxt.android.llm.AiMode? = null,
        val status: dev.voxt.android.llm.AiTurnStatus? = null) : VoxtAction
    data class CopyHistory(val id: String) : VoxtAction
    data object ExportHistoryJsonLines : VoxtAction
    data class EditDictionaryEntry(val id: String, val phrase: String, val replacement: String) : VoxtAction
    class ImportDictionary(val text: String, val json: Boolean) : VoxtAction {
        override fun toString(): String = "ImportDictionary(redacted)"
    }
    data class ExportDictionary(val json: Boolean) : VoxtAction
    data object PickDictionaryImport : VoxtAction
    data class SetAutoInsert(val enabled: Boolean) : VoxtAction
    data class SetHoldToTalk(val enabled: Boolean) : VoxtAction
    data class SetIdleUnloadTimeout(val milliseconds: Long) : VoxtAction
    data class SetRetentionDays(val days: Int) : VoxtAction
    data object CleanupHistory : VoxtAction
    data object RequestMicrophone : VoxtAction
    data object OpenImeSettings : VoxtAction
    data object PickKeyboard : VoxtAction
    data class DownloadModel(val id: String) : VoxtAction
    data class CancelDownload(val id: String) : VoxtAction
    data class ActivateModel(val id: String) : VoxtAction
    data class DeleteModel(val id: String) : VoxtAction
    class SaveAiService(val endpoint: String, val model: String, val newApiKey: String?, val enabled: Boolean) : VoxtAction {
        override fun toString(): String = "SaveAiService([REDACTED])"
    }
    data object TestAiService : VoxtAction
    data class SetPolishEnabled(val enabled: Boolean) : VoxtAction
    data object ClearApiKey : VoxtAction
    data class RetryHistory(val id: String) : VoxtAction
    data class DeleteHistory(val id: String) : VoxtAction
    data object ExportHistory : VoxtAction
    data class AddDictionaryEntry(val phrase: String, val replacement: String) : VoxtAction
    data class DeleteDictionaryEntry(val id: String) : VoxtAction
    data class SetSaveHistory(val enabled: Boolean) : VoxtAction
    data class SetSaveAudio(val enabled: Boolean) : VoxtAction
    data object ClearHistory : VoxtAction
    data object ExportDiagnostics : VoxtAction
}
