package dev.voxt.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.voxt.android.llm.AiMode
import dev.voxt.android.llm.AiTurnStatus

@Composable
fun HistoryScreen(history: List<HistoryItemUi>, enabled: Boolean, onAction: (VoxtAction) -> Unit) {
    var query by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf<AiMode?>(null) }
    var status by remember { mutableStateOf<AiTurnStatus?>(null) }
    var exportJson by remember { mutableStateOf(false) }
    var exportConfirmation by remember { mutableStateOf(false) }
    var deletingId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { onAction(VoxtAction.SearchHistory(query, mode, status)) }
    val filtered = history
    val tokens = LocalVoxtTokens.current
    ScreenList {
        item { OutlinedTextField(query, { query = it; onAction(VoxtAction.SearchHistory(query, mode, status)) }, label = { Text("搜索历史") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
        item {
            Row(Modifier.background(tokens.subtle, RoundedCornerShape(tokens.controlRadius))) {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = tokens.text), onClick = {
                    val values = listOf(null) + AiMode.entries
                    mode = values[(values.indexOf(mode) + 1) % values.size]
                    onAction(VoxtAction.SearchHistory(query, mode, status))
                }) { Text(when (mode) { AiMode.TRANSCRIBE_POLISH -> "转录"; AiMode.TRANSLATE -> "翻译"; AiMode.REWRITE -> "改写"; null -> "全部模式" }) }
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = tokens.text), onClick = {
                    val values = listOf(null) + AiTurnStatus.entries
                    status = values[(values.indexOf(status) + 1) % values.size]
                    onAction(VoxtAction.SearchHistory(query, mode, status))
                }) { Text(when (status) { AiTurnStatus.SUCCESS -> "已完成"; AiTurnStatus.RAW_ASR -> "识别原文"; AiTurnStatus.FAILED -> "失败"; AiTurnStatus.CANCELLED -> "已取消"; null -> "全部状态" }) }
            }
            Row {
                TextButton(onClick = { exportJson = false; exportConfirmation = true }, enabled = enabled) { Text("导出 Markdown") }
                TextButton(onClick = { exportJson = true; exportConfirmation = true }, enabled = enabled) { Text("导出 JSONL") }
            }
        }
        if (filtered.isEmpty()) item { Text(if (query.isBlank()) "暂无历史记录" else "没有匹配的记录") }
        items(filtered, key = { it.id }) { entry ->
            SectionCard(entry.timeLabel) {
                Text("${entry.mode} · ${entry.status}")
                Text("识别原文")
                Text(entry.original)
                if (entry.result.isNotBlank() && entry.result != entry.original) {
                    Text("处理结果")
                    Text(entry.result)
                }
                Row {
                    TextButton(onClick = { onAction(VoxtAction.RetryHistory(entry.id)) }, enabled = enabled && entry.canRetry) { Text("重新处理") }
                    TextButton(onClick = { onAction(VoxtAction.CopyHistory(entry.id)) }, enabled = enabled) { Text("复制") }
                    TextButton(onClick = { deletingId = entry.id }, enabled = enabled) { Text("删除", color = tokens.record) }
                }
            }
        }
    }
    if (exportConfirmation) AlertDialog(
        onDismissRequest = { exportConfirmation = false }, title = { Text("导出历史记录？") },
        text = { Text("文件包含语音原文和处理结果，请选择可信的保存位置。诊断导出不包含这些内容。") },
        confirmButton = { TextButton(onClick = { onAction(if (exportJson) VoxtAction.ExportHistoryJsonLines else VoxtAction.ExportHistory); exportConfirmation = false }) { Text("选择保存位置") } },
        dismissButton = { TextButton(onClick = { exportConfirmation = false }) { Text("取消") } },
    )
    deletingId?.let { id ->
        AlertDialog(
            onDismissRequest = { deletingId = null }, title = { Text("删除这条记录？") }, text = { Text("删除后无法恢复。") },
            confirmButton = { TextButton(onClick = { onAction(VoxtAction.DeleteHistory(id)); deletingId = null }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deletingId = null }) { Text("取消") } },
        )
    }
}
