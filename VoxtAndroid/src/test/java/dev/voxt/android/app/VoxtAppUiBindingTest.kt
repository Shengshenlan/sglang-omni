package dev.voxt.android.app

import android.app.Application
import dev.voxt.android.dictionary.InMemoryDictionaryRepository
import dev.voxt.android.history.HistoryRecord
import dev.voxt.android.history.InMemoryHistoryRepository
import dev.voxt.android.ime.ImePreferences
import dev.voxt.android.llm.AiMode
import dev.voxt.android.llm.AiTurnStatus
import dev.voxt.android.llm.AiWorkflowOrchestrator
import dev.voxt.android.llm.HttpResponse
import dev.voxt.android.llm.HttpTransport
import dev.voxt.android.llm.InMemoryApiKeyStore
import dev.voxt.android.llm.OpenAiCompatibleClient
import dev.voxt.android.models.ModelChecksumVerifier
import dev.voxt.android.models.ModelFile
import dev.voxt.android.models.ModelKind
import dev.voxt.android.models.ModelManager
import dev.voxt.android.models.ModelSpec
import dev.voxt.android.ui.VoxtAction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VoxtAppUiBindingTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun actionsRoundTripThroughStoresAndPublishedState() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val ime = ImePreferences(context)
        val preferences = AppPreferences(context)
        val settings = LlmSettingsStore(context)
        val keys = InMemoryApiKeyStore()
        val history = InMemoryHistoryRepository()
        val dictionary = InMemoryDictionaryRepository()
        var authorization: String? = null
        val client = OpenAiCompatibleClient(keys, HttpTransport { request, _ ->
            authorization = request.headers["Authorization"]
            HttpResponse(200, """{"choices":[{"message":{"content":"OK"},"finish_reason":"stop"}]}""")
        })
        val root = temporary.newFolder()
        fun spec(id: String) = ModelSpec(id, id, listOf("zh"), ModelKind.ASR, "INT8",
            listOf(ModelFile("model.int8.onnx", 3, ModelChecksumVerifier.sha256(ByteArrayInputStream("abc".toByteArray())),
                "https://models.example/model")), bundled = true, recommendation = "test", licenseUrl = "https://models.example/license")
        val models = ModelManager(root, listOf(spec("one"), spec("two")))
        models.importBundled("one") { ByteArrayInputStream("abc".toByteArray()) }
        models.importBundled("two") { ByteArrayInputStream("abc".toByteArray()) }
        var loadedDirectory: File? = null
        var idleTimeoutMillis = 0L
        val binding = VoxtAppUiBinding(context, this, ime, preferences, settings, keys, client, history, dictionary,
            AiWorkflowOrchestrator(client, dictionary), models, { operation -> loadedDirectory = operation() },
            { idleTimeoutMillis = it }, { true })
        advanceUntilIdle()
        binding.dispatch(VoxtAction.SaveAiService("https://llm.example/v1", "test-model", "test-secret", true))
        binding.dispatch(VoxtAction.TestAiService)
        advanceUntilIdle()
        assertEquals("test-model", LlmSettingsStore(context).load().modelName)
        assertTrue(binding.state.value.aiService.hasApiKey)
        assertEquals("Bearer test-secret", authorization)
        assertEquals("连接成功", binding.state.value.aiService.status)
        assertFalse(binding.state.value.aiService.testing)
        binding.dispatch(VoxtAction.AddDictionaryEntry("voice", "Voxt"))
        binding.dispatch(VoxtAction.ImportDictionary("{\"entries\":[{\"term\":\"Kotlin\"}]}", true))
        binding.dispatch(VoxtAction.ImportDictionary("Android\n", false))
        advanceUntilIdle()
        assertEquals(setOf("Voxt", "Kotlin", "Android"), dictionary.list().map { it.term }.toSet())
        val entry = dictionary.list().first { it.term == "Voxt" }
        binding.dispatch(VoxtAction.EditDictionaryEntry(entry.id, "vox", "Voxt Android"))
        binding.dispatch(VoxtAction.ExportDictionary(false))
        advanceUntilIdle()
        assertTrue(binding.state.value.exportDocument!!.text.contains("Voxt Android"))
        binding.dispatch(VoxtAction.ConsumeExport)
        binding.dispatch(VoxtAction.ExportDictionary(true))
        advanceUntilIdle()
        assertTrue(binding.state.value.exportDocument!!.text.contains("replacementTerms"))
        binding.dispatch(VoxtAction.DeleteDictionaryEntry(entry.id))
        history.upsert(HistoryRecord(AiMode.REWRITE, "find me", "found", id = "find", status = AiTurnStatus.SUCCESS))
        history.upsert(HistoryRecord(AiMode.TRANSLATE, "other", id = "other", status = AiTurnStatus.FAILED))
        binding.dispatch(VoxtAction.SearchHistory("find", AiMode.REWRITE, AiTurnStatus.SUCCESS))
        binding.dispatch(VoxtAction.CopyHistory("find"))
        advanceUntilIdle()
        assertEquals(listOf("find"), binding.state.value.history.map { it.id })
        assertEquals(2, binding.state.value.recentHistory.size)
        assertEquals("found", binding.state.value.copyText)
        binding.dispatch(VoxtAction.ExportHistory)
        advanceUntilIdle()
        assertTrue(binding.state.value.exportDocument!!.text.contains("find me"))
        assertTrue(binding.state.value.exportDocument!!.text.contains("other"))
        binding.dispatch(VoxtAction.ExportHistoryJsonLines)
        advanceUntilIdle()
        assertEquals(2, binding.state.value.exportDocument!!.text.lineSequence().count { it.isNotBlank() })
        binding.dispatch(VoxtAction.RetryHistory("find"))
        advanceUntilIdle()
        assertEquals("OK", history.get("find")!!.llmOutput)
        binding.dispatch(VoxtAction.DeleteHistory("find"))
        binding.dispatch(VoxtAction.ActivateModel("one"))
        advanceUntilIdle()
        assertEquals(models.modelDirectory("one"), loadedDirectory)
        binding.dispatch(VoxtAction.DeleteModel("one"))
        advanceUntilIdle()
        assertEquals("MODEL_ACTIVE", binding.state.value.notice)
        assertTrue(models.modelDirectory("one")!!.exists())
        binding.dispatch(VoxtAction.ActivateModel("two"))
        binding.dispatch(VoxtAction.DeleteModel("one"))
        binding.dispatch(VoxtAction.SetAutoInsert(true))
        binding.dispatch(VoxtAction.SetHoldToTalk(true))
        binding.dispatch(VoxtAction.SetIdleUnloadTimeout(300_000))
        advanceUntilIdle()
        assertNull(models.modelDirectory("one"))
        assertEquals(models.modelDirectory("two"), loadedDirectory)
        assertTrue(ime.autoInsert && ime.holdToTalk)
        assertEquals(300_000L, idleTimeoutMillis)
        assertEquals(300_000L, binding.state.value.privacy.idleUnloadTimeoutMillis)
        assertTrue(binding.state.value.history.isEmpty())
        binding.dispatch(VoxtAction.ClearApiKey)
        ImeAiPipeline(AiWorkflowOrchestrator(client), history, preferences, temporary.newFolder(), binding::refresh, binding::reportError)
            .execute(dev.voxt.android.llm.AiInput(AiMode.TRANSCRIBE_POLISH, "real dictation"), settings.load(), false, false)
        advanceUntilIdle()
        assertNull(keys.get("default"))
        assertTrue(binding.state.value.onboarding.sampleDictationCompleted)
        assertFalse(binding.state.value.toString().contains("test-secret"))
    }

    @Test fun modelDownloadPublishesVerifiedStateAndCancellationNeverActivatesIt() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val keys = InMemoryApiKeyStore()
        val client = OpenAiCompatibleClient(keys, HttpTransport { _, _ -> error("unexpected AI request") })
        val checksum = ModelChecksumVerifier.sha256(ByteArrayInputStream("abc".toByteArray()))
        fun specification(id: String) = ModelSpec(id, id, listOf("zh"), ModelKind.ASR, "INT8",
            listOf(ModelFile("model.int8.onnx", 3, checksum, "https://models.example/model")),
            recommendation = "test", licenseUrl = "https://models.example/license")
        var requests = 0
        val models = ModelManager(temporary.newFolder(), listOf(specification("download"), specification("cancel"))) {
            requests++
            object : java.net.HttpURLConnection(java.net.URL("https://models.example/model")) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getResponseCode() = 200
                override fun getHeaderField(name: String?): String? = null
                override fun getInputStream() = ByteArrayInputStream("abc".toByteArray())
            }
        }
        val binding = VoxtAppUiBinding(context, this, ImePreferences(context), AppPreferences(context), LlmSettingsStore(context),
            keys, client, InMemoryHistoryRepository(), InMemoryDictionaryRepository(), AiWorkflowOrchestrator(client),
            models, { it() }, {}, { false })
        advanceUntilIdle()
        binding.dispatch(VoxtAction.DownloadModel("download"))
        advanceUntilIdle()
        assertTrue(binding.state.value.models.models.first { it.spec.id == "download" }.installed)
        assertNull(models.activeModelId(ModelKind.ASR))
        assertNull(binding.state.value.models.busyModelId)
        assertEquals(1, requests)
        binding.dispatch(VoxtAction.DownloadModel("cancel"))
        binding.dispatch(VoxtAction.CancelDownload("cancel"))
        advanceUntilIdle()
        assertEquals("MODEL_DOWNLOAD_CANCELLED", binding.state.value.notice)
        assertEquals(1, requests)
        assertNull(models.modelDirectory("cancel"))
        assertNull(binding.state.value.models.busyModelId)
    }

    @Test fun cachedAudioRetryIsPreparedAndRetentionIsApplied() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val history = InMemoryHistoryRepository()
        val dictionary = InMemoryDictionaryRepository()
        val keys = InMemoryApiKeyStore()
        val client = OpenAiCompatibleClient(keys, HttpTransport { _, _ -> error("unexpected network") })
        val binding = VoxtAppUiBinding(context, this, ImePreferences(context), AppPreferences(context),
            LlmSettingsStore(context), keys, client, history, dictionary, AiWorkflowOrchestrator(client),
            ModelManager(temporary.newFolder(), emptyList()), { it() }, {}, { false })
        val audio = temporary.newFile("retry.pcm").apply { writeBytes(byteArrayOf(0, 1)) }
        history.upsert(HistoryRecord(AiMode.TRANSCRIBE_POLISH, "", status = AiTurnStatus.FAILED,
            cachedAudioPath = audio.absolutePath, id = "audio"))
        binding.dispatch(VoxtAction.RetryHistory("audio"))
        advanceUntilIdle()
        assertEquals("audio", binding.consumeAudioRetry())
        assertNull(binding.consumeAudioRetry())
        binding.dispatch(VoxtAction.SetSaveAudio(false))
        binding.dispatch(VoxtAction.ClearHistory)
        advanceUntilIdle()
        assertTrue(history.search().isEmpty())
        assertTrue(binding.state.value.recentHistory.isEmpty())
    }
}
