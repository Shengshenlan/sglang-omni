package dev.voxt.android.ime

/** Owns one recoverable turn; all asynchronous results must carry its generation. */
class ImeSessionController {
    enum class State { Idle, Recording, Recognizing, Ready, Delivered, Cancelled, Failed }
    enum class Failure { NONE, ASR, NO_SPEECH, INSERT, AUDIO_FOCUS }
    enum class CancelReason { USER, FIELD_CHANGED, KEYBOARD_HIDDEN, AUDIO_FOCUS, MEMORY_PRESSURE, DESTROYED }

    data class Snapshot(
        val sessionId: Long,
        val state: State,
        val transcript: String,
        val failure: Failure,
        val sampleCount: Long,
    ) {
        val isActive: Boolean get() = state == State.Recording || state == State.Recognizing
        val hasRecovery: Boolean get() = transcript.isNotEmpty() || sampleCount > 0
    }

    private var sessionId = 0L
    private var state = State.Idle
    private var transcript = ""
    private var retryOriginalTranscript = ""
    private var failure = Failure.NONE
    private val pcmChunks = ArrayList<ShortArray>()
    private var sampleCount = 0L

    @Synchronized
    fun snapshot(): Snapshot = Snapshot(sessionId, state, transcript, failure, sampleCount)

    @Synchronized
    fun startRecording(): Long {
        check(!snapshot().isActive) { "A turn is already active" }
        check(!snapshot().hasRecovery) { "Insert or explicitly clear the previous turn first" }
        sessionId++
        state = State.Recording
        failure = Failure.NONE
        return sessionId
    }

    @Synchronized
    fun appendAudio(callbackSessionId: Long, samples: ShortArray): Boolean {
        if (callbackSessionId != sessionId || !snapshot().isActive) return false
        pcmChunks.add(samples.copyOf())
        sampleCount += samples.size
        return true
    }

    @Synchronized
    fun partial(callbackSessionId: Long, text: String): Boolean {
        if (callbackSessionId != sessionId || !snapshot().isActive) return false
        // An empty decoder update must not erase a recoverable preview during retry.
        if (text.isNotBlank()) transcript = text.trim()
        return true
    }

    @Synchronized
    fun stopRecording(callbackSessionId: Long): Boolean {
        if (callbackSessionId != sessionId || state != State.Recording) return false
        state = State.Recognizing
        return true
    }

    @Synchronized
    fun complete(callbackSessionId: Long, text: String): Boolean {
        if (callbackSessionId != sessionId || !snapshot().isActive) return false
        if (text.isBlank()) {
            restoreRetryPreview()
            state = State.Failed
            failure = Failure.NO_SPEECH
        } else {
            transcript = text.trim()
            retryOriginalTranscript = ""
            state = State.Ready
            failure = Failure.NONE
        }
        return true
    }

    @Synchronized
    fun fail(callbackSessionId: Long, reason: Failure): Boolean {
        if (callbackSessionId != sessionId || !snapshot().isActive) return false
        restoreRetryPreview()
        state = State.Failed
        failure = reason
        return true
    }

    /** Invalidates queued results before the caller synchronously stops the microphone. */
    @Synchronized
    fun cancel(reason: CancelReason): Long {
        val cancelledSessionId = sessionId
        sessionId++
        if (snapshot().isActive || state == State.Ready) {
            restoreRetryPreview()
            state = State.Cancelled
            failure = if (reason == CancelReason.AUDIO_FOCUS) Failure.AUDIO_FOCUS else Failure.NONE
        }
        return cancelledSessionId
    }

    @Synchronized
    fun retry(): Long {
        check(!snapshot().isActive && pcmChunks.isNotEmpty()) { "No recording to retry" }
        sessionId++
        retryOriginalTranscript = transcript
        state = State.Recognizing
        failure = Failure.NONE
        return sessionId
    }

    @Synchronized
    fun recoverText(callbackSessionId: Long, text: String) {
        if (callbackSessionId == sessionId && !snapshot().isActive && text.isNotBlank()) transcript = text
    }

    @Synchronized
    fun loadAudioForRetry(chunks: List<ShortArray>) {
        check(!snapshot().isActive && !snapshot().hasRecovery)
        pcmChunks.addAll(chunks.map { it.copyOf() })
        sampleCount = chunks.sumOf { it.size.toLong() }
        state = State.Failed
        failure = Failure.ASR
    }

    @Synchronized
    fun audioForRetry(): List<ShortArray> = pcmChunks.map { it.copyOf() }

    @Synchronized
    fun delivered(callbackSessionId: Long, accepted: Boolean): Boolean {
        if (callbackSessionId != sessionId || snapshot().isActive || transcript.isBlank()) return false
        if (accepted) {
            transcript = ""
            retryOriginalTranscript = ""
            pcmChunks.clear()
            sampleCount = 0
            state = State.Delivered
            failure = Failure.NONE
        } else {
            state = State.Failed
            failure = Failure.INSERT
        }
        return true
    }

    @Synchronized
    fun clear() {
        sessionId++
        pcmChunks.clear()
        sampleCount = 0
        transcript = ""
        retryOriginalTranscript = ""
        failure = Failure.NONE
        state = State.Idle
    }

    private fun restoreRetryPreview() {
        if (retryOriginalTranscript.isNotEmpty()) transcript = retryOriginalTranscript
        retryOriginalTranscript = ""
    }
}
