package dev.voxt.android;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

public final class SetupActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int inset = Math.round(20 * getResources().getDisplayMetrics().density);
        content.setPadding(inset, inset, inset, inset);
        content.setFocusableInTouchMode(true);
        content.setFitsSystemWindows(true);

        Button microphone = new Button(this);
        microphone.setText(R.string.allow_mic);
        microphone.setOnClickListener(view -> {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            }
        });
        content.addView(microphone);

        Button enable = new Button(this);
        enable.setText(R.string.enable_ime);
        enable.setOnClickListener(view ->
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        content.addView(enable);

        Button picker = new Button(this);
        picker.setText(R.string.pick_ime);
        picker.setOnClickListener(view ->
                getSystemService(InputMethodManager.class).showInputMethodPicker());
        content.addView(picker);

        EditText editor = new EditText(this);
        editor.setHint(R.string.try_here);
        content.addView(editor);
        setContentView(content);
        content.requestFocus();
        if (getIntent().getBooleanExtra("request_microphone", false)) {
            microphone.performClick();
        }
    }
}
