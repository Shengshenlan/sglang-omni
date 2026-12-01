package dev.voxt.android.ui

import android.app.Application
import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import dev.voxt.android.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VoxtTokensTest {
    @Test fun appAndImeShareAudioSmithTokensInBothAppearances() {
        val application = RuntimeEnvironment.getApplication()
        listOf(false to LightVoxtTokens, true to DarkVoxtTokens).forEach { (dark, tokens) ->
            val configuration = Configuration(application.resources.configuration)
            configuration.uiMode = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            val context = application.createConfigurationContext(configuration)
            val resources = listOf(
                R.color.ime_background to tokens.bg, R.color.ime_key_background to tokens.subtle,
                R.color.ime_hover to tokens.hover, R.color.ime_pressed to tokens.pressed,
                R.color.ime_line to tokens.line, R.color.ime_text to tokens.text,
                R.color.ime_secondary_text to tokens.text2, R.color.ime_disabled_text to tokens.text3,
                R.color.ime_ink to tokens.ink, R.color.ime_on_ink to tokens.onInk,
                R.color.ime_accent to tokens.accent, R.color.ime_accent_ink to tokens.accentInk,
                R.color.ime_record to tokens.record, R.color.ime_overlay_face to tokens.overlayFace,
                R.color.ime_overlay_card to tokens.overlayCard, R.color.ime_overlay_line to tokens.overlayLine,
            )
            resources.forEach { (resource, color) -> assertEquals("$resource dark=$dark", color.toArgb(), context.getColor(resource)) }
            assertEquals(tokens.subtle, tokens.sidebar)
            assertEquals(8.dp, tokens.controlRadius)
            assertEquals(12.dp, tokens.cardRadius)
            assertEquals(1.dp, tokens.hairline)
        }
    }

    @Test fun primaryAndStateColorsMatchMacSpecification() {
        assertEquals(Color(0xFF111111), LightVoxtTokens.ink)
        assertEquals(Color(0xFFF2F2F2), DarkVoxtTokens.ink)
        assertEquals(Color(0xFF0D9384), LightVoxtTokens.accent)
        assertEquals(Color(0xFF2BB3A3), DarkVoxtTokens.accent)
        assertEquals(Color(0xFFEB5230), LightVoxtTokens.record)
        assertEquals(Color(0xFFFF6B47), DarkVoxtTokens.record)
        assertEquals(Color(0xFF16161A), LightVoxtTokens.overlayFace)
        assertEquals(Color(0xFF16161A), DarkVoxtTokens.overlayFace)
    }
}
