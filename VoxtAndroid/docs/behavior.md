# Android behavior mapping

The reference is [macOS Voxt behavior](../../Voxt/docs/behavior.md). Section numbers below refer to that document's rows, including its historical Voxt/VoxtNew distinctions. “Core implemented” means source and regression cases exist; it does not imply that Android adapters, CI or device acceptance have passed. Android's M1/M2/M3 refer to issues #2/#3/#4, not the macOS document's milestone numbering.

## Mapping and acceptance evidence

| macOS reference | Android behavior | Reason and status | Evidence / outstanding integration |
|---|---|---|---|
| §1.1, §5.1: one session owner, stale callbacks rejected | One `SessionStateMachine`; `Start` and `Retry` allocate increasing IDs; every asynchronous event carries its original ID; terminal states reject callbacks | Core implemented; M1 must connect the service and remove parallel lifecycle state | `callbacksAreAcceptedOnlyInTheirExpectedStates`, `supersedingAnyStateRejectsEveryOldCallbackAndStartsFresh`, `cancelAndFailureAreAcceptedOnceFromEveryActiveStage` |
| §1.2: one composed request; macOS documents some retry exceptions | One LLM request per Android attempt, composed from mode × dictionary × language × selection × custom prompt; explicit retry creates a new attempt | Core transition gate and `PromptComposer`/`LlmClient` contracts implemented; no automatic “enhance then translate” or provider retry | `eachModeEntersCompositionOnceAndKeepsRawText`; M2 MockWebServer must verify actual request counts and transport retry disabled |
| §1.3: scene prompt adds to baseline cleaning | Custom prompt is a layer, not a replacement for output-only/mode rules; dictionary supplied once per request | M2 composer implementation must preserve baseline semantics | Composer tests for all three modes, dictionary, target language, selection and custom instructions |
| §1.4: platform work behind narrow interfaces | `core` imports no Android API; ASR/HTTP/storage/model catalog behind typed contracts | Core implemented; platform adapters may be replaced with deterministic fakes | `SessionStateMachineTest`; Android journey still required |
| §5.2, §5.6: start quickly, stop once, keep captured audio | Keyboard renders before model loading; AudioRecord and native inference off main; stop finalizes one captured attempt | M1 adapter requirement; unlike macOS unbounded audio, Android uses a bounded recording budget | Record → stop → final preview; stop twice; cancel while start is pending; force microphone failure after `AttachAudio` |
| §5.3, §9.15: privacy-controlled audio retention | Attach an opaque recording handle before capture can fail; retain active recovery data; durable audio only with user retention enabled | Core preserves handle; adapter owns resource lifetime, retention and deletion; process death can lose unpersisted audio | `offlineDictationPreservesOriginalAndDeliversOnce`, `retryResumesFromRetainedAudioOrTextWithNewIdentity`; M2 process-death/storage tests pending |
| §5.4: no speech must not insert empty text | Blank ASR becomes `Failed(NO_SPEECH)`; blank LLM becomes `Failed(LLM_FAILED)`; no delivery from failure | Core implemented; VAD/short-press cancellation belongs to M1 | `blankRecognitionAndCompletionNeverBecomeDeliverable`; silent microphone fixture on device |
| §5.5: keep original when LLM fails | Failed composition preserves original/audio and offers retry/copy/use-original; `UseRaw` moves to `Ready` with the error retained | Core implemented; Android keeps explicit preview/insert rather than silently calling `commitText` on LLM failure | `failedLlmCanUseOriginalWithoutLosingErrorOrAudio`; M2 UI must label original-text fallback |
| §5.7–§5.8: delivery depends on focused editor, never passwords | Recheck InputConnection, editor generation, current ID and password status immediately before insert; success alone emits `Deliver`; failure retains result | M1 integration; Android cancels on input-target change instead of following a different app's focus | `offlineDictationPreservesOriginalAndDeliversOnce`; real app switch, field switch, disconnect and double-tap insertion checks |
| §5.7, §7.13: secure inputs excluded | Block recording and selection reads for text/password, web-password, visible-password and numeric-password fields; also block retry and insertion | Core protected-field guard implemented; Android field classification and ongoing target checks belong to IME | `passwordStartDiscardsSensitiveContextAndRetryChecksCurrentField`; exercise every password variant on device |
| §5 error handling / “Nothing is lost” | Failed or cancelled snapshots keep partial/raw/result/audio; explicit retry gets a fresh ID and resumes from the latest complete stage | Core implemented; partial alone is not a final result; storage must preserve recoverable entries before replacement | `retryResumesFromRetainedAudioOrTextWithNewIdentity`, `cancelledSessionCanBeExplicitlyRetriedButNotResurrectedByCallback`, `retryWithoutRecoverableDataOrDuringActiveWorkIsRejected` |
| §3.32: remote language model configuration | Optional OpenAI-compatible HTTPS service; credential reference in configuration, secret resolved only at request boundary | M2 integration; offline ASR is always the baseline and requires no service credentials | Missing configuration → raw `Ready`; enabled provider timeout → failure/retry/use-original; no API-key logs |
| §7.9a: aliases corrected before LLM, original retained | Dictionary replacement is deterministic/local and available without LLM; retain ASR original separately from processed text | `DictionaryStore` contract implemented; replacement/persistence adapter pending M2 integration | Alias → offline output, alias → translation, case/whole-word/longest-alias cases, unchanged `rawText` in history |
| §2.3, §2.4: local history and credential isolation | Stable history entry IDs, failure-aware upsert, Keystore credential aliases; save/delete refreshes both companion and IME views | Shared contracts implemented; database schema, consent and migration/reopen behavior belong to M2/M3 | Dictate → fail → retry → insert → reopen history → delete; encrypted credential persistence |
| §2.4, §7.13, §9 privacy: avoid sensitive logging | Default diagnostics contain codes/timings/versions only; never raw/partial/selected text, prompts, replies, keys, audio paths or provider exception bodies | Core payload `toString` redacted; M3 must audit logs and exported diagnostics end to end | `diagnosticStringsExcludePrivateContent`; capture Logcat and export with recognizable test markers and check absence |
| §3 model lifecycle | Reuse pinned sherpa runtime/model; catalog specifies file hashes and sizes; verify before install; unload native model on idle/memory pressure | `ModelCatalog` contract and build preparation retained; M3 download/atomic install integration required | Interrupted download, corrupt checksum, missing model, switch/unload, peak PSS |
| macOS settings/UI | Compose companion screens and native IME panel share one owner and repositories | Android-specific architecture; screen appearance is not a performance measurement | Device checks for rotation, process recreation, stable preview height, IME responsiveness and accessibility |

