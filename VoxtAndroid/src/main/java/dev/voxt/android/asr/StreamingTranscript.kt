package dev.voxt.android.asr

import kotlin.math.sqrt

interface PunctuationRestorer {
    fun restore(text: String): String
}

class NoOpPunctuationRestorer : PunctuationRestorer {
    override fun restore(text: String): String = text.trim()
}

/** Conservative offline fallback; a local punctuation model can implement the same interface. */
class RulePunctuationRestorer : PunctuationRestorer {
    override fun restore(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.last() in ".!?。！？:：;；,，…\"”'’)") return trimmed
        return trimmed + if (trimmed.any { it in '\u3400'..'\u9fff' }) "。" else "."
    }
}

internal interface StreamingDecoder : AutoCloseable {
    fun accept(samples: FloatArray)
    fun decodeAvailable()
    fun text(): String
    fun isEndpoint(): Boolean
    fun reset()
    fun inputFinished()
}

/** Keeps finalized endpoint segments while the decoder replaces its current partial. */
internal class StreamingTranscript(
    private val decoder: StreamingDecoder,
    private val punctuation: PunctuationRestorer,
) {
    private val completed = StringBuilder()
    private var energeticSamples = 0L
    private var lastPartial = ""

    fun accept(samples: ShortArray): String {
        val waveform = FloatArray(samples.size) { samples[it] / 32768f }
        if (rms(samples) >= MIN_SPEECH_RMS) energeticSamples += samples.size
        decoder.accept(waveform)
        decoder.decodeAvailable()
        val current = if (energeticSamples >= MIN_SPEECH_SAMPLES) decoder.text().trim() else ""
        lastPartial = join(completed.toString(), current)
        if (decoder.isEndpoint()) {
            completed.clear().append(lastPartial)
            decoder.reset()
            energeticSamples = 0
        }
        return lastPartial
    }

    fun finish(): String {
        // Flush encoder right context only after all captured chunks have been consumed.
        decoder.accept(FloatArray(SAMPLE_RATE_HZ / 2))
        decoder.inputFinished()
        decoder.decodeAvailable()
        val tail = if (energeticSamples >= MIN_SPEECH_SAMPLES) decoder.text().trim() else ""
        return punctuation.restore(join(completed.toString(), tail))
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        private const val MIN_SPEECH_RMS = 0.0005f
        private const val MIN_SPEECH_SAMPLES = SAMPLE_RATE_HZ / 10

        fun rms(samples: ShortArray): Float {
            if (samples.isEmpty()) return 0f
            var sumSquares = 0.0
            for (sample in samples) {
                val amplitude = sample / 32768.0
                sumSquares += amplitude * amplitude
            }
            return sqrt(sumSquares / samples.size).toFloat()
        }

        private fun join(prefix: String, suffix: String): String {
            if (prefix.isEmpty()) return suffix
            if (suffix.isEmpty()) return prefix
            val needsSpace = prefix.last().isLetterOrDigit() && suffix.first().isLetterOrDigit() &&
                prefix.last() !in '\u3400'..'\u9fff' && suffix.first() !in '\u3400'..'\u9fff'
            return prefix + (if (needsSpace) " " else "") + suffix
        }
    }
}
