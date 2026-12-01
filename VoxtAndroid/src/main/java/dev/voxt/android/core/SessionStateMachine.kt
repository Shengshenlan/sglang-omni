package dev.voxt.android.core

/** Side effects belong to the caller and must only follow accepted transitions. */
class SessionStateMachine @JvmOverloads constructor(initialSessionId: Long = 0) {
    init {
        require(initialSessionId >= 0)
    }

    private var lastSessionId: Long = initialSessionId
    private var current: SessionSnapshot = SessionSnapshot(sessionId = initialSessionId)

    @Synchronized
    fun snapshot(): SessionSnapshot = current

    @Synchronized
    fun dispatch(event: SessionEvent): SessionTransition {
        val previous = current
        if (event is SessionEvent.Start) {
            current = if (event.request.protectedField) {
                SessionSnapshot(
                    sessionId = nextSessionId(),
                    state = SessionState.Failed,
                    request = SessionRequest(mode = event.request.mode, protectedField = true),
                    errorCode = SessionErrorCode.PASSWORD_FIELD,
                )
            } else {
                SessionSnapshot(nextSessionId(), SessionState.Recording, event.request)
            }
            return SessionTransition(true, previous, current)
        }
        if (event.sessionId != current.sessionId || current.sessionId == 0L) {
            return SessionTransition(false, previous, current)
        }

        val next = when (event) {
            is SessionEvent.StopRecording -> if (current.state == SessionState.Recording) {
                current.copy(
                    state = SessionState.Recognizing,
                    audioRef = event.audioRef?.takeIf { it.isNotBlank() } ?: current.audioRef,
                )
            } else null
            is SessionEvent.Partial -> if (current.state == SessionState.Recording) {
                current.copy(partialText = event.text)
            } else null
            is SessionEvent.AttachAudio -> if (
                current.state == SessionState.Recording && event.audioRef.isNotBlank()
            ) {
                current.copy(audioRef = event.audioRef)
            } else null
            is SessionEvent.Recognized -> if (current.state == SessionState.Recognizing) {
                when {
                    event.text.isBlank() -> current.copy(state = SessionState.Failed, errorCode = SessionErrorCode.NO_SPEECH)
                    current.request.useLlm -> current.copy(state = SessionState.Composing, rawText = event.text)
                    else -> current.copy(
                        state = SessionState.Ready,
                        rawText = event.text,
                        resultText = event.text,
                        errorCode = if (current.request.mode == SessionMode.TRANSCRIBE) null else SessionErrorCode.LLM_UNAVAILABLE,
                    )
                }
            } else null
            is SessionEvent.Composed -> if (current.state == SessionState.Composing) {
                if (event.text.isBlank()) {
                    current.copy(state = SessionState.Failed, errorCode = SessionErrorCode.LLM_FAILED)
                } else {
                    current.copy(state = SessionState.Ready, resultText = event.text)
                }
            } else null
            is SessionEvent.Deliver -> if (current.state == SessionState.Ready) {
                current.copy(state = SessionState.Delivered)
            } else null
            is SessionEvent.Cancel -> if (isActive()) {
                current.copy(state = SessionState.Cancelled)
            } else null
            is SessionEvent.Fail -> if (isActive()) {
                current.copy(state = SessionState.Failed, errorCode = event.code)
            } else null
            is SessionEvent.Retry -> retry(event)
            is SessionEvent.UseRaw -> if (
                current.state == SessionState.Failed && current.rawText.isNotBlank() &&
                current.errorCode != SessionErrorCode.PASSWORD_FIELD
            ) {
                current.copy(state = SessionState.Ready, resultText = current.rawText)
            } else null
            is SessionEvent.Reset -> if (!isActive() && current.state != SessionState.Idle) {
                SessionSnapshot(sessionId = current.sessionId)
            } else null
            is SessionEvent.Start -> error("Start was handled before callback dispatch")
        }
        if (next != null) current = next
        return SessionTransition(next != null, previous, current)
    }

    private fun retry(event: SessionEvent.Retry): SessionSnapshot? {
        if (current.state != SessionState.Failed && current.state != SessionState.Cancelled) return null
        if (event.protectedField || current.request.protectedField || current.errorCode == SessionErrorCode.PASSWORD_FIELD) return null
        val state = when {
            current.resultText.isNotBlank() -> SessionState.Ready
            current.rawText.isNotBlank() -> if (current.request.useLlm) SessionState.Composing else SessionState.Ready
            current.audioRef != null -> SessionState.Recognizing
            else -> return null
        }
        return current.copy(sessionId = nextSessionId(), state = state, errorCode = null)
    }

    private fun isActive(): Boolean = when (current.state) {
        SessionState.Recording, SessionState.Recognizing, SessionState.Composing, SessionState.Ready -> true
        else -> false
    }

    private fun nextSessionId(): Long {
        check(lastSessionId < Long.MAX_VALUE) { "Session identifiers exhausted" }
        lastSessionId += 1
        return lastSessionId
    }
}
