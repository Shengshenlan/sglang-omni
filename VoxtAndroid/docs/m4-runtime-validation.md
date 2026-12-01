# M4 runtime wiring and validation

## Runtime ownership

VoxtApplication owns VoxtAppContainer, the SharedPreferences settings, Keystore credential store, SQLite repositories, model manager and recognizer queue. VoxtAppUiBinding dispatches repository and network work on the container's Dispatchers.IO scope. The activity owns permission prompts, clipboard delivery and Storage Access Framework import/export contracts. Home uses its own recent-history query, independent of the History screen's search/filter.

DictationService borrows the shared recognizer and closes only its capture controller. Model activation/deletion runs on the same serial queue as recognition, after the active stream finishes; no model is removed while the stream uses it. Download and activation verify pinned SHA-256 digests. The bundled ASR remains available before the installed copy is initialized. The optional punctuation model uses sherpa-onnx OfflinePunctuation on that same queue, with conservative punctuation if native punctuation fails.

ImeAiPipeline owns runtime history writes so the orchestrator does not save the same turn twice. AI disabled/offline/error preserves the ASR text; failed Translate/Rewrite remains a failed history status and displays an explicit fallback notice. ResultCardDelivery checks editor generation, selection coordinates and selected text before Replace, Append or Follow-up. Copy is allowed independently. A successful offline transcript marks the persisted onboarding trial even with history disabled.

History is enabled by default; cached failure PCM is opt-in through Save audio and also requires Save history. PCM is mono, 16 kHz, signed 16-bit little endian under cacheDir/voxt_audio. Retention defaults to 30 days / 1000 records and at most 7 days / 100 MiB of audio. Cached audio retry is prepared in the companion app and consumed by the next eligible IME editor. No credentials, transcript or response bodies enter diagnostic export.

The core contracts remain explicitly package-scoped and have no duplicate fully qualified symbols with the concrete llm/history/dictionary/models contracts. The runtime consumes the concrete repositories and the IME's generation-checked session controller. No competing service or duplicate repository instances are created by the normal application path.

## Verification evidence and limits

Added JVM/Robolectric coverage in app/VoxtAppUiBindingTest, app/ImeAiPipelineTest and app/RecognizerCoordinationTest: configuration and API key lifecycle, connection mock transport, dictionary CRUD/import/export, history search/filter/copy/delete/export/retry, retention, onboarding publication, model activation/deletion coordination, preference changes, offline fallback, failed PCM persistence, all four result-card actions and stale selection rejection.

Reproduce the syntax/import/resource/action audit with `uv run --no-project --with tree-sitter --with tree-sitter-kotlin --with tree-sitter-java python VoxtAndroid/scripts/static_audit.py` from the repository root. The audit reported 72 Kotlin/Java files, 139 unique top-level types and 35 handled UI actions.

Local checks: tree-sitter syntax parsing of every Kotlin/Java source and test; XML parsing and string/color reference checks; internal import and duplicate declaration audit; bash syntax check of prepare.sh; scoped pre-commit; git diff --check. These checks do not type-check Kotlin/Java or run Android lint.

This machine has no JDK, Gradle or Android SDK, and no packages were installed for them. JVM tests, APK compilation, Android lint and the real IME user journey are **not executed locally**. The coordinator must run the existing voxt-android.yml workflow (testDebugUnitTest, lintDebug, assembleDebug). The optional native speech corpus test still requires VOXT_ASR_FIXTURES plus a matching JNI host runtime; ordinary CI skips that corpus test when unavailable.

## Device smoke journey

1. Grant microphone access, enable/select Voxt, dictate in Home's trial field, insert, return Home and verify trial completion plus the history entry.
2. Save an HTTPS AI endpoint and key, test connection, enable polish, then disconnect networking and dictate again; the offline text must remain usable and history must report fallback.
3. Select text in another app, choose Rewrite or Translate, dictate an instruction and exercise Replace, Append, Copy and Follow-up. Change editor/selection before applying a result and verify insertion is rejected.
4. Start recording, activate another installed model, then stop recording; activation must complete after the stream. Active model deletion must be rejected. Enable optional punctuation, dictate, and verify native loading on the target ABI.
5. Enable failure-audio retention, provoke an ASR failure, retry from History, then disable audio retention and verify cache cleanup. Exercise dictionary import/export and history Markdown/JSONL export using the system picker.
