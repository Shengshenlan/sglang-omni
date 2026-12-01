package dev.voxt.android.diagnostics

/** Arbitrary messages cannot be reliably separated from dictation; only known codes survive. */
object DiagnosticRedactor {
    const val REDACTED = "[REDACTED]"
    private val errorCodes = setOf(
        "LLM_INVALID_CONFIG", "LLM_MODEL_NOT_FOUND", "LLM_CANCELLED", "SETTINGS_WRITE_FAILED",
        "AUDIO_RETRY_FAILED", "HISTORY_NOT_FOUND", "ASR_MANAGER_CLOSED",
        "MIC_PERMISSION_DENIED", "MIC_UNAVAILABLE", "IME_NOT_ENABLED", "IME_NOT_SELECTED",
        "PASSWORD_FIELD_BLOCKED", "ASR_MODEL_MISSING", "ASR_FAILED", "ASR_CANCELLED",
        "MODEL_CHECKSUM_MISMATCH", "MODEL_DOWNLOAD_CANCELLED", "MODEL_DOWNLOAD_INCOMPLETE",
        "MODEL_HTTP_ERROR", "MODEL_RANGE_INVALID", "MODEL_SIZE_INVALID", "MODEL_ENCODING_INVALID",
        "MODEL_REDIRECT_INVALID", "MODEL_REDIRECT_LIMIT", "MODEL_INSECURE_URL", "MODEL_ACTIVE",
        "MODEL_DELETE_FAILED", "MODEL_UNKNOWN", "LLM_TIMEOUT", "LLM_OFFLINE", "LLM_AUTH_FAILED",
        "LLM_RATE_LIMITED", "LLM_FAILED", "HISTORY_WRITE_FAILED", "DIAGNOSTIC_EXPORT_FAILED", "UNKNOWN_ERROR",
    )

    fun sanitize(message: String): String = if (message in errorCodes) message else REDACTED
    fun errorCode(message: String): String = if (message in errorCodes) message else "UNKNOWN_ERROR"

    fun sanitizeFields(fields: Map<String, String>): Map<String, String> = fields.entries.mapIndexed { index, field ->
        if (field.key == "error_code") "error_code" to errorCode(field.value)
        else "redacted_field_$index" to REDACTED
    }.toMap()

    fun sanitizeHeaders(headers: Map<String, String>): Map<String, String> = headers.entries.mapIndexed { index, _ ->
        "redacted_header_$index" to REDACTED
    }.toMap()
}