## Legal transition contract

| Event | Accepted from | Result |
|---|---|---|
| `Start(request)` | Any state | New ID, fresh `Recording`; protected field becomes scrubbed `Failed(PASSWORD_FIELD)` |
| `AttachAudio(id, ref)` | `Recording`, nonblank reference | Preserve recovery handle without changing stage |
| `Partial(id, text)` | `Recording` | Replace preview only |
| `StopRecording(id, ref?)` | `Recording` | `Recognizing`, keep attached audio unless a new handle is supplied |
| `Recognized(id, text)` | `Recognizing` | `Composing` if requested; otherwise raw `Ready`; blank input fails |
| `Composed(id, text)` | `Composing` | `Ready`, preserve original; blank output fails |
| `Deliver(id)` | `Ready` | `Delivered`; adapter sends only after successful insertion |
| `Cancel(id)` / `Fail(id, code)` | `Recording`, `Recognizing`, `Composing`, `Ready` | Terminal state, retain recovery data |
| `Retry(id, protectedField)` | `Failed` or `Cancelled` with recoverable data, unprotected | New ID; existing result → `Ready`, original + LLM → `Composing`, audio → `Recognizing` |
| `UseRaw(id)` | `Failed` with final original and no password error | `Ready` with original output and previous error |
| `Reset(id)` | `Delivered`, `Cancelled`, `Failed` | Clear snapshot to `Idle`; ID counter is not reset |

All non-start events require the current positive ID. Rejected events return `accepted=false`, with identical `previous` and `current` snapshots, and must not trigger side effects. `Start` explicitly supersedes existing work; the coordinator must cancel the old job and preserve `transition.previous` before releasing its audio or replacing recoverable history. `Reset` means explicit dismissal/cleanup, not an error handler.

## Offline and retry examples

In airplane mode with LLM disabled, `Start → AttachAudio → Partial* → StopRecording → Recognized → Ready → commitText(true) → Deliver` requires no network. Translate/rewrite without a configured LLM follow the same original-text path but carry `LLM_UNAVAILABLE`; the UI must not call it a translated or rewritten result. A configured provider timeout follows `Composing → Fail(TIMEOUT)`, preserving the raw recognition; the user may choose `Retry` (new identity, one new LLM call) or `UseRaw` (original preview, no LLM call).

For an insertion failure, `Ready → Fail(DELIVERY_FAILED) → Retry` preserves the completed result and resumes `Ready`; it must not repeat ASR or spend another LLM request. A cancelled composition can only resume through explicit retry. An old callback cannot revive the cancelled ID or mutate the retried attempt. If recording fails before any recoverable handle or final text exists, retry is rejected; keep any partial visible for manual copy and ask for a new recording instead of pretending the partial is complete.

## Acceptance status

The core regression suite lives at [`SessionStateMachineTest.kt`](../src/test/java/dev/voxt/android/core/SessionStateMachineTest.kt). Build/CI commands, latency and memory limits, device journeys, and the current local toolchain limitation are documented in [architecture.md](architecture.md). Unit-test source coverage is not a substitute for test execution or the combined device journeys. Mark M1/M2/M3 verified only after command reports and device evidence are attached to the corresponding issue.
