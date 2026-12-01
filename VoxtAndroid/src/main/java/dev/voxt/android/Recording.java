package dev.voxt.android;

import android.annotation.SuppressLint;
import android.content.res.AssetManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;


final class Recording {
    private static final int SAMPLE_RATE_HZ = 16000;
    private static final int MAX_DURATION_SECONDS = 30;
    private final AssetManager assets;
    private volatile boolean stopped;

    Recording(AssetManager assets) {
        this.assets = assets;
    }

    void stop() {
        stopped = true;
    }

    @SuppressLint("MissingPermission")
    String transcribe() {
        if (stopped) {
            return "";
        }

        int minimumBufferBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minimumBufferBytes <= 0) {
            throw new IllegalStateException("Unsupported microphone format");
        }

        short[] buffer = new short[SAMPLE_RATE_HZ / 10];
        short[] recording = new short[SAMPLE_RATE_HZ * MAX_DURATION_SECONDS];
        int sampleCount = 0;
        AudioRecord microphone = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minimumBufferBytes, buffer.length * Short.BYTES * 2));
        try {
            microphone.startRecording();
            while (!stopped && sampleCount < recording.length) {
                int samplesRead = microphone.read(buffer, 0,
                        Math.min(buffer.length, recording.length - sampleCount));
                if (samplesRead <= 0) {
                    throw new IllegalStateException("Microphone read failed: " + samplesRead);
                }
                System.arraycopy(buffer, 0, recording, sampleCount, samplesRead);
                sampleCount += samplesRead;
            }
        } finally {
            microphone.release();
        }
        if (sampleCount == 0) {
            return "";
        }

        OnlineRecognizerConfig config = new OnlineRecognizerConfig();
        config.getModelConfig().getZipformer2Ctc().setModel("model/model.int8.onnx");
        config.getModelConfig().setTokens("model/tokens.txt");
        config.getModelConfig().setNumThreads(2);
        config.setEnableEndpoint(false);
        OnlineRecognizer recognizer = new OnlineRecognizer(assets, config);
        try {
            OnlineStream stream = recognizer.createStream("");
            try {
                // A final chunk of silence gives the streaming encoder enough right context.
                float[] samples = new float[sampleCount + SAMPLE_RATE_HZ / 2];
                for (int i = 0; i < sampleCount; i++) {
                    samples[i] = recording[i] / 32768.0f;
                }
                stream.acceptWaveform(samples, SAMPLE_RATE_HZ);
                stream.inputFinished();
                while (recognizer.isReady(stream)) {
                    recognizer.decode(stream);
                }
                return recognizer.getResult(stream).getText().trim();
            } finally {
                stream.release();
            }
        } finally {
            recognizer.release();
        }
    }
}
