package dev.voxt.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStateMachineTest {
    @Test
    fun offlineDictationPreservesOriginalAndDeliversOnce() {
        val machine = SessionStateMachine()
        val started = machine.dispatch(SessionEvent.Start(SessionRequest()))
        assertEquals(SessionState.Idle, started.previous.state)
        val sessionId = started.current.sessionId
        assertTrue(machine.dispatch(SessionEvent.Partial(sessionId, "partial")).accepted)
        assertTrue(machine.dispatch(SessionEvent.AttachAudio(sessionId, "audio-1")).accepted)
        assertTrue(machine.dispatch(SessionEvent.StopRecording(sessionId)).accepted)
        assertEquals("audio-1", machine.snapshot().audioRef)
        assertTrue(machine.dispatch(SessionEvent.Recognized(sessionId, "original words")).accepted)
        assertEquals(SessionState.Ready, machine.snapshot().state)
        assertEquals("original words", machine.snapshot().rawText)
        assertEquals("original words", machine.snapshot().resultText)
        assertTrue(machine.dispatch(SessionEvent.Deliver(sessionId)).accepted)
        assertFalse(machine.dispatch(SessionEvent.Deliver(sessionId)).accepted)
        assertFalse(machine.dispatch(SessionEvent.Fail(sessionId, SessionErrorCode.DELIVERY_FAILED)).accepted)
        assertEquals(SessionState.Delivered, machine.snapshot().state)
    }

    @Test
    fun eachModeEntersCompositionOnceAndKeepsRawText() {
        for (mode in SessionMode.entries) {
            val machine = SessionStateMachine()
            val sessionId = machine.dispatch(SessionEvent.Start(SessionRequest(mode, useLlm = true))).current.sessionId
            machine.dispatch(SessionEvent.StopRecording(sessionId, "audio-1"))
            assertEquals(SessionState.Composing, machine.dispatch(SessionEvent.Recognized(sessionId, "original")).current.state)
            assertFalse(machine.dispatch(SessionEvent.Recognized(sessionId, "duplicate")).accepted)
            assertEquals(SessionState.Ready, machine.dispatch(SessionEvent.Composed(sessionId, "processed")).current.state)
            assertFalse(machine.dispatch(SessionEvent.Composed(sessionId, "duplicate")).accepted)
            assertEquals("original", machine.snapshot().rawText)
            assertEquals("processed", machine.snapshot().resultText)
        }
    }

    @Test
    fun missingLlmKeepsRawOutputAndMarksTranslationAndRewriteAsDegraded() {
        for (mode in listOf(SessionMode.TRANSLATE, SessionMode.REWRITE)) {
            val machine = SessionStateMachine()
            val sessionId = machine.dispatch(SessionEvent.Start(SessionRequest(mode))).current.sessionId
            machine.dispatch(SessionEvent.StopRecording(sessionId))
            machine.dispatch(SessionEvent.Recognized(sessionId, "original"))
            assertEquals(SessionState.Ready, machine.snapshot().state)
            assertEquals("original", machine.snapshot().resultText)
            assertEquals(SessionErrorCode.LLM_UNAVAILABLE, machine.snapshot().errorCode)
        }
    }

    @Test
    fun callbacksAreAcceptedOnlyInTheirExpectedStates() {
        for (state in SessionState.entries) {
            val events: List<Pair<SessionEvent, Boolean>> = listOf(
                SessionEvent.Partial(1, "preview") to (state == SessionState.Recording),
                SessionEvent.AttachAudio(1, "audio") to (state == SessionState.Recording),
                SessionEvent.StopRecording(1, "audio") to (state == SessionState.Recording),
                SessionEvent.Recognized(1, "original") to (state == SessionState.Recognizing),
                SessionEvent.Composed(1, "processed") to (state == SessionState.Composing),
                SessionEvent.Deliver(1) to (state == SessionState.Ready),
            )
            for ((event, accepted) in events) {
                val machine = machineIn(state)
                val before = machine.snapshot()
                assertEquals("$state / $event", accepted, machine.dispatch(event).accepted)
                if (!accepted) assertEquals(before, machine.snapshot())
            }
        }
    }

    @Test
    fun cancelAndFailureAreAcceptedOnceFromEveryActiveStage() {
        val active = setOf(SessionState.Recording, SessionState.Recognizing, SessionState.Composing, SessionState.Ready)
        for (state in SessionState.entries) {
            for (event in listOf(SessionEvent.Cancel(1), SessionEvent.Fail(1, SessionErrorCode.TIMEOUT))) {
                val machine = machineIn(state)
                val before = machine.snapshot()
                assertEquals(state in active, machine.dispatch(event).accepted)
                assertFalse(machine.dispatch(event).accepted)
                if (state in active) {
                    assertEquals(before.rawText, machine.snapshot().rawText)
                    assertEquals(before.audioRef, machine.snapshot().audioRef)
                    assertEquals(before.resultText, machine.snapshot().resultText)
                    assertFalse(machine.dispatch(SessionEvent.Partial(1, "late")).accepted)
                    assertFalse(machine.dispatch(SessionEvent.Recognized(1, "late")).accepted)
                    assertFalse(machine.dispatch(SessionEvent.Composed(1, "late")).accepted)
                    assertFalse(machine.dispatch(SessionEvent.Deliver(1)).accepted)
                }
            }
        }
    }

    @Test
    fun supersedingAnyStateRejectsEveryOldCallbackAndStartsFresh() {
        for (state in SessionState.entries) {
            val machine = machineIn(state)
            val previousId = machine.snapshot().sessionId
            val started = machine.dispatch(SessionEvent.Start(SessionRequest()))
            assertTrue(started.current.sessionId > previousId)
            assertEquals(SessionState.Recording, started.current.state)
            assertEquals("", started.current.rawText)
            assertEquals(null, started.current.audioRef)
            for (event in listOf(
                SessionEvent.Partial(previousId, "late"),
                SessionEvent.AttachAudio(previousId, "late"),
                SessionEvent.StopRecording(previousId),
                SessionEvent.Recognized(previousId, "late"),
                SessionEvent.Composed(previousId, "late"),
                SessionEvent.Fail(previousId, SessionErrorCode.TIMEOUT),
                SessionEvent.Cancel(previousId),
                SessionEvent.Deliver(previousId),
                SessionEvent.Reset(previousId),
                SessionEvent.Retry(previousId),
                SessionEvent.UseRaw(previousId),
            )) {
                assertFalse(machine.dispatch(event).accepted)
                assertEquals(started.current, machine.snapshot())
            }
        }
    }

    @Test
    fun retryResumesFromRetainedAudioOrTextWithNewIdentity() {
        for ((stage, expected) in listOf(
            SessionState.Recording to SessionState.Recognizing,
            SessionState.Recognizing to SessionState.Recognizing,
            SessionState.Composing to SessionState.Composing,
            SessionState.Ready to SessionState.Ready,
        )) {
            val machine = machineIn(stage)
            val original = machine.snapshot()
            machine.dispatch(SessionEvent.Fail(1, SessionErrorCode.TIMEOUT))
            val retry = machine.dispatch(SessionEvent.Retry(1))
            assertTrue(retry.accepted)
            assertEquals(expected, retry.current.state)
            assertTrue(retry.current.sessionId > 1)
            assertEquals(original.rawText, retry.current.rawText)
            assertEquals(original.audioRef, retry.current.audioRef)
            assertEquals(original.resultText, retry.current.resultText)
            assertEquals(null, retry.current.errorCode)
            assertFalse(machine.dispatch(SessionEvent.Fail(1, SessionErrorCode.TIMEOUT)).accepted)
            assertFalse(machine.dispatch(SessionEvent.Composed(1, "late")).accepted)
        }
    }

    @Test
    fun cancelledSessionCanBeExplicitlyRetriedButNotResurrectedByCallback() {
        val machine = machineIn(SessionState.Composing)
        machine.dispatch(SessionEvent.Cancel(1))
        assertFalse(machine.dispatch(SessionEvent.Composed(1, "late")).accepted)
        val retried = machine.dispatch(SessionEvent.Retry(1))
        assertEquals(SessionState.Composing, retried.current.state)
        assertEquals("original", retried.current.rawText)
        assertNotEquals(1L, retried.current.sessionId)
        assertFalse(machine.dispatch(SessionEvent.Composed(1, "late")).accepted)
        assertTrue(machine.dispatch(SessionEvent.Composed(retried.current.sessionId, "retry result")).accepted)
    }

    @Test
    fun retryWithoutRecoverableDataOrDuringActiveWorkIsRejected() {
        val machine = SessionStateMachine()
        machine.dispatch(SessionEvent.Start(SessionRequest()))
        assertFalse(machine.dispatch(SessionEvent.Retry(1)).accepted)
        machine.dispatch(SessionEvent.Partial(1, "unfinished"))
        machine.dispatch(SessionEvent.Fail(1, SessionErrorCode.MICROPHONE_UNAVAILABLE))
        assertFalse(machine.dispatch(SessionEvent.Retry(1)).accepted)
        assertEquals("unfinished", machine.snapshot().partialText)
        assertFalse(machine.dispatch(SessionEvent.UseRaw(1)).accepted)
    }

    @Test
    fun failedLlmCanUseOriginalWithoutLosingErrorOrAudio() {
        val machine = machineIn(SessionState.Composing)
        machine.dispatch(SessionEvent.Fail(1, SessionErrorCode.LLM_FAILED))
        val result = machine.dispatch(SessionEvent.UseRaw(1))
        assertTrue(result.accepted)
        assertEquals(SessionState.Ready, result.current.state)
        assertEquals("original", result.current.resultText)
        assertEquals("audio-1", result.current.audioRef)
        assertEquals(SessionErrorCode.LLM_FAILED, result.current.errorCode)
        assertFalse(machine.dispatch(SessionEvent.Composed(1, "late")).accepted)
    }

    @Test
    fun blankRecognitionAndCompletionNeverBecomeDeliverable() {
        val machine = machineIn(SessionState.Recognizing)
        machine.dispatch(SessionEvent.Recognized(1, " \n "))
        assertEquals(SessionErrorCode.NO_SPEECH, machine.snapshot().errorCode)
        assertFalse(machine.dispatch(SessionEvent.Deliver(1)).accepted)
        val composing = machineIn(SessionState.Composing)
        composing.dispatch(SessionEvent.Composed(1, " "))
        assertEquals(SessionErrorCode.LLM_FAILED, composing.snapshot().errorCode)
        assertEquals("original", composing.snapshot().rawText)
        assertFalse(composing.dispatch(SessionEvent.Deliver(1)).accepted)
    }

    @Test
    fun passwordStartDiscardsSensitiveContextAndRetryChecksCurrentField() {
        val machine = SessionStateMachine()
        val blocked = machine.dispatch(SessionEvent.Start(SessionRequest(
            selectedText = "secret", customPrompt = "secret", protectedField = true,
        )))
        assertEquals(SessionState.Failed, blocked.current.state)
        assertEquals(SessionErrorCode.PASSWORD_FIELD, blocked.current.errorCode)
        assertEquals("", blocked.current.request.selectedText)
        assertEquals("", blocked.current.request.customPrompt)
        assertFalse(machine.dispatch(SessionEvent.Retry(1)).accepted)
        assertFalse(machine.dispatch(SessionEvent.Partial(1, "secret")).accepted)
        val failed = machineIn(SessionState.Failed)
        assertFalse(failed.dispatch(SessionEvent.Retry(1, protectedField = true)).accepted)
    }

    @Test
    fun resetClearsRecoverableDataOnlyAfterTerminalStateAndNeverReusesIds() {
        for (state in SessionState.entries) {
            val machine = machineIn(state)
            val accepted = state in setOf(SessionState.Delivered, SessionState.Cancelled, SessionState.Failed)
            assertEquals(accepted, machine.dispatch(SessionEvent.Reset(1)).accepted)
            if (accepted) {
                assertEquals(SessionState.Idle, machine.snapshot().state)
                assertEquals("", machine.snapshot().rawText)
                assertEquals(null, machine.snapshot().audioRef)
                assertFalse(machine.dispatch(SessionEvent.Recognized(1, "late")).accepted)
            }
            assertTrue(machine.dispatch(SessionEvent.Start(SessionRequest())).current.sessionId > 1)
        }
    }

    @Test(expected = IllegalStateException::class)
    fun sessionIdsFailClosedInsteadOfWrapping() {
        SessionStateMachine(Long.MAX_VALUE).dispatch(SessionEvent.Start(SessionRequest()))
    }

    @Test
    fun diagnosticStringsExcludePrivateContent() {
        val secret = "private-utterance-or-key"
        val request = SessionRequest(selectedText = secret, customPrompt = secret)
        val snapshot = SessionSnapshot(request = request, audioRef = secret, rawText = secret, resultText = secret)
        for (value in listOf(
            request, snapshot, SessionEvent.Start(request), SessionEvent.Partial(1, secret),
            SessionTransition(true, snapshot, snapshot), ComposedPrompt(secret, secret),
            LlmConfig(secret, secret, secret), LlmResult(1, secret), AsrPartialResult(1, secret),
            DictionaryTerm(secret, secret, listOf(secret)), HistoryEntry(secret, 0, snapshot),
        )) {
            assertFalse(value.toString().contains(secret))
        }
    }

    private fun machineIn(state: SessionState): SessionStateMachine {
        val machine = SessionStateMachine()
        machine.dispatch(SessionEvent.Start(SessionRequest(useLlm = true)))
        machine.dispatch(SessionEvent.AttachAudio(1, "audio-1"))
        if (state == SessionState.Recording) return machine
        machine.dispatch(SessionEvent.StopRecording(1))
        if (state == SessionState.Recognizing) return machine
        machine.dispatch(SessionEvent.Recognized(1, "original"))
        if (state == SessionState.Composing) return machine
        machine.dispatch(SessionEvent.Composed(1, "processed"))
        when (state) {
            SessionState.Ready -> Unit
            SessionState.Delivered -> machine.dispatch(SessionEvent.Deliver(1))
            SessionState.Cancelled -> machine.dispatch(SessionEvent.Cancel(1))
            SessionState.Failed -> machine.dispatch(SessionEvent.Fail(1, SessionErrorCode.DELIVERY_FAILED))
            SessionState.Idle -> {
                machine.dispatch(SessionEvent.Cancel(1))
                machine.dispatch(SessionEvent.Reset(1))
            }
            else -> error("State was handled above")
        }
        return machine
    }
}
