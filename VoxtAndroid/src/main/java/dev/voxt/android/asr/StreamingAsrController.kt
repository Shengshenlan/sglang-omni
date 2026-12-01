package dev.voxt.android.asr

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Captures PCM independently of native decoding so cancellation never queues behind inference. */
class StreamingAsrController @JvmOverloads constructor(
    private val recognizers: RecognizerManager,
    private val listener: Listener,
    private val punctuation: PunctuationRestorer = RulePunctuationRestorer(),
    private val ownsRecognizers: Boolean = true,
) : AutoCloseable {
    interface Listener {
        fun onAudio(sessionId: Long, samples: ShortArray)
        fun onLevel(sessionId: Long, amplitude: Float, elapsedMillis: Long)
        fun onPartial(sessionId: Long, text: String)
        fun onFinal(sessionId: Long, text: String)
        fun onError(sessionId: Long)
        fun onInterrupted(sessionId: Long)
    }

    private class Turn(val sessionId: Long) {
        val cancelled = AtomicBoolean(false)
        val inputFinished = AtomicBoolean(false)
        val failed = AtomicBoolean(false)
        val pending = LinkedBlockingQueue<ShortArray>()
        val microphoneLock = Any()
        var microphone: AudioRecord? = null
        var recordingCallback: AudioManager.AudioRecordingCallback? = null
        var capturedSamples = 0L
        var lastLevelMillis = 0L
    }

    private val capture = Executors.newSingleThreadExecutor { task -> Thread(task, "Voxt-microphone") }
    @Volatile private var active: Turn? = null
    private var closed = false

    @Synchronized
    fun start(sessionId: Long) {
        check(!closed) { "Streaming controller is closed" }
        cancelActive()
        val turn = Turn(sessionId)
        active = turn
        capture.execute { capture(turn) }
        decode(turn)
    }

    @Synchronized
    fun retry(sessionId: Long, pcmChunks: List<ShortArray>) {
        check(!closed) { "Streaming controller is closed" }
        cancelActive()
        val turn = Turn(sessionId)
        turn.pending.addAll(pcmChunks)
        turn.inputFinished.set(true)
        active = turn
        decode(turn)
    }

    @Synchronized
    fun stop(sessionId: Long) {
        active?.takeIf { it.sessionId == sessionId }?.let { turn -> stopCapture(turn, drainTail = true) }
    }

    @Synchronized
    fun cancel(sessionId: Long) {
        if (active?.sessionId == sessionId) cancelActive()
    }

    private fun cancelActive() {
        active?.let { turn ->
            turn.cancelled.set(true)
            stopCapture(turn, drainTail = false)
            turn.pending.clear()
        }
        active = null
    }

    @SuppressLint("MissingPermission")
    private fun capture(turn: Turn) {
        try {
            val minimumBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            check(minimumBytes > 0) { "Unsupported microphone format" }
            if (turn.cancelled.get() || turn.inputFinished.get()) return
            val microphone = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minimumBytes, CHUNK_SAMPLES * 2 * 8),
            )
            synchronized(turn.microphoneLock) {
                if (turn.cancelled.get() || turn.inputFinished.get()) {
                    microphone.release()
                    return
                }
                turn.microphone = microphone
                check(microphone.state == AudioRecord.STATE_INITIALIZED) { "Microphone initialization failed" }
                if (Build.VERSION.SDK_INT >= 29) {
                    val callback = object : AudioManager.AudioRecordingCallback() {
                        override fun onRecordingConfigChanged(configurations: MutableList<AudioRecordingConfiguration>) {
                            if (configurations.any { it.isClientSilenced } && turn.cancelled.compareAndSet(false, true)) {
                                stopCapture(turn, drainTail = false)
                                turn.pending.clear()
                                listener.onInterrupted(turn.sessionId)
                            }
                        }
                    }
                    microphone.registerAudioRecordingCallback({ task -> task.run() }, callback)
                    turn.recordingCallback = callback
                }
                microphone.startRecording()
                check(microphone.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone start failed" }
            }
            val buffer = ShortArray(CHUNK_SAMPLES)
            while (!turn.cancelled.get() && !turn.inputFinished.get()) {
                synchronized(turn.microphoneLock) {
                    val microphone = turn.microphone
                    if (microphone != null && !turn.cancelled.get() && !turn.inputFinished.get()) {
                        val count = microphone.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                        check(count >= 0) { "Microphone read failed: $count" }
                        if (count > 0) enqueueAudio(turn, buffer.copyOf(count))
                    }
                }
                SystemClock.sleep(10)
            }
        } catch (error: RuntimeException) {
            fail(turn, error)
        } finally {
            stopCapture(turn, drainTail = false)
        }
    }

    private fun enqueueAudio(turn: Turn, samples: ShortArray) {
        // Persist before decoding so a failed native call still leaves the full captured utterance.
        listener.onAudio(turn.sessionId, samples)
        turn.pending.add(samples)
        turn.capturedSamples += samples.size
        val nowMillis = SystemClock.elapsedRealtime()
        if (nowMillis - turn.lastLevelMillis >= 50L) {
            turn.lastLevelMillis = nowMillis
            listener.onLevel(turn.sessionId, StreamingTranscript.rms(samples), turn.capturedSamples * 1000 / SAMPLE_RATE_HZ)
        }
    }

    private fun stopCapture(turn: Turn, drainTail: Boolean) {
        synchronized(turn.microphoneLock) {
            val microphone = turn.microphone
            try {
                if (microphone != null && microphone.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    if (drainTail && !turn.cancelled.get()) {
                        val buffer = ShortArray(CHUNK_SAMPLES)
                        val deadlineMillis = SystemClock.elapsedRealtime() + 40L
                        var drainedSamples = 0
                        while (drainedSamples < SAMPLE_RATE_HZ && SystemClock.elapsedRealtime() < deadlineMillis) {
                            val count = microphone.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                            if (count <= 0) break
                            enqueueAudio(turn, buffer.copyOf(count))
                            drainedSamples += count
                        }
                    }
                    microphone.stop()
                }
            } catch (error: IllegalStateException) {
                Log.w("Voxt", "Microphone stop failed", error)
            } finally {
                try {
                    if (Build.VERSION.SDK_INT >= 29) {
                        turn.recordingCallback?.let { microphone?.unregisterAudioRecordingCallback(it) }
                    }
                } finally {
                    turn.recordingCallback = null
                    microphone?.release()
                    turn.microphone = null
                    turn.inputFinished.set(true)
                }
            }
        }
    }

    private fun decode(turn: Turn) {
        recognizers.recognize(
            cancelled = { turn.cancelled.get() || turn.failed.get() },
            recognize = { recognizer ->
                SherpaStreamingDecoder(recognizer).use { decoder ->
                    val transcript = StreamingTranscript(decoder, punctuation)
                    var previousPartial = ""
                    while (!turn.cancelled.get() && !turn.failed.get()) {
                        val samples = turn.pending.poll(40L, TimeUnit.MILLISECONDS)
                        if (samples != null) {
                            val partial = transcript.accept(samples)
                            if (partial != previousPartial && !turn.cancelled.get()) {
                                previousPartial = partial
                                listener.onPartial(turn.sessionId, partial)
                            }
                        } else if (turn.inputFinished.get()) {
                            val result = transcript.finish()
                            if (!turn.cancelled.get() && !turn.failed.get()) listener.onFinal(turn.sessionId, result)
                            break
                        }
                    }
                }
            },
            onFailure = { error -> fail(turn, error) },
        )
    }

    private fun fail(turn: Turn, error: Throwable) {
        if (!turn.cancelled.get() && turn.failed.compareAndSet(false, true)) {
            Log.w("Voxt", "Offline recognition failed", error)
            stopCapture(turn, drainTail = false)
            turn.pending.clear()
            listener.onError(turn.sessionId)
        }
    }

    @Synchronized
    override fun close() {
        closed = true
        cancelActive()
        capture.shutdown()
        if (ownsRecognizers) recognizers.close()
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        private const val CHUNK_SAMPLES = SAMPLE_RATE_HZ / 50
    }
}
