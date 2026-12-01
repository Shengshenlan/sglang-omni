package dev.voxt.android.diagnostics

import java.io.OutputStream

import dev.voxt.android.models.ModelCatalog

data class DiagnosticSnapshot(
    val androidApiLevel: Int,
    val androidVersion: String,
    val abi: String,
    val appVersion: String,
    val activeModelIds: List<String>,
    val imeEnabled: Boolean,
    val imeSelected: Boolean,
    val microphoneGranted: Boolean,
    val recentErrorCodes: List<String> = emptyList(),
)

/** Only bounded, typed metadata is exported; no exception messages, URLs, headers, or history. */
object DiagnosticExporter {
    fun buildReport(snapshot: DiagnosticSnapshot): String {
        val models = snapshot.activeModelIds.distinct().mapNotNull { ModelCatalog.find(it) }.map { model ->
            """{"id":${quote(model.id)},"kind":${quote(model.kind.name)},"quantization":${quote(model.quantization)},"sizeBytes":${model.sizeBytes},"sha256":${quote(model.sha256)}}"""
        }
        val codes = snapshot.recentErrorCodes.takeLast(30).map { quote(DiagnosticRedactor.errorCode(it)) }
        val abi = snapshot.abi.takeIf { it in setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64") } ?: "unknown"
        val versionPattern = Regex("[0-9]{1,4}(\\.[0-9]{1,4}){0,3}")
        val androidVersion = snapshot.androidVersion.takeIf { versionPattern.matches(it) } ?: "unknown"
        val appVersion = snapshot.appVersion.takeIf { versionPattern.matches(it) } ?: "unknown"
        return """{
  "schemaVersion": 1,
  "androidApiLevel": ${snapshot.androidApiLevel.coerceIn(1, 999)},
  "androidVersion": ${quote(androidVersion)},
  "abi": ${quote(abi)},
  "appVersion": ${quote(appVersion)},
  "activeModels": [${models.joinToString(",")}],
  "imeEnabled": ${snapshot.imeEnabled},
  "imeSelected": ${snapshot.imeSelected},
  "microphoneGranted": ${snapshot.microphoneGranted},
  "recentErrorCodes": [${codes.joinToString(",")}],
  "includesUserContent": false
}
"""
    }

    fun export(snapshot: DiagnosticSnapshot, output: OutputStream) {
        output.write(buildReport(snapshot).toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun quote(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
