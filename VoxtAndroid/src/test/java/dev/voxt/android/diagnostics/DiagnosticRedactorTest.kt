package dev.voxt.android.diagnostics

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticRedactorTest {
    @Test fun dropsUnstructuredTextIncludingMultilineAndUnlabelledContent() {
        val secrets = listOf("我明天去医院", "LLM reply: this is a private response", "Bearer token-value", "sk-project-123456", "Authorization: Basic c2VjcmV0", "transcript=hello\ncontinued private text", "{\"content\":\"private reply\"}")
        secrets.forEach { assertEquals(DiagnosticRedactor.REDACTED, DiagnosticRedactor.sanitize(it)) }
        assertEquals("LLM_TIMEOUT", DiagnosticRedactor.sanitize("LLM_TIMEOUT"))
        assertEquals("UNKNOWN_ERROR", DiagnosticRedactor.errorCode("LLM_TIMEOUT: private transcript"))
    }

    @Test fun dropsSensitiveFieldsAndHeadersEvenWhenKeysContainContent() {
        val fields = DiagnosticRedactor.sanitizeFields(mapOf("transcript" to "spoken secret", "reply" to "generated secret", "sk-key-in-field-name" to "secret", "error_code" to "LLM_OFFLINE"))
        val headers = DiagnosticRedactor.sanitizeHeaders(mapOf("Authorization" to "Bearer secret", "X-Api-Key" to "sk-secret", "Cookie" to "session=private"))
        listOf("spoken secret", "generated secret", "sk-key", "Bearer", "sk-secret", "session=private").forEach {
            assertFalse(fields.toString().contains(it))
            assertFalse(headers.toString().contains(it))
        }
        assertEquals("LLM_OFFLINE", fields["error_code"])
    }

    @Test fun exportedDiagnosticNeverIncludesUserContentFromAnyFreeTextField() {
        val snapshot = DiagnosticSnapshot(
            androidApiLevel = 35, androidVersion = "spoken secret", abi = "Bearer key",
            appVersion = "sk-private", activeModelIds = listOf("private transcript", "asr.zipformer-small-zh-int8-20250401"),
            imeEnabled = true, imeSelected = false, microphoneGranted = true,
            recentErrorCodes = listOf("LLM reply: confidential", "transcript=private", "Authorization: Bearer key", "sk-private", "LLM_TIMEOUT"),
        )
        val output = ByteArrayOutputStream()
        DiagnosticExporter.export(snapshot, output)
        val report = output.toString("UTF-8")
        listOf("spoken secret", "Bearer", "sk-private", "private transcript", "confidential", "transcript=private", "Authorization").forEach { assertFalse(report.contains(it)) }
        assertTrue(report.contains("LLM_TIMEOUT"))
        assertTrue(report.contains("asr.zipformer-small-zh-int8-20250401"))
        assertTrue(report.contains("\"includesUserContent\": false"))
        assertTrue(report.contains("\"imeEnabled\": true"))
    }
}
