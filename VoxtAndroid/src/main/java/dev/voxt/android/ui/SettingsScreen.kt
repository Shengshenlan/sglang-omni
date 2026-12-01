package dev.voxt.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen(privacy: PrivacyUiState, enabled: Boolean, onAction: (VoxtAction) -> Unit, transcriptionOnly: Boolean = false) {
    var clearConfirmation by remember { mutableStateOf(false) }
    val tokens = LocalVoxtTokens.current
    ScreenList {
        item {
            SectionCard("键盘") {
                ToggleRow("自动插入听写结果", privacy.autoInsert, enabled) { onAction(VoxtAction.SetAutoInsert(it)) }
                Text("录音方式")
                Row(Modifier.fillMaxWidth().background(tokens.subtle, RoundedCornerShape(tokens.controlRadius)),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(false to "点按", true to "长按").forEach { (hold, label) ->
                        TextButton(onClick = { onAction(VoxtAction.SetHoldToTalk(hold)) }, enabled = enabled,
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(tokens.controlRadius),
                            colors = ButtonDefaults.textButtonColors(contentColor = tokens.text,
                                containerColor = if (privacy.holdToTalk == hold) tokens.pressed else tokens.subtle)) { Text(label) }
                    }
                }
                TextButton(onClick = { onAction(VoxtAction.SetIdleUnloadTimeout(if (privacy.idleUnloadTimeoutMillis >= 300_000) 120_000 else privacy.idleUnloadTimeoutMillis + 60_000)) }, enabled = enabled) {
                    Text("空闲卸载：${privacy.idleUnloadTimeoutMillis / 60_000} 分钟")
                }
            }
        }
        if (!transcriptionOnly) item {
            SectionCard("隐私") {
                ToggleRow("保存听写历史", privacy.saveHistory, enabled) { onAction(VoxtAction.SetSaveHistory(it)) }
                Text("关闭后不再保存新记录；已有记录可单独清除。", color = tokens.text2)
                ToggleRow("保存录音", privacy.saveAudio, enabled) { onAction(VoxtAction.SetSaveAudio(it)) }
                Text("仅保留处理失败的录音用于重试，最多 7 天 / 100 MiB。需同时保存历史。", color = tokens.text2)
                Text("日志和诊断始终排除语音原文、AI 回复、API Key 与请求头；历史保存开关不会改变此规则。")
                TextButton(onClick = { onAction(VoxtAction.SetRetentionDays(if (privacy.retentionDays == 30) 7 else 30)) }, enabled = enabled) { Text("历史保留：${privacy.retentionDays} 天") }
                TextButton(onClick = { onAction(VoxtAction.CleanupHistory) }, enabled = enabled) { Text("清理过期记录和录音") }
                TextButton(onClick = { clearConfirmation = true }, enabled = enabled) { Text("清除全部历史和录音") }
            }
        }
        if (!transcriptionOnly) item {
            SectionCard("诊断与权限") {
                Text("导出系统版本、CPU 架构、模型信息、输入法状态和错误码，不含你的听写内容。")
                InkButton(onClick = { onAction(VoxtAction.ExportDiagnostics) }) { Text("保存诊断文件") }
                InkButton(onClick = { onAction(VoxtAction.OpenImeSettings) }) { Text("打开输入法设置") }
                Text("离线听写无需联网。只有手动下载模型或使用已开启的 AI 服务时才需要网络。")
            }
        }
    }
    if (clearConfirmation) AlertDialog(
        onDismissRequest = { clearConfirmation = false }, title = { Text("清除全部历史和录音？") },
        text = { Text("将删除此设备保存的听写记录和录音，无法恢复。") },
        confirmButton = { TextButton(onClick = { onAction(VoxtAction.ClearHistory); clearConfirmation = false }) { Text("清除") } },
        dismissButton = { TextButton(onClick = { clearConfirmation = false }) { Text("取消") } },
    )
}
