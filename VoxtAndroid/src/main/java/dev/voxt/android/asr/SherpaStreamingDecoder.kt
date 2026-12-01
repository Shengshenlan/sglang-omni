package dev.voxt.android.asr

import com.k2fsa.sherpa.onnx.OnlineRecognizer

internal class SherpaStreamingDecoder(private val recognizer: OnlineRecognizer) : StreamingDecoder {
    private val stream = recognizer.createStream("")

    override fun accept(samples: FloatArray) = stream.acceptWaveform(samples, StreamingTranscript.SAMPLE_RATE_HZ)
    override fun decodeAvailable() {
        while (recognizer.isReady(stream)) recognizer.decode(stream)
    }
    override fun text(): String = recognizer.getResult(stream).text
    override fun isEndpoint(): Boolean = recognizer.isEndpoint(stream)
    override fun reset() = recognizer.reset(stream)
    override fun inputFinished() = stream.inputFinished()
    override fun close() = stream.release()
}
