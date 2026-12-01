package dev.voxt.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HomeScreen(state: VoxtUiState, onAction: (VoxtAction) -> Unit) {
    var trialText by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val tokens = LocalVoxtTokens.current
    val completed = listOf(state.onboarding.microphoneGranted, state.onboarding.imeEnabled, state.onboarding.trialComplete)
    val nextStep = completed.indexOfFirst { !it }
    val today = LocalDate.now()
    val recentToday = state.recentHistory.mapNotNull { entry ->
        val time = runCatching { Instant.parse(entry.timeLabel).atZone(ZoneId.systemDefault()) }.getOrNull()
        if (time != null && time.toLocalDate() == today) entry to time.format(DateTimeFormatter.ofPattern("HH:mm")) else null
    }
    ScreenList {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("随处说，随处写", modifier = Modifier.weight(1f))
                TextButton(onClick = { onAction(VoxtAction.OpenImeSettings) }) { Text("设置引导 ›") }
            }
        }
        item {
            SectionCard(if (nextStep < 0) "已准备就绪" else "还差 ${3 - state.onboarding.completedSteps} 步") {
                listOf("麦克风" to "授权录音，开始离线听写", "启用 Voxt" to "在系统设置中启用输入法", "切换并试说" to "选择 Voxt，完成一次听写").forEachIndexed { index, step ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            modifier = Modifier.size(26.dp), shape = CircleShape,
                            color = if (index == nextStep) tokens.ink else tokens.bg,
                            border = if (index != nextStep && !completed[index]) BorderStroke(tokens.hairline, tokens.line) else null,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(if (completed[index]) "✓" else "${index + 1}",
                                    color = if (completed[index]) tokens.accentInk else if (index == nextStep) tokens.onInk else tokens.text2)
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(step.first)
                            Text(step.second, color = tokens.text2, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = {
                            onAction(when (index) {
                                0 -> VoxtAction.RequestMicrophone
                                1 -> VoxtAction.OpenImeSettings
                                else -> VoxtAction.PickKeyboard
                            })
                        }) { Text(if (completed[index]) "查看 ›" else "设置 ›") }
                    }
                }
            }
        }
        item {
            SectionCard("试一试") {
                Text(state.status, color = tokens.text2)
                OutlinedTextField(
                    value = trialText, onValueChange = { trialText = it }, label = { Text("快速试说") },
                    supportingText = { Text("在 Voxt 键盘中点开始，结果会插入这里。") },
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester), minLines = 2,
                )
                InkButton(onClick = {
                    focusRequester.requestFocus()
                    if (!state.onboarding.microphoneGranted) onAction(VoxtAction.RequestMicrophone)
                    else if (!state.onboarding.imeEnabled) onAction(VoxtAction.OpenImeSettings)
                    else if (!state.onboarding.imeSelected) onAction(VoxtAction.PickKeyboard)
                    else keyboard?.show()
                }, record = true) { Text("开始") }
                Text(state.models.models.filter { it.active }.joinToString(" · ") { it.spec.displayName }.ifBlank { "内置模型初始化中" },
                    color = tokens.text2, style = MaterialTheme.typography.bodySmall)
                if (!state.repositoriesConnected) Text("功能服务尚未接入；可先完成系统权限设置。", color = tokens.text2)
            }
        }
        item {
            SectionCard("今天") {
                if (recentToday.isEmpty()) Text(if (state.privacy.saveHistory) "今天还没有听写记录。" else "历史保存已关闭，可在设置中开启。", color = tokens.text2)
                recentToday.take(3).forEachIndexed { index, (entry, timeLabel) ->
                    if (index > 0) HorizontalDivider()
                    Text(timeLabel, color = tokens.text2, style = MaterialTheme.typography.bodySmall)
                    Text(entry.result.ifBlank { entry.original })
                }
            }
        }
    }
}
