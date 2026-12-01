package dev.voxt.android.core

enum class SessionMode { TRANSCRIBE, TRANSLATE, REWRITE }

enum class SessionState { Idle, Recording, Recognizing, Composing, Ready, Delivered, Cancelled, Failed }

enum class SessionErrorCode {
    MICROPHONE_PERMISSION_DENIED,
    MICROPHONE_UNAVAILABLE,
    PASSWORD_FIELD,
    MODEL_UNAVAILABLE,
    ASR_FAILED,
    NO_SPEECH,
    LLM_UNAVAILABLE,
    LLM_FAILED,
    TIMEOUT,
    DELIVERY_FAILED,
    STORAGE_FAILED,
}

data class SessionRequest @JvmOverloads constructor(
    val mode: SessionMode = SessionMode.TRANSCRIBE,
    val useLlm: Boolean = false,
    val targetLanguage: String = "",
    val selectedText: String = "",
    val customPrompt: String = "",
    val protectedField: Boolean = false,
) {
    override fun toString(): String = "SessionRequest(mode=$mode, useLlm=$useLlm, protectedField=$protectedField)"
}

data class SessionSnapshot(
    val sessionId: Long = 0,
    val state: SessionState = SessionState.Idle,
    val request: SessionRequest = SessionRequest(),
    val audioRef: String? = null,
    val partialText: String = "",
    val rawText: String = "",
    val resultText: String = "",
    val errorCode: SessionErrorCode? = null,
) {
    override fun toString(): String = "SessionSnapshot(sessionId=$sessionId, state=$state, errorCode=$errorCode)"
}

sealed class SessionEvent {
    abstract val sessionId: Long

    data class Start(val request: SessionRequest) : SessionEvent() {
        override val sessionId: Long = 0
    }

    data class StopRecording @JvmOverloads constructor(
        override val sessionId: Long,
        val audioRef: String? = null,
    ) : SessionEvent()

    data class Partial(override val sessionId: Long, val text: String) : SessionEvent()
    data class AttachAudio(override val sessionId: Long, val audioRef: String) : SessionEvent()
    data class Recognized(override val sessionId: Long, val text: String) : SessionEvent()
    data class Composed(override val sessionId: Long, val text: String) : SessionEvent()
    data class Deliver(override val sessionId: Long) : SessionEvent()
    data class Cancel(override val sessionId: Long) : SessionEvent()
    data class Fail(override val sessionId: Long, val code: SessionErrorCode) : SessionEvent()
    data class Retry @JvmOverloads constructor(
        override val sessionId: Long,
        val protectedField: Boolean = false,
    ) : SessionEvent()

    data class UseRaw(override val sessionId: Long) : SessionEvent()
    data class Reset(override val sessionId: Long) : SessionEvent()

    final override fun toString(): String = "SessionEvent(sessionId=$sessionId)"
}

data class SessionTransition(
    val accepted: Boolean,
    val previous: SessionSnapshot,
    val current: SessionSnapshot,
)
