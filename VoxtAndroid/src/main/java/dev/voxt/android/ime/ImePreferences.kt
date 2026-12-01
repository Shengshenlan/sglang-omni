package dev.voxt.android.ime

import android.content.Context

class ImePreferences(context: Context) {
    private val preferences = context.getSharedPreferences("voxt_ime", Context.MODE_PRIVATE)

    var autoInsert: Boolean
        get() = preferences.getBoolean("auto_insert", false)
        set(value) { preferences.edit().putBoolean("auto_insert", value).apply() }

    var holdToTalk: Boolean
        get() = preferences.getBoolean("hold_to_talk", false)
        set(value) { preferences.edit().putBoolean("hold_to_talk", value).apply() }

    var idleUnloadTimeoutMillis: Long
        get() = preferences.getLong("idle_unload_millis", 180_000L).coerceIn(120_000L, 300_000L)
        set(value) {
            preferences.edit().putLong("idle_unload_millis", value.coerceIn(120_000L, 300_000L)).apply()
        }
}
