package dev.voxt.android.asr

import com.k2fsa.sherpa.onnx.OnlineRecognizer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** VOXT_ASR_FIXTURES contains model/, WAVs and cases.tsv: name, wav, reference, maximum CER. */
class OfflineAsrRegressionTest {
    @Test
    fun fixedWavCorpusDoesNotExceedRecordedCerBaselines() {
        val directory = System.getProperty("voxt.asr.fixtures") ?: System.getenv("VOXT_ASR_FIXTURES")
        assumeTrue("Set VOXT_ASR_FIXTURES to the offline regression corpus", !directory.isNullOrBlank())
        val fixtures = File(requireNotNull(directory))
        val manifest = File(fixtures, "cases.tsv")
        val model = File(fixtures, "model/model.int8.onnx")
        val tokens = File(fixtures, "model/tokens.txt")
        assumeTrue("Model/WAV regression fixtures are not installed", manifest.isFile && model.isFile && tokens.isFile)
        val cases = manifest.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val columns = line.split('\t')
            require(columns.size == 4) { "Expected name, WAV path, reference and maximum CER in cases.tsv" }
            columns
        }
        assertTrue("Provide 5–10 fixed short/long/mixed/silence/noise cases", cases.size in 5..10)
        assumeTrue("One or more WAV fixtures are absent", cases.all { File(fixtures, it[1]).isFile })
        val config = RecognizerManager.defaultConfig().apply {
            modelConfig.zipformer2Ctc.model = model.absolutePath
            modelConfig.tokens = tokens.absolutePath
        }
        val recognizer = try {
            OnlineRecognizer(null, config)
        } catch (error: UnsatisfiedLinkError) {
            assumeTrue("Host sherpa-onnx JNI library is absent; use a matching host runtime or device runner", false)
            return
        }
        try {
            for ((name, wavPath, reference, maximumCer) in cases) {
                val maximum = maximumCer.toDouble()
                require(maximum.isFinite() && maximum in 0.0..1.0) { "Invalid CER baseline for $name" }
                val samples = readPcm16Wav(File(fixtures, wavPath))
                SherpaStreamingDecoder(recognizer).use { decoder ->
                    val transcript = StreamingTranscript(decoder, NoOpPunctuationRestorer())
                    var offset = 0
                    while (offset < samples.size) {
                        val end = minOf(offset + 320, samples.size)
                        transcript.accept(samples.copyOfRange(offset, end))
                        offset = end
                    }
                    val result = transcript.finish()
                    val errorRate = characterErrorRate(reference, result)
                    assertTrue("$name CER $errorRate exceeds $maximum", errorRate <= maximum)
                }
            }
        } finally {
            recognizer.release()
        }
    }

    @Test
    fun cerCountsSubstitutionsInsertionsDeletionsAndNormalizesPunctuation() {
        assertEquals(0.0, characterErrorRate("Hello，世界！", "hello 世界"), 0.0)
        assertEquals(1.0 / 3, characterErrorRate("abc", "adc"), 0.00001)
        assertEquals(1.0 / 3, characterErrorRate("abc", "ab"), 0.00001)
        assertEquals(1.0 / 3, characterErrorRate("abc", "abcd"), 0.00001)
        assertEquals(0.0, characterErrorRate("", ""), 0.0)
        assertEquals(Double.POSITIVE_INFINITY, characterErrorRate("", "幻觉"), 0.0)
    }

    private fun characterErrorRate(reference: String, hypothesis: String): Double {
        fun normalize(text: String): IntArray = text.lowercase(Locale.ROOT).codePoints()
            .filter { Character.isLetterOrDigit(it) }.toArray()
        val expected = normalize(reference)
        val actual = normalize(hypothesis)
        if (expected.isEmpty()) return if (actual.isEmpty()) 0.0 else Double.POSITIVE_INFINITY
        var previous = IntArray(actual.size + 1) { it }
        for (i in expected.indices) {
            val current = IntArray(actual.size + 1)
            current[0] = i + 1
            for (j in actual.indices) {
                current[j + 1] = minOf(
                    current[j] + 1,
                    previous[j + 1] + 1,
                    previous[j] + if (expected[i] == actual[j]) 0 else 1,
                )
            }
            previous = current
        }
        return previous[actual.size].toDouble() / expected.size
    }

    private fun readPcm16Wav(file: File): ShortArray {
        val bytes = file.readBytes()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") { "Invalid WAV: ${file.name}" }
        var offset = 12
        var validFormat = false
        var samples: ShortArray? = null
        while (offset <= bytes.size - 8) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val size = buffer.getInt(offset + 4)
            val start = offset + 8
            require(size >= 0 && size <= bytes.size - start) { "Truncated WAV chunk" }
            if (chunkId == "fmt ") {
                require(size >= 16 && buffer.getShort(start).toInt() == 1 &&
                    buffer.getShort(start + 2).toInt() == 1 && buffer.getInt(start + 4) == 16_000 &&
                    buffer.getShort(start + 14).toInt() == 16) { "Expected 16 kHz mono PCM16 WAV" }
                validFormat = true
            } else if (chunkId == "data") {
                require(size % 2 == 0) { "Odd PCM16 byte count" }
                samples = ShortArray(size / 2) { buffer.getShort(start + it * 2) }
            }
            val next = start.toLong() + size + (size and 1)
            require(next <= bytes.size.toLong() + 1) { "Invalid WAV chunk alignment" }
            offset = next.toInt()
        }
        require(validFormat) { "Missing WAV format" }
        return requireNotNull(samples) { "Missing WAV audio" }
    }
}
