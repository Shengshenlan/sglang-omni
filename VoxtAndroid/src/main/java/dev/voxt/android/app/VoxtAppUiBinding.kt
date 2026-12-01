package dev.voxt.android.app

import android.content.Context
import dev.voxt.android.diagnostics.DiagnosticRedactor
import dev.voxt.android.dictionary.DictionaryEntry
import dev.voxt.android.dictionary.DictionaryRepository
import dev.voxt.android.dictionary.DictionaryTransfer
import dev.voxt.android.history.HistoryExporter
import dev.voxt.android.history.HistoryFilter
import dev.voxt.android.history.HistoryRecord
import dev.voxt.android.history.HistoryRepository
import dev.voxt.android.history.HistoryRetention
import dev.voxt.android.history.RetryKind
import dev.voxt.android.ime.ImePreferences
import dev.voxt.android.llm.AiTurnStatus
import dev.voxt.android.llm.AiWorkflowOrchestrator
import dev.voxt.android.llm.ApiKeyStore
import dev.voxt.android.llm.OpenAiCompatibleClient
import dev.voxt.android.models.ModelDownloadCancellation
import dev.voxt.android.models.ModelKind
import dev.voxt.android.models.ModelManager
import dev.voxt.android.ui.AiServiceUiState
import dev.voxt.android.ui.DictionaryItemUi
import dev.voxt.android.ui.ExportDocument
import dev.voxt.android.ui.HistoryItemUi
import dev.voxt.android.ui.ModelsUiState
import dev.voxt.android.ui.OnboardingStatusChecker
import dev.voxt.android.ui.PrivacyUiState
import dev.voxt.android.ui.VoxtAction
import dev.voxt.android.ui.VoxtUiBinding
import dev.voxt.android.ui.VoxtUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

