package dev.voxt.android.ime

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

class ImeAudioFocus(context: Context, private val listener: Listener) {
    fun interface Listener {
        fun onLoss(sessionId: Long)
    }

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var focusRequest: AudioFocusRequest? = null
    private var stopWatchingMode: (() -> Unit)? = null

    fun request(sessionId: Long): Boolean {
        abandon()
        if (audioManager.mode != AudioManager.MODE_NORMAL) return false
        if (Build.VERSION.SDK_INT >= 31) {
            val modeListener = AudioManager.OnModeChangedListener { mode ->
                if (mode != AudioManager.MODE_NORMAL) listener.onLoss(sessionId)
            }
            audioManager.addOnModeChangedListener({ task -> main.post(task) }, modeListener)
            stopWatchingMode = { audioManager.removeOnModeChangedListener(modeListener) }
        }
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change -> if (change < 0) listener.onLoss(sessionId) }, main)
            .build()
        focusRequest = request
        val granted = audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!granted) {
            audioManager.abandonAudioFocusRequest(request)
            focusRequest = null
            if (Build.VERSION.SDK_INT < 35) abandon()
        }
        // API 35 restricts playback focus to top apps/FGS; AudioRecord silencing still guards this IME's capture.
        return granted || Build.VERSION.SDK_INT >= 35
    }

    fun abandon() {
        stopWatchingMode?.invoke()
        stopWatchingMode = null
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }
}
