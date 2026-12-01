package dev.voxt.android;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.voxt.android.app.EditorSelection;
import dev.voxt.android.app.ResultCardDelivery;
import dev.voxt.android.app.ResultEditor;
import dev.voxt.android.app.VoxtAppContainer;
import dev.voxt.android.asr.RecognizerManager;
import dev.voxt.android.asr.StreamingAsrController;
import dev.voxt.android.ime.AudioLevelWaveformView;
import dev.voxt.android.ime.FieldGuard;
import dev.voxt.android.ime.ImeAudioFocus;
import dev.voxt.android.ime.ImePreferences;
import dev.voxt.android.ime.ImeSessionController;
import dev.voxt.android.llm.AiInput;
import dev.voxt.android.llm.AiMode;
import dev.voxt.android.llm.AiTurnResult;
import dev.voxt.android.llm.CancellationToken;
import dev.voxt.android.llm.LlmEndpointConfig;
import dev.voxt.android.llm.ResultCardAction;
import dev.voxt.android.llm.ResultCardState;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class DictationService extends InputMethodService implements StreamingAsrController.Listener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ImeSessionController sessions = new ImeSessionController();
    private RecognizerManager recognizers;
    private StreamingAsrController streaming;
    private ImeAudioFocus audioFocus;
    private ImePreferences preferences;
    private volatile boolean destroyed;
    private VoxtAppContainer container;
    private final ExecutorService aiWorker = Executors.newSingleThreadExecutor();
    private CancellationToken aiCancellation;
    private AiMode mode = AiMode.TRANSCRIBE_POLISH;
    private AiMode turnMode = AiMode.TRANSCRIBE_POLISH;
    private String selectedText;
    private String targetPackage;
    private java.util.List<dev.voxt.android.llm.ChatMessage> previousTurns = java.util.Collections.emptyList();
    private LlmEndpointConfig turnConfig;
    private boolean turnAiEnabled;
    private ResultCardState resultCard;
    private ResultCardState followUpCard;
    private boolean aiFallback;
    private EditorSelection expectedEditor;
    private long editorGeneration;
    private int selectionStart = -1;
    private int selectionEnd = -1;
    private final Button[] modeButtons = new Button[3];
    private LinearLayout recoveryControls;
    private LinearLayout answerCard;
    private LinearLayout conversationRows;
    private ScrollView conversationScroll;
    private ResultCardState renderedCard;
    private Button answerCopy;
    private TextView elapsed;
    private Button languageButton;
    private Button replaceButton;
    private Button followUpButton;
    private boolean inputVisible;
    private boolean autoInsert;
    private boolean holdToTalk;
    private boolean slideCancelled;
    private boolean touchClick;
    private boolean deleteHeld;
    private boolean deleteRepeated;
    private float touchStartY;
    private TextView preview;
    private TextView status;
    private AudioLevelWaveformView waveform;
    private Button microphone;
    private Button insert;
    private Button retry;
    private Button copy;
    private Button clear;
    private Button cancel;
    private Button backspace;

    @Override
    public void onCreate() {
        super.onCreate();
        audioFocus = new ImeAudioFocus(this, sessionId -> {
            if (sessions.snapshot().getSessionId() == sessionId) cancelTurn(ImeSessionController.CancelReason.AUDIO_FOCUS);
        });
        container = VoxtAppContainer.from(this);
        recognizers = container.getRecognizers();
        streaming = new StreamingAsrController(recognizers, this, recognizers, false);
        preferences = container.getImePreferences();
        autoInsert = preferences.getAutoInsert();
        holdToTalk = preferences.getHoldToTalk();
    }

    @Override
    public View onCreateInputView() {
        if (waveform != null) waveform.setRecording(false);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(8);
        panel.setPadding(padding, padding, padding, padding);
        panel.setBackgroundColor(getColor(R.color.ime_background));
        panel.setOnApplyWindowInsetsListener((view, insets) -> {
            int bottom = Build.VERSION.SDK_INT >= 30
                    ? insets.getInsets(WindowInsets.Type.navigationBars()).bottom : insets.getSystemWindowInsetBottom();
            view.setPadding(padding, padding, padding, padding + bottom);
            return insets;
        });
        LinearLayout topStrip = row(panel);
        LinearLayout modeSelector = new LinearLayout(this);
        modeSelector.setBackground(face(R.color.ime_key_background, 8));
        topStrip.addView(modeSelector, new LinearLayout.LayoutParams(0, -1, 3));
        int[] modeLabels = {R.string.ime_transcribe, R.string.ime_translate, R.string.ime_rewrite};
        AiMode[] modes = {AiMode.TRANSCRIBE_POLISH, AiMode.TRANSLATE, AiMode.REWRITE};
        for (int index = 0; index < modes.length; index++) {
            final AiMode targetMode = modes[index];
            modeButtons[index] = button(modeSelector, modeLabels[index], view -> { mode = targetMode; render(); });
        }
        languageButton = button(topStrip, R.string.ime_language, view -> aiWorker.execute(() -> {
            try { container.getLlmSettings().cycleTargetLanguage(); }
            catch (RuntimeException error) { container.getUiBinding().reportError("SETTINGS_WRITE_FAILED"); }
            main.post(this::render);
        }));
        Button keyboard = button(topStrip, R.string.previous, view -> {
            cancelTurn(ImeSessionController.CancelReason.KEYBOARD_HIDDEN);
            if (!switchToPreviousInputMethod()) getSystemService(InputMethodManager.class).showInputMethodPicker();
        });
        keyboard.setText("⌨");
        keyboard.setContentDescription(getString(R.string.previous));
        keyboard.setLayoutParams(new LinearLayout.LayoutParams(dp(48), -1));

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(dp(8), 0, dp(8), 0);
        panel.addView(statusRow, new LinearLayout.LayoutParams(-1, dp(28)));
        status = new TextView(this);
        status.setTextColor(getColor(R.color.ime_secondary_text));
        status.setTextSize(12);
        status.setSingleLine(true);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusRow.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        elapsed = new TextView(this);
        elapsed.setTextColor(getColor(R.color.ime_secondary_text));
        elapsed.setTextSize(12);
        elapsed.setText("00:00");
        statusRow.addView(elapsed);

        FrameLayout transcriptArea = new FrameLayout(this);
        int transcriptHeight = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? 96 : 160;
        panel.addView(transcriptArea, new LinearLayout.LayoutParams(-1, dp(transcriptHeight)));
        renderedCard = null;
        preview = new TextView(this);
        preview.setTextColor(getColor(R.color.ime_text));
        preview.setTextSize(16);
        preview.setPadding(dp(12), dp(8), dp(12), dp(8));
        preview.setBackground(face(R.color.ime_key_background, 12));
        preview.setMovementMethod(android.text.method.ScrollingMovementMethod.getInstance());
        transcriptArea.addView(preview, new FrameLayout.LayoutParams(-1, -1));

        answerCard = new LinearLayout(this);
        answerCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable overlay = face(R.color.ime_overlay_face, 12);
        overlay.setStroke(dp(1), getColor(R.color.ime_overlay_line));
        answerCard.setBackground(overlay);
        answerCard.setPadding(dp(4), dp(4), dp(4), dp(4));
        transcriptArea.addView(answerCard, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout cardControls = row(answerCard);
        followUpButton = button(cardControls, R.string.ime_continue_compact, view -> applyResult(ResultCardAction.FOLLOW_UP));
        replaceButton = button(cardControls, R.string.ime_replace_compact, view -> applyResult(ResultCardAction.REPLACE));
        answerCopy = button(cardControls, R.string.ime_copy, view -> applyResult(ResultCardAction.COPY));
        Button closeCard = button(cardControls, R.string.ime_clear, view -> clearTranscript());
        closeCard.setText("✕");
        closeCard.setContentDescription(getString(R.string.ime_clear));
        for (Button action : new Button[]{followUpButton, replaceButton, answerCopy, closeCard}) {
            styleButton(action, R.color.ime_overlay_card, R.color.ime_overlay_text);
        }
        conversationScroll = new ScrollView(this);
        conversationRows = new LinearLayout(this);
        conversationRows.setOrientation(LinearLayout.VERTICAL);
        conversationScroll.addView(conversationRows);
        answerCard.addView(conversationScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        recoveryControls = row(panel);
        retry = button(recoveryControls, R.string.ime_retry, view -> retryTranscript());
        copy = button(recoveryControls, R.string.ime_copy, view -> copyTranscript());
        clear = button(recoveryControls, R.string.ime_clear, view -> clearTranscript());
        LinearLayout dock = row(panel);
        dock.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(64)));
        backspace = button(dock, R.string.ime_backspace, view -> deleteCharacter());
        backspace.setText("⌫");
        backspace.setContentDescription(getString(R.string.ime_backspace));
        backspace.setLayoutParams(new LinearLayout.LayoutParams(dp(48), -1));
        backspace.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                deleteHeld = true;
                deleteRepeated = false;
                main.postDelayed(repeatDelete, ViewConfiguration.getLongPressTimeout());
                return false;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                boolean consumed = deleteRepeated;
                stopDeleteRepeat();
                view.setPressed(false);
                return consumed;
            }
            return false;
        });
        FrameLayout recordDock = new FrameLayout(this);
        dock.addView(recordDock, new LinearLayout.LayoutParams(0, -1, 2));
        microphone = new Button(this);
        microphone.setAllCaps(false);
        microphone.setTextSize(15);
        microphone.setOnClickListener(view -> toggleRecording());
        microphone.setOnTouchListener(this::handleMicrophoneTouch);
        FrameLayout.LayoutParams recordLayout = new FrameLayout.LayoutParams(-1, -1);
        recordLayout.setMargins(dp(4), dp(4), dp(4), dp(4));
        recordDock.addView(microphone, recordLayout);
        waveform = new AudioLevelWaveformView(this);
        waveform.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams waveformLayout = new FrameLayout.LayoutParams(-1, dp(16), Gravity.BOTTOM);
        waveformLayout.setMargins(dp(16), 0, dp(16), dp(8));
        recordDock.addView(waveform, waveformLayout);
        insert = button(dock, R.string.ime_insert_compact, view -> {
            if (sessions.snapshot().getTranscript().isEmpty() && resultCard == null) sendEnter();
            else insertTranscript();
        });
        styleButton(insert, R.color.ime_key_background, R.color.ime_accent_ink);
        cancel = button(dock, R.string.ime_cancel, view -> {
            if (sessions.snapshot().isActive()) cancelTurn(ImeSessionController.CancelReason.USER);
            else clearTranscript();
        });
        cancel.setText("✕");
        cancel.setLayoutParams(new LinearLayout.LayoutParams(dp(48), -1));
        render();
        panel.requestApplyInsets();
        return panel;
    }

    private LinearLayout row(LinearLayout panel) {
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        panel.addView(controls, new LinearLayout.LayoutParams(-1, dp(48)));
        return controls;
    }

    private Button button(LinearLayout controls, int label, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setPadding(dp(2), 0, dp(2), 0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setSingleLine(true);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        styleButton(button, R.color.ime_key_background, R.color.ime_text);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -1, 1);
        layout.setMargins(dp(2), dp(4), dp(2), dp(4));
        controls.addView(button, layout);
        return button;
    }

    private GradientDrawable face(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(getColor(color));
        background.setCornerRadius(dp(radius));
        return background;
    }

    private void styleButton(Button button, int background, int foreground) {
        long style = ((long) background << 32) | (foreground & 0xffffffffL);
        if (Long.valueOf(style).equals(button.getTag())) return;
        button.setTag(style);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.ime_overlay_line)),
                face(background, 8), null));
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{getColor(R.color.ime_disabled_text), getColor(foreground)}));
        button.setStateListAnimator(null);
        button.setElevation(0);
    }

    private void clearTranscript() {
        cancelTurn(ImeSessionController.CancelReason.USER);
        sessions.clear();
        resultCard = null;
        followUpCard = null;
        elapsed.setText("00:00");
        render();
    }

    private void renderAnswerCard() {
        answerCard.setVisibility(resultCard == null ? View.GONE : View.VISIBLE);
        preview.setVisibility(resultCard == null ? View.VISIBLE : View.GONE);
        if (resultCard == renderedCard) return;
        renderedCard = resultCard;
        conversationRows.removeAllViews();
        if (resultCard == null) return;
        for (dev.voxt.android.llm.ChatMessage message : resultCard.getConversation()) {
            if (message.getRole() == dev.voxt.android.llm.ChatRole.SYSTEM) continue;
            boolean user = message.getRole() == dev.voxt.android.llm.ChatRole.USER;
            String displayText = message.getContent();
            if (user) {
                try {
                    org.json.JSONObject prompt = new org.json.JSONObject(displayText);
                    displayText = prompt.has("instruction") ? prompt.getString("instruction") : prompt.getString("source");
                } catch (org.json.JSONException legacyText) {
                    displayText = message.getContent();
                }
            }
            TextView bubble = new TextView(this);
            bubble.setText(displayText);
            bubble.setContentDescription(getString(user ? R.string.ime_user : R.string.ime_assistant) + ": " + displayText);
            bubble.setTextColor(getColor(R.color.ime_overlay_text));
            bubble.setTextSize(14);
            bubble.setTextIsSelectable(true);
            bubble.setPadding(dp(10), dp(8), dp(10), dp(8));
            GradientDrawable background = face(R.color.ime_overlay_card, 12);
            background.setStroke(dp(1), getColor(R.color.ime_overlay_line));
            bubble.setBackground(background);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.gravity = user ? Gravity.END : Gravity.START;
            layout.setMargins(dp(user ? 32 : 8), dp(4), dp(user ? 8 : 32), dp(4));
            conversationRows.addView(bubble, layout);
        }
        conversationScroll.post(() -> conversationScroll.fullScroll(View.FOCUS_DOWN));
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override
    public void onStartInput(EditorInfo editor, boolean restarting) {
        cancelTurn(ImeSessionController.CancelReason.FIELD_CHANGED);
        editorGeneration++;
        selectionStart = editor == null ? -1 : editor.initialSelStart;
        selectionEnd = editor == null ? -1 : editor.initialSelEnd;
        super.onStartInput(editor, restarting);
        render();
    }

    @Override
    public void onStartInputView(EditorInfo editor, boolean restarting) {
        super.onStartInputView(editor, restarting);
        inputVisible = true;
        autoInsert = preferences.getAutoInsert();
        holdToTalk = preferences.getHoldToTalk();
        if (FieldGuard.canRecord(editor) && !sessions.snapshot().getHasRecovery() && !sessions.snapshot().isActive()) {
            String retryId = container.getUiBinding().consumeAudioRetry();
            if (retryId != null) prepareCachedRetry(retryId);
        }
        render();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        inputVisible = false;
        cancelTurn(ImeSessionController.CancelReason.KEYBOARD_HIDDEN);
        super.onFinishInputView(finishingInput);
    }

    @Override
    public void onWindowHidden() {
        inputVisible = false;
        cancelTurn(ImeSessionController.CancelReason.KEYBOARD_HIDDEN);
        super.onWindowHidden();
    }

    @Override
    public void onFinishInput() {
        inputVisible = false;
        cancelTurn(ImeSessionController.CancelReason.FIELD_CHANGED);
        super.onFinishInput();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (recognizers != null && level >= TRIM_MEMORY_RUNNING_LOW) {
            cancelTurn(ImeSessionController.CancelReason.MEMORY_PRESSURE);
            recognizers.trimMemory();
        }
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        cancelTurn(ImeSessionController.CancelReason.DESTROYED);
        streaming.close();
        aiWorker.shutdown();
        sessions.clear();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void cancelTurn(ImeSessionController.CancelReason reason) {
        if (aiCancellation != null) aiCancellation.cancel();
        boolean interrupted = sessions.snapshot().isActive() && reason == ImeSessionController.CancelReason.AUDIO_FOCUS;
        if (interrupted) persistFailure("MIC_UNAVAILABLE");
        long cancelledId = sessions.cancel(reason);
        if (followUpCard != null) {
            sessions.recoverText(sessions.snapshot().getSessionId(), followUpCard.getText());
            resultCard = followUpCard;
            followUpCard = null;
        }
        if (streaming != null) streaming.cancel(cancelledId);
        if (audioFocus != null) audioFocus.abandon();
        stopDeleteRepeat();
        slideCancelled = false;
        render();
    }

    private void toggleRecording() {
        if (touchClick) return;
        ImeSessionController.Snapshot snapshot = sessions.snapshot();
        if (snapshot.getState() == ImeSessionController.State.Recording) {
            sessions.stopRecording(snapshot.getSessionId());
            streaming.stop(snapshot.getSessionId());
            audioFocus.abandon();
            render();
        } else if (!snapshot.isActive() && !snapshot.getHasRecovery() && FieldGuard.canRecord(getCurrentInputEditorInfo())) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                startActivity(new Intent(this, dev.voxt.android.ui.VoxtMainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("request_microphone", true));
                return;
            }
            captureEditor();
            long sessionId = sessions.startRecording();
            elapsed.setText("00:00");
            if (!audioFocus.request(sessionId)) {
                sessions.fail(sessionId, ImeSessionController.Failure.AUDIO_FOCUS);
                persistFailure("MIC_UNAVAILABLE");
                if (followUpCard != null) {
                    sessions.recoverText(sessionId, followUpCard.getText());
                    resultCard = followUpCard;
                    followUpCard = null;
                }
                audioFocus.abandon();
            } else {
                streaming.start(sessionId);
            }
            render();
        }
    }

    private boolean handleMicrophoneTouch(View view, MotionEvent event) {
        if (!holdToTalk) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchStartY = event.getY();
                slideCancelled = false;
                if (sessions.snapshot().getState() != ImeSessionController.State.Recording) toggleRecording();
                view.setPressed(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                slideCancelled = touchStartY - event.getY() > dp(48);
                render();
                return true;
            case MotionEvent.ACTION_UP:
                if (slideCancelled) cancelTurn(ImeSessionController.CancelReason.USER);
                else if (sessions.snapshot().getState() == ImeSessionController.State.Recording) toggleRecording();
                view.setPressed(false);
                touchClick = true;
                view.performClick();
                touchClick = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                cancelTurn(ImeSessionController.CancelReason.USER);
                view.setPressed(false);
                return true;
            default:
                return true;
        }
    }

    private void insertTranscript() {
        if (resultCard != null) { applyResult(ResultCardAction.APPEND); return; }
        ImeSessionController.Snapshot snapshot = sessions.snapshot();
        if (snapshot.isActive() || snapshot.getTranscript().isEmpty()) return;
        InputConnection connection = getCurrentInputConnection();
        boolean accepted = false;
        if (FieldGuard.canInsert(getCurrentInputEditorInfo(), connection)) {
            try { accepted = connection.commitText(snapshot.getTranscript(), 1); }
            catch (RuntimeException error) { android.util.Log.w("Voxt", "Editor rejected insertion", error); }
        }
        sessions.delivered(snapshot.getSessionId(), accepted);
        render();
    }

    private void retryTranscript() {
        ImeSessionController.Snapshot snapshot = sessions.snapshot();
        if (snapshot.isActive() || !FieldGuard.canRecord(getCurrentInputEditorInfo())) return;
        if (snapshot.getFailure() == ImeSessionController.Failure.INSERT) {
            insertTranscript();
        } else if (snapshot.getSampleCount() > 0) {
            captureEditor();
            long sessionId = sessions.retry();
            streaming.retry(sessionId, sessions.audioForRetry());
            render();
        }
    }

    private void copyTranscript() {
        String text = resultCard == null ? sessions.snapshot().getTranscript() : resultCard.getText();
        if (!text.isEmpty()) {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text));
            status.setText(R.string.ime_copied);
        }
    }

    private void deleteCharacter() {
        InputConnection connection = getCurrentInputConnection();
        if (!FieldGuard.canInsert(getCurrentInputEditorInfo(), connection)) return;
        CharSequence selection = connection.getSelectedText(0);
        if (selection != null && selection.length() > 0) connection.commitText("", 1);
        else if (!connection.deleteSurroundingTextInCodePoints(1, 0)) {
            connection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
            connection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL));
        }
    }

    private final Runnable repeatDelete = new Runnable() {
        @Override public void run() {
            if (deleteHeld) {
                deleteRepeated = true;
                deleteCharacter();
                main.postDelayed(this, 70L);
            }
        }
    };

    private void stopDeleteRepeat() { deleteHeld = false; main.removeCallbacks(repeatDelete); }

    private void sendEnter() {
        InputConnection connection = getCurrentInputConnection();
        EditorInfo editor = getCurrentInputEditorInfo();
        if (!FieldGuard.canInsert(editor, connection)) return;
        int action = editor.imeOptions & EditorInfo.IME_MASK_ACTION;
        if ((editor.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0
                && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            connection.performEditorAction(action);
        } else connection.commitText("\n", 1);
    }

    private void render() {
        if (preview == null || destroyed) return;
        ImeSessionController.Snapshot snapshot = sessions.snapshot();
        boolean recordAllowed = FieldGuard.canRecord(getCurrentInputEditorInfo());
        boolean insertAllowed = FieldGuard.canInsert(getCurrentInputEditorInfo(), getCurrentInputConnection());
        boolean recording = snapshot.getState() == ImeSessionController.State.Recording;
        boolean hasText = !snapshot.getTranscript().isEmpty();
        if (!preview.getText().toString().equals(snapshot.getTranscript())) preview.setText(snapshot.getTranscript());
        int message = R.string.ready;
        if (getCurrentInputEditorInfo() == null) message = R.string.ime_no_editor;
        else if (!recordAllowed) message = R.string.protected_field;
        else if (slideCancelled && recording) message = R.string.ime_release_cancel;
        else if (recording) message = holdToTalk ? R.string.ime_slide_cancel : R.string.listening;
        else if (snapshot.getState() == ImeSessionController.State.Recognizing) message = R.string.decoding;
        else if (snapshot.getFailure() == ImeSessionController.Failure.INSERT) message = R.string.insert_failed;
        else if (snapshot.getFailure() == ImeSessionController.Failure.NO_SPEECH) message = R.string.empty;
        else if (snapshot.getFailure() == ImeSessionController.Failure.AUDIO_FOCUS) message = R.string.ime_audio_focus;
        else if (snapshot.getState() == ImeSessionController.State.Failed) message = R.string.failed;
        else if (snapshot.getHasRecovery()) message = R.string.ime_recovered;
        if (recordAllowed && !insertAllowed && !snapshot.isActive()
                && snapshot.getFailure() == ImeSessionController.Failure.NONE) message = R.string.ime_copy_only;
        if (aiFallback && !snapshot.isActive() && hasText) message = R.string.ime_ai_fallback;
        status.setText(message);
        microphone.setText(recording ? R.string.ime_stop_compact : holdToTalk ? R.string.ime_hold : R.string.ime_start_compact);
        microphone.setPadding(0, 0, 0, recording ? dp(16) : 0);
        styleButton(microphone, recording ? R.color.ime_key_background : R.color.ime_record,
                recording ? R.color.ime_record : R.color.ime_on_record);
        waveform.setVisibility(recording ? View.VISIBLE : View.GONE);
        microphone.setEnabled(preferences != null && recordAllowed && (recording || (!snapshot.isActive() && !snapshot.getHasRecovery())));
        insert.setEnabled(insertAllowed && (!hasText || !snapshot.isActive()));
        copy.setEnabled(hasText);
        retry.setEnabled(recordAllowed && !snapshot.isActive() && (snapshot.getSampleCount() > 0 || snapshot.getFailure() == ImeSessionController.Failure.INSERT));
        cancel.setEnabled(snapshot.isActive() || snapshot.getHasRecovery() || resultCard != null);
        cancel.setContentDescription(getString(snapshot.isActive() ? R.string.ime_cancel : R.string.ime_clear));
        recoveryControls.setVisibility(snapshot.getHasRecovery() && !snapshot.isActive() && resultCard == null ? View.VISIBLE : View.GONE);
        clear.setEnabled(snapshot.getHasRecovery() || snapshot.isActive());
        backspace.setEnabled(insertAllowed);
        EditorInfo editor = getCurrentInputEditorInfo();
        int enterLabel = editor != null && (editor.imeOptions & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_SEND
                ? R.string.ime_send : R.string.ime_enter;
        AiMode[] modes = {AiMode.TRANSCRIBE_POLISH, AiMode.TRANSLATE, AiMode.REWRITE};
        for (int index = 0; index < modeButtons.length; index++) {
            modeButtons[index].setEnabled(!snapshot.isActive() && !snapshot.getHasRecovery());
            modeButtons[index].setSelected(mode == modes[index]);
            styleButton(modeButtons[index], mode == modes[index] ? R.color.ime_pressed : R.color.ime_key_background, R.color.ime_text);
        }
        languageButton.setText(container.getLlmSettings().load().getTargetLanguage());
        languageButton.setEnabled(!snapshot.isActive() && !snapshot.getHasRecovery() && mode == AiMode.TRANSLATE);
        languageButton.setContentDescription(getString(R.string.ime_language) + ": " + languageButton.getText());
        replaceButton.setEnabled(resultCard != null && resultCard.getActions().contains(ResultCardAction.REPLACE) && !snapshot.isActive());
        followUpButton.setEnabled(resultCard != null && !snapshot.isActive());
        answerCopy.setEnabled(resultCard != null && !snapshot.isActive());
        insert.setText(resultCard != null ? R.string.ime_append : hasText ? R.string.ime_insert_compact : enterLabel);
        renderAnswerCard();
        waveform.setRecording(recording);
    }

    @Override public void onUpdateSelection(int oldStart, int oldEnd, int newStart, int newEnd, int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldStart, oldEnd, newStart, newEnd, candidatesStart, candidatesEnd);
        selectionStart = newStart;
        selectionEnd = newEnd;
    }

    private EditorSelection currentEditor() {
        InputConnection connection = getCurrentInputConnection();
        CharSequence selection = connection == null ? null : connection.getSelectedText(0);
        return new EditorSelection(editorGeneration, selectionStart, selectionEnd, selection == null ? null : selection.toString());
    }

    private void captureEditor() {
        expectedEditor = currentEditor();
        selectedText = expectedEditor.getText();
        previousTurns = java.util.Collections.emptyList();
        targetPackage = getCurrentInputEditorInfo() == null ? null : getCurrentInputEditorInfo().packageName;
        turnMode = followUpCard == null ? mode : AiMode.REWRITE;
        turnConfig = container.getLlmSettings().load();
        turnAiEnabled = container.getLlmSettings().getEnabled();
        resultCard = null;
        aiFallback = false;
    }

    private void applyResult(ResultCardAction action) {
        if (resultCard == null || sessions.snapshot().isActive() || expectedEditor == null) return;
        InputConnection connection = getCurrentInputConnection();
        if (action != ResultCardAction.COPY && !FieldGuard.canInsert(getCurrentInputEditorInfo(), connection)) return;
        boolean accepted;
        try {
            accepted = ResultCardDelivery.apply(resultCard, action, expectedEditor, currentEditor(), new ResultEditor() {
                @Override public boolean replace(String text) { return connection.commitText(text, 1); }
                @Override public boolean append(String text, int position) {
                    connection.beginBatchEdit();
                    try { return connection.setSelection(position, position) && connection.commitText(text, 1); }
                    finally { connection.endBatchEdit(); }
                }
                @Override public void copy(String text) {
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text));
                }
                @Override public void followUp() {
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        startActivity(new Intent(DictationService.this, dev.voxt.android.ui.VoxtMainActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("request_microphone", true));
                        return;
                    }
                    followUpCard = resultCard;
                    sessions.clear();
                    resultCard = null;
                    toggleRecording();
                }
            });
        } catch (RuntimeException error) { accepted = false; }
        if (accepted && (action == ResultCardAction.REPLACE || action == ResultCardAction.APPEND)) {
            sessions.delivered(sessions.snapshot().getSessionId(), true);
            resultCard = null;
        }
        render();
        if (!accepted) status.setText(R.string.ime_selection_changed);
    }

    private void persistFailure(String code) {
        AiInput failed = new AiInput(turnMode, sessions.snapshot().getTranscript(), selectedText, previousTurns, targetPackage);
        java.util.List<short[]> audio = sessions.audioForRetry();
        LlmEndpointConfig config = turnConfig;
        if (config != null && !aiWorker.isShutdown()) aiWorker.execute(() -> container.getPipeline().asrFailed(failed, config, audio, code));
    }

    private void prepareCachedRetry(String historyId) {
        final long generation = editorGeneration;
        aiWorker.execute(() -> {
            try {
                dev.voxt.android.history.HistoryRecord record = container.getHistory().get(historyId);
                if (record == null || record.getCachedAudioPath() == null) throw new java.io.IOException("AUDIO_RETRY_FAILED");
                dev.voxt.android.history.HistoryRetryInput retryInput = container.getHistory().buildRetryInput(historyId,
                        dev.voxt.android.history.RetryKind.RETRANSCRIBE_AUDIO);
                java.io.File file = new java.io.File(record.getCachedAudioPath()).getCanonicalFile();
                java.io.File root = new java.io.File(getCacheDir(), "voxt_audio").getCanonicalFile();
                if (!file.getPath().startsWith(root.getPath() + java.io.File.separator) || !file.getName().endsWith(".pcm")
                        || file.length() == 0 || file.length() > 100L * 1024 * 1024 || file.length() % 2 != 0) throw new java.io.IOException("AUDIO_RETRY_FAILED");
                byte[] bytes = java.nio.file.Files.readAllBytes(file.toPath());
                short[] audio = new short[bytes.length / 2];
                for (int index = 0; index < audio.length; index++) audio[index] = (short) ((bytes[index * 2] & 255) | (bytes[index * 2 + 1] << 8));
                main.post(() -> {
                    if (destroyed || !inputVisible || generation != editorGeneration || !FieldGuard.canRecord(getCurrentInputEditorInfo())
                            || sessions.snapshot().getHasRecovery() || sessions.snapshot().isActive()) return;
                    captureEditor();
                    turnMode = record.getMode();
                    selectedText = record.getSelectedText();
                    previousTurns = record.getPreviousTurns();
                    turnConfig = retryInput.configuration(turnConfig);
                    sessions.loadAudioForRetry(java.util.Collections.singletonList(audio));
                    long sessionId = sessions.retry();
                    streaming.retry(sessionId, sessions.audioForRetry());
                    render();
                });
            } catch (java.io.IOException | IllegalArgumentException error) { container.getUiBinding().reportError("AUDIO_RETRY_FAILED"); }
        });
    }

    @Override public void onAudio(long sessionId, short[] samples) { sessions.appendAudio(sessionId, samples); }
    @Override public void onLevel(long sessionId, float amplitude, long elapsedMillis) {
        main.post(() -> {
            if (!destroyed && sessions.snapshot().getSessionId() == sessionId && waveform != null) {
                waveform.setLevel(amplitude, elapsedMillis);
                elapsed.setText(String.format(java.util.Locale.ROOT, "%02d:%02d", elapsedMillis / 60_000, elapsedMillis / 1000 % 60));
            }
        });
    }
    @Override public void onPartial(long sessionId, String text) {
        main.post(() -> { if (!destroyed && sessions.partial(sessionId, text)) render(); });
    }
    @Override public void onFinal(long sessionId, String text) {
        main.post(() -> {
            if (destroyed || sessions.snapshot().getSessionId() != sessionId || !sessions.snapshot().isActive()) return;
            audioFocus.abandon();
            sessions.stopRecording(sessionId);
            sessions.partial(sessionId, text);
            CancellationToken cancellation = new CancellationToken();
            aiCancellation = cancellation;
            AiInput input = new AiInput(turnMode, text, selectedText, previousTurns, targetPackage);
            LlmEndpointConfig config = turnConfig;
            boolean enabled = turnAiEnabled && container.getLlmSettings().getEnabled();
            ResultCardState previousCard = followUpCard;
            java.util.List<short[]> audio = sessions.audioForRetry();
            aiWorker.execute(() -> {
                AiTurnResult result = container.getPipeline().execute(input, config, enabled,
                        container.networkAvailable(), audio, cancellation, previousCard);
                main.post(() -> {
                    if (destroyed || cancellation.isCancelled() || sessions.snapshot().getSessionId() != sessionId) return;
                    resultCard = result.getResultCard();
                    aiFallback = result.getError() != null;
                    followUpCard = null;
                    if (sessions.complete(sessionId, result.getOutputText())) {
                        render();
                        if (autoInsert && resultCard == null && inputVisible && sessions.snapshot().getState() == ImeSessionController.State.Ready) insertTranscript();
                    }
                });
            });
            render();
        });
    }
    @Override public void onError(long sessionId) {
        main.post(() -> {
            if (!destroyed && sessions.fail(sessionId, ImeSessionController.Failure.ASR)) {
                audioFocus.abandon();
                persistFailure("ASR_FAILED");
                if (followUpCard != null) {
                    sessions.recoverText(sessionId, followUpCard.getText());
                    resultCard = followUpCard;
                    followUpCard = null;
                }
                render();
            }
        });
    }
    @Override public void onInterrupted(long sessionId) {
        main.post(() -> {
            if (!destroyed && sessions.snapshot().getSessionId() == sessionId) cancelTurn(ImeSessionController.CancelReason.AUDIO_FOCUS);
        });
    }
}
