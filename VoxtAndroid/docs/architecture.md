# Voxt Android architecture and acceptance

This document defines the Android integration contract for [tracking issue #1](https://github.com/Shengshenlan/sglang-omni/issues/1). The current foundation consists of the pure Kotlin core, JVM regression tests, Android build configuration, and CI workflow. Package boundaries below are the target architecture; an interface or test source does not establish that its Android adapter has been connected or verified. See [behavior mapping](behavior.md) for explicit differences from macOS.

## Application shape and reuse

Use Kotlin for new code, Jetpack Compose and Material3 for the companion activity, and a lightweight native View panel inside `InputMethodService`. Keep the existing Java service and recording code interoperable while replacing their local lifecycle bookkeeping with the core state machine. Both surfaces ship in the same APK and initially share a process and repositories. Do not initialize Compose, the model runtime, HTTP clients, or history queries in `Application.onCreate` or while constructing the keyboard view. Compose is reserved for settings, history, dictionary, model downloads, and diagnostics; the IME should show immediately without loading a model.

Reuse the existing pinned sherpa-onnx AAR, streaming model, checksum verification in `prepare.sh`, and notices in [NOTICE](../NOTICE). sherpa-onnx and the model's Icefall source are Apache-2.0; retain the bundled license and verify each additional model's separate redistribution terms. AndroidX/Compose, Kotlin/coroutines, and OkHttp use Apache-2.0; JUnit4 is test-only EPL-1.0. Use Android's microphone, input method, Keystore, and SQLite APIs behind adapters rather than duplicating platform behavior. Security Crypto is included for compatibility, but its deprecated helpers do not replace a deliberate Keystore design; use platform Keystore for new key storage. No macOS GUI, helper process, accessibility automation, or clipboard injection code is copied into Android.

The version baseline preserves AGP 8.9.3 and SDK 35, adds Kotlin and its matching Compose compiler plugin 2.1.21, and uses Gradle 8.11.1/JDK 17. [AGP's compatibility table](https://developer.android.com/build/releases/agp-8-9-0-release-notes) specifies Gradle 8.11.1 and JDK 17; [Compose setup](https://developer.android.com/develop/ui/compose/compiler) documents the compiler plugin. Compose libraries use BOM 2025.05.01 to stay within this SDK baseline. Dependency upgrades must repeat compilation and device checks, not silently pick latest versions.

## Package ownership and dependency direction

All package names below are relative to `dev.voxt.android`. These are package boundaries within the existing single application module, not additional Gradle modules.

| Package | Responsibility | Allowed dependencies |
|---|---|---|
| `core` | `SessionStateMachine`, immutable snapshots, events, error codes, adapter contracts | Kotlin/JDK only; no Android, Compose, database, network, or coroutines imports |
| `ime` | InputMethodService lifecycle, editor identity/password checks, microphone permission, preview and `InputConnection.commitText` | `core`; platform APIs; injected ASR and repositories |
| `asr` | AudioRecord capture, bounded PCM buffering, sherpa streaming/final decoding, VAD, native resource release | `core`, sherpa, Android audio APIs |
| `llm` | Pure prompt implementation and OpenAI-compatible HTTP adapter; cancellation and timeout classification | `core`, OkHttp, coroutines; injected credential lookup |
| `history` | SQLite implementation of `HistoryStore`, failed-session recovery and retention | `core`, Android SQLite/files APIs; no UI |
| `dictionary` | `DictionaryStore`, term aliases, deterministic local replacement before LLM processing | `core`, persistence adapter; no HTTP |
| `models` | Pinned `ModelCatalog`, download progress, SHA-256/size verification, atomic installation | `core`, OkHttp, filesystem; no IME lifecycle ownership |
| `diagnostics` | Structured codes, timings, memory/model versions, redacted export, Keystore credential boundary | platform APIs; never serializes snapshots or HTTP bodies |
| `ui` | Companion Compose activity, ViewModels, settings/history/dictionary/models/diagnostics screens | `core` and injected repositories; never owns a second session state machine |

The application composition root wires adapters. Existing root-package Java classes may remain during M1, but they must not become a second source of session truth. Native ASR handles, `Context`, `InputConnection`, `Uri`, `Job`, and OkHttp objects must never cross into `core`. `audioRef` is an opaque app-private recording handle, not an external URL or arbitrary path supplied by a caller.

## Session ownership and threading

One application-scoped `SessionStateMachine` allocates positive, monotonically increasing `Long` IDs for each start and explicit retry. IDs are unique for the machine's lifetime, never reset on `Reset`, and fail closed on overflow. Create a fresh machine only after all callbacks belonging to the previous owner have been disposed; persisted history uses a separate stable string ID, not process-local session numbers.

`dispatch(event)` returns `SessionTransition(accepted, previous, current)`. Rejected transitions do not mutate the snapshot. All asynchronous results carry the ID captured when their job started; never obtain the current ID when a callback arrives. Matching IDs are necessary but insufficient: each event must also be valid for its stage. Terminal snapshots reject completion, failure, and cancellation callbacks. A start supersedes any state; its `previous` snapshot gives the coordinator the data and job ID it must retain/cancel. `snapshot()` and `dispatch()` synchronize state access, but this does not make Android side effects atomic with a transition.

Serialize all event dispatch and delivery decisions on the main thread. This lets the owner check the current ID, editor generation, password status, and `Ready` state immediately before synchronous `commitText`; dispatch `Deliver` only when that call returns true. A false return dispatches `Fail(DELIVERY_FAILED)` and keeps the result. A double tap sees `Delivered` and must not commit again. Never hold the state-machine monitor around microphone, native inference, file, database, or HTTP work. Start/cancel/retry handlers cancel the prior ASR stream and coroutine job; cancellation is an optimization, while the ID guard remains the correctness boundary.

Use one serial worker for AudioRecord and sherpa stream operations. Keep bounded PCM frames and reuse buffers; `AsrEngine.acceptPcm16` consumes only `sampleCount` samples and must not retain the caller's mutable array. `finish` drains the stream and returns `isFinal=true`; partial results are preview-only. Post final recognition only after `StopRecording` has moved the machine to `Recognizing`. Attach the recoverable recording handle with `AttachAudio` before capture can fail, and seal that recording on stop/failure before retry reads it. The worker must stop and release AudioRecord in `finally`, and close the native stream on cancellation. No resource operation runs under the state-machine lock.

Use lifecycle-owned coroutines with a supervisor for independent repository/UI operations. SQLite and recording-file operations run on IO; prompts and small deterministic transformations may run on Default. A suspend interface does not itself move work off the main thread: adapters are responsible for their dispatcher. Only entering `Composing` through an accepted transition schedules `LlmClient.complete`; rendering an existing snapshot never schedules it. Snapshot delivery to both UI surfaces must preserve dispatch order.

## Shared contracts and recovery

| Contract | Caller obligations and result |
|---|---|
| `AsrEngine` / `AsrPartialResult` | Serial blocking calls off main: `start`, `acceptPcm16`, `finish`, `cancel`, `close`; every result carries `sessionId` and `isFinal` |
| `PromptComposer` | Pure `compose(request, rawText, dictionary)` produces one system/user pair containing mode, target language, selected text, dictionary, and custom instructions; no HTTP or secret lookup |
| `LlmClient` / `LlmConfig` / `LlmResult` | One suspend `complete` per attempt; configuration contains a Keystore alias, never the raw API key; return the captured ID and either text or a stable error code |
| `HistoryStore` / `HistoryEntry` | Suspend CRUD; upsert with a stable entry ID before replacing recoverable data; preserve original text, result, audio handle, mode, and failure code |
| `DictionaryStore` / `DictionaryTerm` | Suspend CRUD; aliases are local data, fetched once per attempt; match/replacement must preserve the original ASR text in history |
| `ModelCatalog` / `ModelDescriptor` | Pure catalog plus suspend installed check; descriptors name pinned files, SHA-256, bytes, sample rate and license; installed means verified, not merely present |

The state graph is `Idle → Recording → Recognizing → Composing → Ready → Delivered`, with `Recognizing → Ready` when no LLM is requested. Active stages may become `Cancelled` or `Failed`. Blank recognition becomes `Failed(NO_SPEECH)`; blank LLM output becomes `Failed(LLM_FAILED)` and never replaces the original. `Reset` is only accepted from terminal states and clears retained fields. `Retry` from `Failed` or `Cancelled` allocates a new ID and resumes at `Ready` when a result exists, otherwise `Composing` when raw text and LLM use exist, otherwise `Recognizing` when an audio handle exists. A partial transcript alone is not a complete recognition result and cannot silently become one.

Nothing-is-lost has two layers: the core preserves audio handles, partial text, raw text, and results on failure/cancel; the Android owner keeps the actual audio resource alive and persists recovery according to privacy settings before disposing a snapshot. A machine does not write files or databases. A history write failure must leave a recoverable in-memory entry with an explicit retry action; it must not retroactively undo a successful text insertion or cause duplicate insertion. Process-death recovery requires durable storage and is not guaranteed by an in-memory snapshot. Default audio retention is off: keep a bounded private recovery buffer for the active attempt, clear it on explicit discard/success, and only persist audio when the user enables retention. Explain that process death can lose unpersisted audio.

Do not automatically retry HTTP calls, redirect requests to another endpoint, or silently fall back to another provider. Disable transport automatic retries and redirects in the LLM adapter. A user retry is a new attempt with a new session ID; it may issue one new request. No “polish then translate” two-call pipeline. `UseRaw` accepts a failed session with final recognition, retains the error code, and prepares original text for delivery; cancel the failed request before exposing that action.

## Offline operation and privacy boundaries

With a verified local model, capture, streaming recognition, final preview, dictionary replacement and insertion work in airplane mode. Pure dictation must not construct a network request, including connectivity probes, telemetry, model update checks, or announcements. Model downloads are explicit user actions. An absent model shows a setup/download action and must not begin an unusable recording. Keep the bundled model for the current debug/prototype build; a small download-first release flavor and single-ABI distribution remain M3 packaging decisions, not an achieved size claim.

When enhancement is disabled or no LLM is configured, set `SessionRequest.useLlm=false`. Recognition reaches `Ready` directly. Translate/rewrite preserve their selected mode but carry `LLM_UNAVAILABLE`; label the preview as original text, never as a successful translation. When an enabled LLM fails or times out, dispatch `Fail`, retain raw text and offer retry/copy/use-original immediately. Do not block offline dictation on provider availability. Retry keeps the original request; changing configuration/mode requires a new start or a separate explicit reprocess coordinator, not mutating the old request behind the state machine.

The IME must classify all password variants using input class plus variation: text password, web password, visible password, and numeric password. Block before microphone permission handling/capture/selection reads, repeat the check before retry and insertion, and cancel on editor loss, lock screen, or a changed input target. The core also rejects protected starts and retries, but cannot infer Android field flags. Unknown or detached targets cannot receive delivery. No automatic clipboard read or write; copy requires a user action.

Keystore protects API keys; settings and `LlmConfig` contain aliases only. Use TLS endpoints and reject URL user-info. Diagnostics are an allowlist of session IDs, modes, state/error codes, durations, app/runtime versions, model IDs, and aggregate memory. Exclude PCM/audio paths, transcripts/partial text, selected text, custom prompts, dictionary contents, HTTP payloads, authorization headers, credential aliases and exception messages containing provider content. Core diagnostic `toString` methods redact sensitive values, but this does not authorize serializing objects or their fields. Backups and exported files must obey the retention setting. See [Android Keystore](https://developer.android.com/privacy-and-security/keystore) and [Security Crypto deprecation](https://developer.android.com/jetpack/androidx/releases/security).

## Memory and performance budgets

These are release acceptance limits from issue #1, not measured results of this foundation change. Measure process total PSS, including native sherpa allocations, rather than Java heap alone. Record device/OS/ABI, model checksum, build type, and the exact scenario with each result.

| Scenario | Limit | Implementation rule / evidence |
|---|---|---|
| Idle, no model loaded | ≤ 60 MB | Lazy repositories and Compose; native recognizer absent; `adb shell dumpsys meminfo dev.voxt.android` |
| Small INT8 inference peak | ≤ 250 MB | Only one recognizer and stream; bounded audio; sample PSS during 60-second input |
| Idle after model unload | ≤ 80 MB | Release stream/recognizer/buffers after a documented idle timeout and `onTrimMemory`; repeat PSS measurement |
| Keyboard cold / warm display | ≤ 300 ms / ≤ 100 ms | Main-thread view construction only; Perfetto from input-method request to first rendered frame |
| Streaming first character | ≤ 600 ms from speech onset | Time audio fixture onset against first nonempty partial |
| Final text, 10-second / 60-second utterance | ≤ 500 ms / ≤ 1.5 s after stop | Time stop event to `Ready` with LLM off |
| APK | ≤ 30 MB download-first; ≤ 80 MB bundled small model, single ABI | Inspect assembled artifact; current two-ABI debug APK is not release evidence |

PCM16 mono at 16 kHz consumes 32,000 bytes/second (1.92 MB for 60 seconds). Prefer a fixed 60-second maximum per M1 attempt and a small reusable chunk; the adapter must stop cleanly at the limit. Do not keep simultaneous full PCM16, float, WAV, and native copies. Peak budget planning: about 60 MB framework/UI, 160 MB native model/runtime, and 30 MB buffers/transient allocations; actual PSS decides acceptance. If the selected runtime exceeds the budget, reduce threads/caches/model size or unload more aggressively and repeat measurement; do not relabel Java-only numbers as process memory.

## M1 → M2 → M3 integration and gates

1. **M1 / issue #2:** bind the Java IME to the shared state machine and an `AsrEngine` adapter; prove streamed preview, stop/final recognition, explicit insert, cancel, password variants, permission denial, and editor-generation checks. Run the core tests, then a real device journey: grant permission → enable/select IME → record → stop → insert → reopen/focus → repeat in airplane mode. Exercise all four password variants and 50 sessions while changing app, locking and rotating. Keep timing/PSS traces and crash/ANR logs.
2. **M2 / issue #3:** bind pure prompt composition, cancellable one-request LLM transport, history and dictionary. Verify a combined journey: dictate with alias → enhance/translate/rewrite → force timeout → inspect retained original → retry with a new ID → deliver once → reopen history and confirm original/result/error → remove the entry. MockWebServer must prove request count, cancellation, stale response rejection, no secret/body logs, and no unexpected redirects. Device checks must additionally verify Keystore persistence and disabled-network fallback. History consent and process-death recovery are separate gates.
3. **M3 / issue #4:** connect companion Compose screens to the same stores; implement verified model download, interruption/resume and atomic install; validate redacted diagnostics and release packaging. Download → interrupt → resume → verify checksum → select model → dictate → unload must work on device. Re-run M1/M2 combined journeys after rotation, process recreation and model changes. Publish measured latency, PSS, APK size and zero-offline-traffic evidence before closing tracking issue #1.

## Build and verification

From `VoxtAndroid`, with JDK 17, Gradle 8.11.1 and Android SDK 35 available:

```sh
./prepare.sh
gradle -Pandroid.useAndroidX=true testDebugUnitTest
gradle -Pandroid.useAndroidX=true lintDebug
gradle -Pandroid.useAndroidX=true assembleDebug
```

`testDebugUnitTest` runs plain JUnit4, including `SessionStateMachineTest`, with no emulator or Android API calls from the core. The application module still needs Android SDK and the sherpa AAR to compile its existing Java sources; “pure JVM core” does not mean the whole application builds without them. The ONNX model and tokens are only checked for APK/Bundle packaging, not `preBuild` or unit tests. A runtime-only unit-test job may supply just the AAR. The normal CI runs `prepare.sh`, whose pinned downloads verify both archives, then tests, lint and debug assembly and uploads reports/APK. Do not bypass required files to produce an APK that cannot recognize speech.

The dedicated [workflow](../../.github/workflows/voxt-android.yml) is a build gate, not device acceptance. In the initial implementation environment, `/usr/libexec/java_home -V` reports no runtime, `gradle`/`kotlinc` are absent, and `~/Library/Android/sdk` is absent. Therefore no local compilation, JUnit execution, Android lint, APK assembly or device performance claim is made. Run the commands above in CI and complete the device journeys before reporting the milestone as verified.
