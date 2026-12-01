package dev.voxt.android.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.voxt.android.asr.RecognizerManager
import dev.voxt.android.dictionary.SqliteDictionaryRepository
import dev.voxt.android.history.SqliteHistoryRepository
import dev.voxt.android.ime.ImePreferences
import dev.voxt.android.llm.AiWorkflowOrchestrator
import dev.voxt.android.llm.AndroidKeystoreApiKeyStore
import dev.voxt.android.llm.OpenAiCompatibleClient
import dev.voxt.android.models.ModelCatalog
import dev.voxt.android.models.ModelKind
import dev.voxt.android.models.ModelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class VoxtAppContainer(context: Context) {
    companion object {
        @Volatile private var isolatedContainer: VoxtAppContainer? = null
        @JvmStatic fun from(context: Context): VoxtAppContainer {
            val application = context.applicationContext
            if (application is dev.voxt.android.VoxtApplication) return application.container
            return isolatedContainer ?: synchronized(this) {
                isolatedContainer ?: VoxtAppContainer(application).also { isolatedContainer = it }
            }
        }
    }
    private val application = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val imePreferences = ImePreferences(application)
    val preferences = AppPreferences(application)
    val llmSettings = LlmSettingsStore(application)
    val apiKeys = AndroidKeystoreApiKeyStore(application)
    val llmClient = OpenAiCompatibleClient(apiKeys)
    val history = SqliteHistoryRepository(application)
    val dictionary = SqliteDictionaryRepository(application)
    val orchestrator = AiWorkflowOrchestrator(llmClient, dictionary)
    val modelManager = ModelManager(File(application.filesDir, "voxt_models"))
    val recognizers = RecognizerManager(application.assets, imePreferences.idleUnloadTimeoutMillis) {
        modelManager.activeModelId(ModelKind.PUNCTUATION)?.let(modelManager::modelDirectory)
    }
    val uiBinding = VoxtAppUiBinding(application, scope, imePreferences, preferences, llmSettings, apiKeys,
        llmClient, history, dictionary, orchestrator, modelManager,
        changeModels = { change -> recognizers.changeModels(change) },
        setIdleTimeout = recognizers::setIdleUnloadTimeoutMillis,
        networkAvailable = ::networkAvailable)
    val pipeline = ImeAiPipeline(orchestrator, history, preferences, File(application.cacheDir, "voxt_audio"),
        uiBinding::refresh, uiBinding::reportError)

    init {
        scope.launch {
            try {
                // Verify the bundled files once before publishing an installed model to the UI.
                val bundled = ModelCatalog.models.first { it.bundled }
                modelManager.importBundled(bundled.id) { application.assets.open("model/$it") }
                recognizers.changeModels {
                    if (modelManager.activeModelId(ModelKind.ASR) == null) modelManager.activate(bundled.id)
                    modelManager.activeModelId(ModelKind.ASR)?.let(modelManager::modelDirectory)
                }
                history.cleanup(preferences.retention())
            } catch (_: Exception) { uiBinding.reportError("ASR_MODEL_MISSING") }
            uiBinding.refresh()
        }
    }

    fun networkAvailable(): Boolean {
        val manager = application.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }
}