class VoxtAppUiBinding(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ime: ImePreferences,
    private val preferences: AppPreferences,
    private val settings: LlmSettingsStore,
    private val keys: ApiKeyStore,
    private val client: OpenAiCompatibleClient,
    private val history: HistoryRepository,
    private val dictionary: DictionaryRepository,
    private val orchestrator: AiWorkflowOrchestrator,
    private val models: ModelManager,
    private val changeModels: (() -> File?) -> Unit,
    private val setIdleTimeout: (Long) -> Unit,
    private val networkAvailable: () -> Boolean,
) : VoxtUiBinding {
    private val mutableState = MutableStateFlow(VoxtUiState())
    override val state = mutableState.asStateFlow()
    private val actions = Mutex()
    private val downloads = ConcurrentHashMap<String, ModelDownloadCancellation>()
    private var filter = HistoryFilter()

    init { refresh() }

    fun refresh() { dispatch(VoxtAction.Refresh) }

    fun reportError(code: String) {
        val safe = DiagnosticRedactor.errorCode(code)
        mutableState.update { it.copy(notice = safe, recentErrorCodes = (it.recentErrorCodes + safe).takeLast(30)) }
    }

    override fun dispatch(action: VoxtAction) {
        if (action is VoxtAction.CancelDownload) {
            downloads[action.id]?.cancel()
            return
        }
        if (action is VoxtAction.DownloadModel) {
            val cancellation = ModelDownloadCancellation()
            synchronized(downloads) {
                if (downloads.isNotEmpty()) return
                downloads[action.id] = cancellation
            }
            scope.launch {
                try {
                    mutableState.update { it.copy(models = it.models.copy(busyModelId = action.id), notice = null) }
                    models.downloadFromUserAction(action.id, cancellation) { progress ->
                        mutableState.update { it.copy(models = it.models.copy(progress = progress)) }
                    }
                } catch (error: Exception) { reportError(error.message.orEmpty()) }
                finally {
                    downloads.remove(action.id)
                    mutableState.update { it.copy(models = it.models.copy(busyModelId = null, progress = null)) }
                    refresh()
                }
            }
            return
        }
        scope.launch {
            actions.withLock {
                try {
                    handle(action)
                    publish()
                } catch (error: CancellationException) { throw error } catch (error: Exception) { reportError(error.message.orEmpty()) }
            }
        }
    }

    private fun handle(action: VoxtAction) {
        when (action) {
            VoxtAction.Refresh -> Unit
            is VoxtAction.SaveAiService -> {
                val config = settings.load().copy(baseUrl = action.endpoint.trim(), modelName = action.model.trim())
                if (config.baseUrl.isNotBlank()) require(java.net.URI(config.chatCompletionsUrl()).scheme == "https") { "LLM_INVALID_CONFIG" }
                require(!action.enabled || config.isConfigured) { "LLM_INVALID_CONFIG" }
                action.newApiKey?.let { keys.put(config.apiKeyId, it) }
                settings.save(config, action.enabled)
                mutableState.update { it.copy(aiService = it.aiService.copy(status = "配置已保存")) }
            }
            is VoxtAction.SetPolishEnabled -> settings.save(settings.load().copy(polishEnabled = action.enabled), settings.enabled)
            VoxtAction.ClearApiKey -> keys.remove(settings.load().apiKeyId)
            VoxtAction.TestAiService -> {
                mutableState.update { it.copy(aiService = it.aiService.copy(testing = true)) }
                try {
                    val result = client.testConnection(settings.load())
                    val message = if (result.success) "连接成功" else result.error?.kind?.name ?: "INVALID_RESPONSE"
                    result.error?.let { reportError(llmDiagnosticCode(it.kind)) }
                    mutableState.update { it.copy(aiService = it.aiService.copy(status = message)) }
                } finally { mutableState.update { it.copy(aiService = it.aiService.copy(testing = false)) } }
            }
            is VoxtAction.ActivateModel -> changeModels {
                models.activate(action.id)
                models.activeModelId(ModelKind.ASR)?.let(models::modelDirectory)
            }
            is VoxtAction.DeleteModel -> changeModels {
                models.delete(action.id)
                models.activeModelId(ModelKind.ASR)?.let(models::modelDirectory)
            }
            is VoxtAction.SearchHistory -> filter = HistoryFilter(action.keyword, action.mode, action.status, Int.MAX_VALUE)
            is VoxtAction.CopyHistory -> mutableState.update { it.copy(copyText = history.get(action.id)?.copyText) }
            VoxtAction.ConsumeCopy -> mutableState.update { it.copy(copyText = null) }
            is VoxtAction.DeleteHistory -> history.delete(action.id)
            VoxtAction.ClearHistory -> {
                history.cleanup(HistoryRetention(maxRecords = 0, audioMaxBytes = 0))
                mutableState.update { it.copy(pendingAudioRetryId = null) }
            }
            VoxtAction.ExportHistory -> export("voxt-history.md", "text/markdown", HistoryExporter.markdown(history.search(HistoryFilter(limit = Int.MAX_VALUE))))
            VoxtAction.ExportHistoryJsonLines -> export("voxt-history.jsonl", "application/x-ndjson", HistoryExporter.jsonLines(history.search(HistoryFilter(limit = Int.MAX_VALUE))))
            is VoxtAction.RetryHistory -> {
                val record = requireNotNull(history.get(action.id)) { "HISTORY_NOT_FOUND" }
                val kind = if (record.rawAsrText.isBlank() && record.selectedText.isNullOrBlank()) RetryKind.RETRANSCRIBE_AUDIO else RetryKind.RERUN_LLM
                val retry = history.buildRetryInput(action.id, kind)
                if (kind == RetryKind.RETRANSCRIBE_AUDIO) {
                    mutableState.update { it.copy(pendingAudioRetryId = action.id, notice = "已准备录音重试，请切换到 Voxt 键盘") }
                } else {
                    val config = retry.configuration(settings.load())
                    val effective = if (settings.enabled) config else config.copy(baseUrl = "", polishEnabled = false)
                    val result = orchestrator.execute(retry.input, effective, networkAvailable())
                    if (preferences.saveHistory) history.upsert(HistoryRecord.fromResult(result, config).copy(id = record.id,
                        cachedAudioPath = if (result.status == AiTurnStatus.SUCCESS) null else record.cachedAudioPath))
                    result.error?.let { reportError(llmDiagnosticCode(it.kind)) }
                    history.cleanup(preferences.retention())
                }
            }
            is VoxtAction.AddDictionaryEntry -> dictionary.upsert(entry(action.phrase, action.replacement))
            is VoxtAction.EditDictionaryEntry -> {
                val previous = requireNotNull(dictionary.get(action.id))
                val updated = entry(action.phrase, action.replacement)
                dictionary.upsert(updated.copy(id = action.id, aliases = (updated.aliases + previous.aliases.drop(1)).distinct(),
                    phoneticAliases = previous.phoneticAliases))
            }
            is VoxtAction.DeleteDictionaryEntry -> dictionary.delete(action.id)
            is VoxtAction.ImportDictionary -> dictionary.upsertAll(if (action.json) DictionaryTransfer.importJson(action.text) else DictionaryTransfer.importText(action.text))
            is VoxtAction.ExportDictionary -> if (action.json) export("voxt-dictionary.json", "application/json", DictionaryTransfer.exportJson(dictionary.list()))
                else export("voxt-dictionary.txt", "text/plain", DictionaryTransfer.exportText(dictionary.list()))
            VoxtAction.ConsumeExport -> mutableState.update { it.copy(exportDocument = null) }
            is VoxtAction.SetSaveHistory -> { preferences.saveHistory = action.enabled; history.cleanup(preferences.retention()) }
            is VoxtAction.SetSaveAudio -> { preferences.saveAudio = action.enabled; history.cleanup(preferences.retention()) }
            is VoxtAction.SetAutoInsert -> ime.autoInsert = action.enabled
            is VoxtAction.SetHoldToTalk -> ime.holdToTalk = action.enabled
            is VoxtAction.SetIdleUnloadTimeout -> { ime.idleUnloadTimeoutMillis = action.milliseconds; setIdleTimeout(ime.idleUnloadTimeoutMillis) }
            is VoxtAction.SetRetentionDays -> { preferences.retentionDays = action.days; history.cleanup(preferences.retention()) }
            VoxtAction.CleanupHistory -> history.cleanup(preferences.retention())
            VoxtAction.RequestMicrophone, VoxtAction.OpenImeSettings, VoxtAction.PickKeyboard,
            VoxtAction.ExportDiagnostics, VoxtAction.PickDictionaryImport -> Unit // Activity-owned system contracts.
            is VoxtAction.DownloadModel, is VoxtAction.CancelDownload -> Unit // Cancellable operations bypass the action queue.
        }
    }

    fun consumeAudioRetry(): String? {
        var id: String?
        do {
            val previous = mutableState.value
            id = previous.pendingAudioRetryId
            if (id == null) return null
        } while (!mutableState.compareAndSet(previous, previous.copy(pendingAudioRetryId = null)))
        return id
    }

    private fun export(name: String, mime: String, text: String) {
        mutableState.update { it.copy(exportDocument = ExportDocument(name, mime, text)) }
    }

    private fun entry(phrase: String, replacement: String): DictionaryEntry = DictionaryEntry(
        term = replacement.trim().ifBlank { phrase.trim() }, aliases = if (replacement.isBlank()) emptyList() else listOf(phrase.trim()))

    private fun publish() {
        val config = settings.load()
        val hasKey = try { !keys.get(config.apiKeyId).isNullOrBlank() }
            catch (_: Exception) { reportError("LLM_AUTH_FAILED"); false }
        val usage = models.diskUsage()
        val modelStates = models.states()
        val historyItems = history.search(filter).map(::historyItem)
        val recent = history.search(HistoryFilter(limit = 5)).map(::historyItem)
        val terms = dictionary.list().map { DictionaryItemUi(it.id, it.aliases.firstOrNull() ?: it.term,
            if (it.aliases.isEmpty()) "" else it.term) }
        val onboarding = OnboardingStatusChecker.check(context, preferences.sampleDictationCompleted)
        mutableState.update { previous -> previous.copy(
            repositoriesConnected = true, onboarding = onboarding,
            models = ModelsUiState(modelStates, previous.models.progress, previous.models.busyModelId, usage.installedBytes, usage.partialBytes),
            aiService = AiServiceUiState(settings.enabled, config.baseUrl, config.modelName, hasKey,
                previous.aiService.testing, previous.aiService.status, config.polishEnabled),
            history = historyItems, recentHistory = recent, dictionary = terms,
            privacy = PrivacyUiState(preferences.saveHistory, preferences.saveAudio, ime.autoInsert, ime.holdToTalk,
                ime.idleUnloadTimeoutMillis, preferences.retentionDays),
        ) }
    }

    private fun historyItem(record: HistoryRecord) = HistoryItemUi(record.id, record.rawAsrText, record.copyText,
        Instant.ofEpochMilli(record.timestampMillis).toString(), record.rawAsrText.isNotBlank() ||
            !record.selectedText.isNullOrBlank() || record.cachedAudioPath?.let { File(it).isFile } == true,
        record.mode.name, record.status.name)
}
