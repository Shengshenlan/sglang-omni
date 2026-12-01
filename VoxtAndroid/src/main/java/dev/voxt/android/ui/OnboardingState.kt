package dev.voxt.android.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.inputmethod.InputMethodManager

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

data class OnboardingState(
    val microphoneGranted: Boolean = false,
    val imeEnabled: Boolean = false,
    val imeSelected: Boolean = false,
    val sampleDictationCompleted: Boolean = false,
) {
    val trialComplete: Boolean get() = imeSelected && sampleDictationCompleted
    val completedSteps: Int get() = listOf(microphoneGranted, imeEnabled, trialComplete).count { it }
}

object OnboardingStatusChecker {
    fun check(context: Context, sampleDictationCompleted: Boolean, imeServiceClass: String = "dev.voxt.android.DictationService"): OnboardingState {
        val expected = ComponentName(context.packageName, imeServiceClass)
        val inputMethods = context.getSystemService(InputMethodManager::class.java)
        val selected = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        return OnboardingState(
            microphoneGranted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            imeEnabled = inputMethods.enabledInputMethodList.any { ComponentName(it.packageName, it.serviceName) == expected },
            imeSelected = selected?.let { ComponentName.unflattenFromString(it) } == expected,
            sampleDictationCompleted = sampleDictationCompleted,
        )
    }
}

@Composable
fun rememberOnboardingState(sampleDictationCompleted: Boolean, refreshToken: Int = 0): OnboardingState {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var state by remember(context, sampleDictationCompleted, refreshToken) {
        mutableStateOf(OnboardingStatusChecker.check(context, sampleDictationCompleted))
    }
    DisposableEffect(lifecycle, context, sampleDictationCompleted, refreshToken) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) state = OnboardingStatusChecker.check(context, sampleDictationCompleted)
        }
        val settingsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                state = OnboardingStatusChecker.check(context, sampleDictationCompleted)
            }
        }
        context.contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, settingsObserver)
        context.contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_INPUT_METHODS), false, settingsObserver)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            context.contentResolver.unregisterContentObserver(settingsObserver)
        }
    }
    return state
}
