package dev.voxt.android;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class DictationService extends InputMethodService {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Recording recording;
    private boolean protectedField;
    private String transcript = "";
    private TextView preview;
    private Button microphone;
    private Button insert;

    @Override
    public View onCreateInputView() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(12 * getResources().getDisplayMetrics().density);
        panel.setPadding(padding, padding, padding, padding);
        panel.setBackgroundColor(0xfff5f6f9);

        preview = new TextView(this);
        preview.setTextColor(0xff20232b);
        preview.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        preview.setLines(3);
        preview.setMovementMethod(android.text.method.ScrollingMovementMethod.getInstance());
        panel.addView(preview);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        panel.addView(controls);
        microphone = new Button(this);
        microphone.setOnClickListener(view -> toggleRecording());
        controls.addView(microphone, new LinearLayout.LayoutParams(0, -2, 1));
        insert = new Button(this);
        insert.setText(R.string.insert);
        insert.setOnClickListener(view -> {
            InputConnection connection = getCurrentInputConnection();
            if (connection != null && !transcript.isEmpty() && !protectedField
                    && connection.commitText(transcript, 1)) {
                resetPanel();
            } else {
                preview.setText(R.string.insert_failed);
            }
        });
        controls.addView(insert, new LinearLayout.LayoutParams(0, -2, 1));
        Button keyboard = new Button(this);
        keyboard.setText(R.string.previous);
        keyboard.setOnClickListener(view -> {
            if (!switchToPreviousInputMethod()) {
                getSystemService(InputMethodManager.class).showInputMethodPicker();
            }
        });
        controls.addView(keyboard, new LinearLayout.LayoutParams(0, -2, 1));
        resetPanel();
        return panel;
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public void onStartInput(EditorInfo editor, boolean restarting) {
        super.onStartInput(editor, restarting);
        int fieldType = editor.inputType & (InputType.TYPE_MASK_CLASS | InputType.TYPE_MASK_VARIATION);
        protectedField = fieldType == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
                || fieldType == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                || fieldType == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                || fieldType == (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        resetPanel();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        resetPanel();
        super.onFinishInputView(finishingInput);
    }

    @Override
    public void onFinishInput() {
        resetPanel();
        super.onFinishInput();
    }

    @Override
    public void onDestroy() {
        resetPanel();
        worker.shutdown();
        super.onDestroy();
    }

    private void resetPanel() {
        if (recording != null) {
            recording.stop();
            recording = null;
        }
        transcript = "";
        if (preview != null) {
            preview.setText(protectedField ? R.string.protected_field : R.string.ready);
            microphone.setText(R.string.start);
            microphone.setEnabled(!protectedField);
            insert.setEnabled(false);
        }
    }

    private void toggleRecording() {
        if (protectedField) {
            return;
        }
        if (recording != null) {
            recording.stop();
            microphone.setEnabled(false);
            preview.setText(R.string.decoding);
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(new Intent(this, SetupActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("request_microphone", true));
            return;
        }

        transcript = "";
        insert.setEnabled(false);
        preview.setText(R.string.listening);
        microphone.setText(R.string.stop);
        Recording session = new Recording(getAssets());
        recording = session;
        worker.execute(() -> {
            String result = null;
            try {
                result = session.transcribe();
            } catch (RuntimeException | LinkageError error) {
                android.util.Log.w("Voxt", "Offline transcription failed", error);
            }
            String finalResult = result;
            main.post(() -> {
                if (recording != session) {
                    return;
                }
                recording = null;
                microphone.setEnabled(true);
                microphone.setText(R.string.start);
                if (finalResult == null || finalResult.isEmpty()) {
                    preview.setText(finalResult == null ? R.string.failed : R.string.empty);
                    return;
                }
                transcript = finalResult;
                preview.scrollTo(0, 0);
                preview.setText(finalResult);
                insert.setEnabled(true);
            });
        });
    }
}
