package dev.voxt.android.app

import android.content.Context
import dev.voxt.android.history.HistoryRetention

class AppPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("voxt_app", Context.MODE_PRIVATE)
    var sampleDictationCompleted: Boolean
        get() = preferences.getBoolean("sample_completed", false)
        set(value) { preferences.edit().putBoolean("sample_completed", value).apply() }
    var saveHistory: Boolean
        get() = preferences.getBoolean("save_history", true)
        set(value) { preferences.edit().putBoolean("save_history", value).apply() }
    var saveAudio: Boolean
        get() = preferences.getBoolean("save_audio", false)
        set(value) { preferences.edit().putBoolean("save_audio", value).apply() }
    var retentionDays: Int
        get() = preferences.getInt("retention_days", 30)
        set(value) { require(value in 1..365); preferences.edit().putInt("retention_days", value).apply() }
    fun retention(): HistoryRetention = HistoryRetention(maxAgeDays = retentionDays,
        audioMaxBytes = if (saveAudio && saveHistory) 100L * 1024 * 1024 else 0)
}
