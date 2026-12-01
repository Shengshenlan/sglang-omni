package dev.voxt.android

import android.app.Application
import dev.voxt.android.app.VoxtAppContainer
import dev.voxt.android.ui.VoxtUiBinding
import dev.voxt.android.ui.VoxtUiOwner

class VoxtApplication : Application(), VoxtUiOwner {
    val container: VoxtAppContainer by lazy { VoxtAppContainer(this) }
    override val voxtUiBinding: VoxtUiBinding get() = container.uiBinding
    override fun onCreate() {
        super.onCreate()
        container
    }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) container.recognizers.trimMemory()
    }
}
