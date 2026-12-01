package dev.voxt.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.runtime.LaunchedEffect
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

import dev.voxt.android.diagnostics.DiagnosticExporter
import dev.voxt.android.diagnostics.DiagnosticSnapshot

interface VoxtUiBinding {
    val state: StateFlow<VoxtUiState>
    fun dispatch(action: VoxtAction)
}

interface VoxtUiOwner {
    val voxtUiBinding: VoxtUiBinding
}

/** Application implements VoxtUiOwner to bind M1/M2 repositories; the fallback only offers setup and diagnostics. */
class VoxtMainActivity : ComponentActivity() {
    private val refreshToken = mutableIntStateOf(0)
    private var visibleState = VoxtUiState()
    private var pendingDiagnosticReport: String? = null
    private var pendingExport: ExportDocument? = null
    private val exportContent = registerForActivityResult(object : ActivityResultContracts.CreateDocument("application/octet-stream") {
        override fun createIntent(context: android.content.Context, input: String): Intent =
            super.createIntent(context, input).setType(pendingExport?.mimeType ?: "application/octet-stream")
    }) { uri ->
        val document = pendingExport
        pendingExport = null
        binding?.dispatch(VoxtAction.ConsumeExport)
        if (uri != null && document != null) lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching {
                requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(document.text.toByteArray(Charsets.UTF_8)) }
            }.isSuccess }
            Toast.makeText(this@VoxtMainActivity, if (saved) "文件已保存" else "文件保存失败", Toast.LENGTH_SHORT).show()
        }
    }
    private val importDictionary = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { runCatching {
                requireNotNull(contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                    val text = StringBuilder()
                    val buffer = CharArray(8192)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        require(text.length + count <= 1_048_576)
                        text.append(buffer, 0, count)
                    }
                    text.toString()
                }
            }.getOrNull() }
            if (text != null) binding?.dispatch(VoxtAction.ImportDictionary(text,
                text.trim().removePrefix("\uFEFF").let { it.startsWith("{") || it.startsWith("[") }))
            else Toast.makeText(this@VoxtMainActivity, "导入失败，文件不可读或超过 1 MiB", Toast.LENGTH_SHORT).show()
        }
    }
    private val binding: VoxtUiBinding? get() = (application as? VoxtUiOwner)?.voxtUiBinding
    private val requestMicrophone = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshToken.intValue++
    }
    private val exportDiagnostics = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val report = pendingDiagnosticReport
        pendingDiagnosticReport = null
        if (uri != null && report != null) lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val output = contentResolver.openOutputStream(uri, "wt") ?: error("DIAGNOSTIC_EXPORT_FAILED")
                    output.use { it.write(report.toByteArray(Charsets.UTF_8)) }
                }.isSuccess
            }
            Toast.makeText(this@VoxtMainActivity, if (saved) "诊断文件已保存" else "诊断保存失败，请重试", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingDiagnosticReport = savedInstanceState?.getString("diagnostic_report")
        pendingExport = binding?.state?.value?.exportDocument?.takeIf { it.id == savedInstanceState?.getString("export_id") }
        setContent {
            val connected = binding
            val state = if (connected != null) {
                val collected by connected.state.collectAsStateWithLifecycle()
                collected
            } else VoxtUiState()
            LaunchedEffect(state.exportDocument?.id) {
                state.exportDocument?.let { document ->
                    if (pendingExport == null) {
                        pendingExport = document
                        exportContent.launch(document.name)
                    }
                }
            }
            LaunchedEffect(state.copyText) {
                state.copyText?.let { text ->
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Voxt", text))
                    connected?.dispatch(VoxtAction.ConsumeCopy)
                }
            }
            val onboarding = rememberOnboardingState(state.onboarding.sampleDictationCompleted, refreshToken.intValue)
            visibleState = state.copy(onboarding = onboarding)
            VoxtTheme { VoxtNavShell(visibleState, ::dispatch) }
        }
        if (intent.getBooleanExtra("request_microphone", false)) requestMicrophoneAccess()
    }

    override fun onResume() {
        super.onResume()
        binding?.dispatch(VoxtAction.Refresh)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshToken.intValue++
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingExport?.let { outState.putString("export_id", it.id) }
        pendingDiagnosticReport?.let { outState.putString("diagnostic_report", it) }
        super.onSaveInstanceState(outState)
    }

    private fun requestMicrophoneAccess() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            refreshToken.intValue++
            return
        }
        val preferences = getSharedPreferences("voxt-onboarding", MODE_PRIVATE)
        if (preferences.getBoolean("microphone-requested", false) && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } else {
            preferences.edit().putBoolean("microphone-requested", true).apply()
            requestMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun dispatch(action: VoxtAction) {
        when (action) {
            VoxtAction.PickDictionaryImport -> importDictionary.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
            VoxtAction.RequestMicrophone -> requestMicrophoneAccess()
            VoxtAction.OpenImeSettings -> startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            VoxtAction.PickKeyboard -> getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            VoxtAction.ExportDiagnostics -> {
                @Suppress("DEPRECATION")
                val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
                pendingDiagnosticReport = DiagnosticExporter.buildReport(
                    DiagnosticSnapshot(
                        androidApiLevel = Build.VERSION.SDK_INT, androidVersion = Build.VERSION.RELEASE,
                        abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(), appVersion = version,
                        activeModelIds = visibleState.models.models.filter { it.active }.map { it.spec.id },
                        imeEnabled = visibleState.onboarding.imeEnabled, imeSelected = visibleState.onboarding.imeSelected,
                        microphoneGranted = visibleState.onboarding.microphoneGranted,
                        recentErrorCodes = visibleState.recentErrorCodes,
                    ),
                )
                exportDiagnostics.launch("voxt-diagnostics.json")
            }
            else -> binding?.dispatch(action)
        }
    }
}
