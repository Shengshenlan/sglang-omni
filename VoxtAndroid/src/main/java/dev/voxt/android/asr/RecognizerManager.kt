package dev.voxt.android.asr

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.OfflinePunctuation
import com.k2fsa.sherpa.onnx.OfflinePunctuationConfig
import com.k2fsa.sherpa.onnx.OfflinePunctuationModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import java.io.File
import java.util.concurrent.Future
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Serializes native recognition, model loading and disposal away from the IME thread. */
class RecognizerManager @JvmOverloads constructor(private val assets: AssetManager, idleUnloadTimeoutMillis: Long,
    private val punctuationDirectory: () -> File? = { null },
) : AutoCloseable, PunctuationRestorer {
    private val executor = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "Voxt-ASR").apply { isDaemon = true }
    }.apply {
        removeOnCancelPolicy = true
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }
    private val closed = AtomicBoolean(false)
    private val trimRequested = AtomicBoolean(false)
    private var recognizer: OnlineRecognizer? = null
    private var modelDirectory: File? = null
    private var punctuation: OfflinePunctuation? = null
    private var unload: ScheduledFuture<*>? = null
    @Volatile private var idleTimeoutMillis = idleUnloadTimeoutMillis.coerceIn(120_000L, 300_000L)

    fun setIdleUnloadTimeoutMillis(timeoutMillis: Long) {
        idleTimeoutMillis = timeoutMillis.coerceIn(120_000L, 300_000L)
    }

    @Synchronized
    internal fun recognize(
        cancelled: () -> Boolean,
        recognize: (OnlineRecognizer) -> Unit,
        onFailure: (Throwable) -> Unit,
    ) {
        if (closed.get()) return
        executor.execute {
            if (!closed.get() && !cancelled()) {
                unload?.cancel(false)
                try {
                    val config = defaultConfig().apply {
                        modelDirectory?.let { directory ->
                            modelConfig.zipformer2Ctc.model = File(directory, "model.int8.onnx").absolutePath
                            modelConfig.tokens = File(directory, "tokens.txt").absolutePath
                        }
                    }
                    val resident = recognizer ?: OnlineRecognizer(if (modelDirectory == null) assets else null, config).also {
                        recognizer = it
                    }
                    if (!closed.get() && !cancelled()) recognize(resident)
                } catch (error: RuntimeException) {
                    onFailure(error)
                } catch (error: LinkageError) {
                    onFailure(error)
                } finally {
                    val releaseImmediately = synchronized(this) {
                        if (closed.get() || trimRequested.getAndSet(false)) {
                            true
                        } else {
                            unload = executor.schedule({ releaseRecognizer() }, idleTimeoutMillis, TimeUnit.MILLISECONDS)
                            false
                        }
                    }
                    if (releaseImmediately) releaseRecognizer()
                }
            }
        }
    }

    @Synchronized
    fun trimMemory() {
        if (closed.get()) return
        trimRequested.set(true)
        executor.execute {
            unload?.cancel(false)
            releaseRecognizer()
            trimRequested.set(false)
        }
    }

    /** Waits behind the current stream; callers must run this on an I/O worker. */
    fun changeModels(change: () -> File?) {
        val operation = enqueueModelChange(change)
        try { operation.get() } catch (error: java.util.concurrent.ExecutionException) {
            throw error.cause ?: error
        }
    }

    @Synchronized
    internal fun enqueueModelChange(change: () -> File?): Future<*> {
        check(!closed.get()) { "ASR_MANAGER_CLOSED" }
        return executor.submit {
            unload?.cancel(false)
            releaseRecognizer()
            modelDirectory = change()
        }
    }

    override fun restore(text: String): String {
        if (text.isBlank()) return text
        val directory = punctuationDirectory() ?: return RulePunctuationRestorer().restore(text)
        return try {
            val resident = punctuation ?: OfflinePunctuation(config = OfflinePunctuationConfig(
                OfflinePunctuationModelConfig(ctTransformer = File(directory, "model.onnx").absolutePath)
            )).also { punctuation = it }
            resident.addPunctuation(text)
        } catch (_: RuntimeException) { RulePunctuationRestorer().restore(text) } catch (_: LinkageError) { RulePunctuationRestorer().restore(text) }
    }

    private fun releaseRecognizer() {
        punctuation?.release()
        punctuation = null
        recognizer?.release()
        recognizer = null
    }

    @Synchronized
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        executor.execute {
            unload?.cancel(false)
            releaseRecognizer()
        }
        executor.shutdown()
    }

    companion object {
        @JvmStatic
        fun defaultConfig(): OnlineRecognizerConfig = OnlineRecognizerConfig().apply {
            modelConfig.zipformer2Ctc.model = "model/model.int8.onnx"
            modelConfig.tokens = "model/tokens.txt"
            modelConfig.numThreads = 2
            enableEndpoint = true
            endpointConfig.rule2.minTrailingSilence = 0.8f
            // Only reset at silence boundaries; a duration reset can discard encoder right context.
            endpointConfig.rule3.minUtteranceLength = Float.MAX_VALUE
        }
    }
}
