package dev.voxt.android.asr

import org.junit.Assert.*
import org.junit.Test

class StreamingTranscriptTest {
    private class EndpointDecoder(private val chunksPerSegment: Int) : StreamingDecoder {
        var segment = 0
        var chunks = 0
        var finished = false
        var tailPaddingSamples = 0
        override fun accept(samples: FloatArray) {
            if (samples.any { it != 0f }) chunks++ else tailPaddingSamples += samples.size
        }
        override fun decodeAvailable() = Unit
        override fun text(): String = if (finished) "尾音" else "第${segment}段"
        override fun isEndpoint(): Boolean = chunks >= chunksPerSegment
        override fun reset() { segment++; chunks = 0 }
        override fun inputFinished() { finished = true }
        override fun close() = Unit
    }

    @Test
    fun threeMinutesOfEndpointsAccumulateWithoutThirtySecondLimitOrLostTail() {
        val decoder = EndpointDecoder(30)
        val transcript = StreamingTranscript(decoder, NoOpPunctuationRestorer())
        val chunk = ShortArray(1600) { 2048 }
        repeat(1800) { transcript.accept(chunk) }
        assertEquals(60, decoder.segment)
        val partial = transcript.accept(chunk)
        assertTrue(partial.endsWith("第60段"))
        val result = transcript.finish()
        assertEquals((0 until 60).joinToString("") { "第${it}段" } + "尾音", result)
        assertEquals(8000, decoder.tailPaddingSamples)
        assertTrue(decoder.finished)
    }

    @Test
    fun silenceAndEmptyRecordingSuppressDecoderHallucinations() {
        val empty = StreamingTranscript(EndpointDecoder(30), RulePunctuationRestorer())
        assertEquals("", empty.finish())
        val silent = StreamingTranscript(EndpointDecoder(30), RulePunctuationRestorer())
        repeat(1800) { assertEquals("", silent.accept(ShortArray(1600))) }
        assertEquals("", silent.finish())
    }

    @Test
    fun latestPartialReplacesCurrentSegmentAndFinalFlushAddsTailOnlyOnce() {
        val decoder = EndpointDecoder(2)
        val transcript = StreamingTranscript(decoder, NoOpPunctuationRestorer())
        val chunk = ShortArray(1600) { 2048 }
        assertEquals("第0段", transcript.accept(chunk))
        assertEquals("第0段", transcript.accept(chunk))
        assertEquals("第0段第1段", transcript.accept(chunk))
        assertEquals("第0段尾音", transcript.finish())
    }

    @Test
    fun punctuationFallbackPreservesExistingMarksAndUsesScriptAppropriateTerminator() {
        val restorer = RulePunctuationRestorer()
        assertEquals("你好。", restorer.restore("你好"))
        assertEquals("hello world.", restorer.restore("hello world"))
        assertEquals("hello 世界。", restorer.restore("hello 世界"))
        assertEquals("真的？", restorer.restore("真的？"))
        assertEquals("", restorer.restore("  "))
    }
}
