package dev.voxt.android.ime

import org.junit.Assert.*
import org.junit.Test

class ImeSessionControllerTest {
    @Test
    fun recordingRecognizingReadyDeliveredReleasesOnlyAfterAcceptedCommit() {
        val sessions = ImeSessionController()
        assertEquals(ImeSessionController.State.Idle, sessions.snapshot().state)
        val sessionId = sessions.startRecording()
        assertEquals(ImeSessionController.State.Recording, sessions.snapshot().state)
        sessions.appendAudio(sessionId, shortArrayOf(1, 2, 3))
        sessions.partial(sessionId, "你好")
        assertTrue(sessions.stopRecording(sessionId))
        assertEquals(ImeSessionController.State.Recognizing, sessions.snapshot().state)
        assertTrue(sessions.complete(sessionId, "你好世界"))
        assertEquals(ImeSessionController.State.Ready, sessions.snapshot().state)
        assertTrue(sessions.delivered(sessionId, false))
        assertEquals(ImeSessionController.Failure.INSERT, sessions.snapshot().failure)
        assertEquals("你好世界", sessions.snapshot().transcript)
        assertArrayEquals(shortArrayOf(1, 2, 3), sessions.audioForRetry().single())
        assertTrue(sessions.delivered(sessionId, true))
        assertEquals(ImeSessionController.State.Delivered, sessions.snapshot().state)
        assertFalse(sessions.snapshot().hasRecovery)
        assertTrue(sessions.audioForRetry().isEmpty())
        assertTrue(sessions.startRecording() > sessionId)
    }

    @Test
    fun cancelInvalidatesEveryCallbackBeforeStartingAnotherTurn() {
        val sessions = ImeSessionController()
        val cancelledId = sessions.startRecording()
        sessions.partial(cancelledId, "保留")
        sessions.appendAudio(cancelledId, shortArrayOf(7))
        assertEquals(cancelledId, sessions.cancel(ImeSessionController.CancelReason.FIELD_CHANGED))
        assertEquals(ImeSessionController.State.Cancelled, sessions.snapshot().state)
        val cancelled = sessions.snapshot()
        assertFalse(sessions.partial(cancelledId, "迟到"))
        assertFalse(sessions.appendAudio(cancelledId, shortArrayOf(8)))
        assertFalse(sessions.complete(cancelledId, "迟到"))
        assertFalse(sessions.fail(cancelledId, ImeSessionController.Failure.ASR))
        assertFalse(sessions.delivered(cancelledId, true))
        assertEquals(cancelled, sessions.snapshot())
        sessions.clear()
        val nextId = sessions.startRecording()
        assertTrue(nextId > cancelledId)
        assertFalse(sessions.complete(cancelledId, "不得插入"))
        assertEquals(ImeSessionController.State.Recording, sessions.snapshot().state)
        assertEquals("", sessions.snapshot().transcript)
    }

    @Test
    fun failedAsrRetryRetainsPcmAndPreviewAndRejectsOldFinal() {
        val sessions = ImeSessionController()
        val failedId = sessions.startRecording()
        val microphoneBuffer = shortArrayOf(10, 20, 30)
        sessions.appendAudio(failedId, microphoneBuffer)
        microphoneBuffer[0] = 999
        sessions.partial(failedId, "未完成")
        sessions.fail(failedId, ImeSessionController.Failure.ASR)
        assertEquals(ImeSessionController.State.Failed, sessions.snapshot().state)
        val retryId = sessions.retry()
        val retryBuffer = sessions.audioForRetry().single()
        assertArrayEquals(shortArrayOf(10, 20, 30), retryBuffer)
        retryBuffer[1] = 888
        assertArrayEquals(shortArrayOf(10, 20, 30), sessions.audioForRetry().single())
        assertEquals("未完成", sessions.snapshot().transcript)
        sessions.partial(retryId, "")
        assertEquals("未完成", sessions.snapshot().transcript)
        assertFalse(sessions.complete(failedId, "旧结果"))
        assertTrue(sessions.complete(retryId, "完整结果"))
        assertEquals("完整结果", sessions.snapshot().transcript)
        assertEquals(3L, sessions.snapshot().sampleCount)
    }

    @Test
    fun interruptionsPreserveRecoveryAndRequireExplicitClearBeforeNewRecording() {
        for (reason in ImeSessionController.CancelReason.values()) {
            val sessions = ImeSessionController()
            val sessionId = sessions.startRecording()
            sessions.appendAudio(sessionId, shortArrayOf(1, 2))
            sessions.partial(sessionId, "待恢复")
            sessions.cancel(reason)
            assertEquals("待恢复", sessions.snapshot().transcript)
            assertEquals(2L, sessions.snapshot().sampleCount)
            assertThrows(IllegalStateException::class.java) { sessions.startRecording() }
            sessions.clear()
            assertFalse(sessions.snapshot().hasRecovery)
            sessions.startRecording()
        }
    }

    @Test
    fun silenceFailsWithoutErasingExistingPreviewOrAudio() {
        val sessions = ImeSessionController()
        val sessionId = sessions.startRecording()
        sessions.appendAudio(sessionId, ShortArray(1600))
        sessions.stopRecording(sessionId)
        sessions.complete(sessionId, "  ")
        assertEquals(ImeSessionController.State.Failed, sessions.snapshot().state)
        assertEquals(ImeSessionController.Failure.NO_SPEECH, sessions.snapshot().failure)
        assertEquals(1600L, sessions.snapshot().sampleCount)
        assertEquals("", sessions.snapshot().transcript)
    }

    @Test
    fun unsuccessfulRetryCannotDestroyTheEarlierUncommittedTranscript() {
        val sessions = ImeSessionController()
        val sessionId = sessions.startRecording()
        sessions.appendAudio(sessionId, shortArrayOf(1, 2, 3))
        sessions.complete(sessionId, "原来的完整文字")
        val retryId = sessions.retry()
        sessions.partial(retryId, "原来")
        sessions.fail(retryId, ImeSessionController.Failure.ASR)
        assertEquals("原来的完整文字", sessions.snapshot().transcript)
        val nextRetryId = sessions.retry()
        sessions.partial(nextRetryId, "原")
        sessions.cancel(ImeSessionController.CancelReason.FIELD_CHANGED)
        assertEquals("原来的完整文字", sessions.snapshot().transcript)
    }

    @Test
    fun terminalCallbacksCannotReplaceReadyTextAndActiveTurnCannotBeDelivered() {
        val sessions = ImeSessionController()
        val sessionId = sessions.startRecording()
        sessions.partial(sessionId, "partial")
        assertFalse(sessions.delivered(sessionId, true))
        assertThrows(IllegalStateException::class.java) { sessions.startRecording() }
        sessions.stopRecording(sessionId)
        sessions.complete(sessionId, "final")
        assertFalse(sessions.partial(sessionId, "late partial"))
        assertFalse(sessions.complete(sessionId, "duplicate final"))
        assertFalse(sessions.fail(sessionId, ImeSessionController.Failure.ASR))
        assertEquals("final", sessions.snapshot().transcript)
    }
}
