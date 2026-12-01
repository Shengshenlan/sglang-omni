# Voxt for Android prototype

This prototype for [SGLang Omni issue #4872](https://github.com/sgl-project/sglang-omni/issues/4872) provides a Mandarin voice input method for Android 9 or later. It records up to 30 seconds per turn, transcribes locally, and previews the result before committing it to the focused field. The APK bundles its speech model and requests microphone access. The model and runtime are fetched at build time.

## Build and try

Use JDK 17, Gradle 8.11.1, and the Android SDK platform 35. Run the following from this directory.

```sh
./prepare.sh
gradle assembleDebug
adb install -r build/outputs/apk/debug/VoxtAndroid-debug.apk
```

Open Voxt, grant microphone permission, and enable Voxt in system input settings. Focus a text field in an app or in the Voxt setup screen and select Voxt from the system keyboard picker. Tap **Record**, speak Mandarin, and tap **Stop**. Check that **Insert** writes the preview at the cursor, and use **Switch keyboard** to return to the previous keyboard. Repeat with the device offline. Changing focus or hiding the keyboard cancels the active turn.

The Android build is separate from the macOS Voxt build. The speech runtime is [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3), with the [Mandarin Zipformer CTC model](https://k2-fsa.github.io/sherpa/onnx/pretrained_models/small-online-models.html). See [NOTICE](NOTICE).
