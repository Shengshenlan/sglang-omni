package dev.voxt.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import dev.voxt.android.models.LocalModelState

@Composable
fun ModelsScreen(state: ModelsUiState, enabled: Boolean, onAction: (VoxtAction) -> Unit) {
    var deleting by remember { mutableStateOf<LocalModelState?>(null) }
    val tokens = LocalVoxtTokens.current
    ScreenList {
        item { Text("已安装 ${formatBytes(state.installedBytes)} · 未完成下载 ${formatBytes(state.partialBytes)}") }
        items(state.models, key = { it.spec.id }) { model ->
            val busy = state.busyModelId == model.spec.id
            val progress = state.progress?.takeIf { it.modelId == model.spec.id }
            SectionCard(model.spec.displayName + if (model.spec.recommended) " · 推荐" else "") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("●", color = if (model.active) tokens.accent else tokens.text3)
                    PlaceTag("本机")
                    if (model.active) PlaceTag("正在使用", active = true)
                }
                Text("${model.spec.languages.joinToString(" / ")} · ${model.spec.quantization} · ${formatBytes(model.spec.sizeBytes)}")
                Text(model.spec.recommendation)
                Text(when {
                    model.active -> "正在使用"
                    model.installed -> "已安装"
                    model.downloadedBytes > 0 -> "已暂停 · ${formatBytes(model.downloadedBytes)}"
                    model.spec.bundled -> "随安装包提供 · 待初始化"
                    else -> "尚未下载"
                })
                if (busy) {
                    if (progress != null) {
                        LinearProgressIndicator(progress = { (progress.downloadedBytes.toFloat() / progress.totalBytes.coerceAtLeast(1)).coerceIn(0f, 1f) })
                        Text("${formatBytes(progress.downloadedBytes)} / ${formatBytes(progress.totalBytes)}")
                    } else LinearProgressIndicator()
                    TextButton(onClick = { onAction(VoxtAction.CancelDownload(model.spec.id)) }, enabled = enabled) { Text("暂停下载") }
                } else if (model.installed) {
                    InkButton(onClick = { onAction(VoxtAction.ActivateModel(model.spec.id)) }, enabled = enabled && !model.active && state.busyModelId == null) { Text(if (model.active) "当前模型" else "使用此模型") }
                } else {
                    InkButton(onClick = { onAction(VoxtAction.DownloadModel(model.spec.id)) }, enabled = enabled && state.busyModelId == null) { Text(if (model.downloadedBytes > 0) "继续下载" else if (model.spec.bundled) "安装内置模型" else "下载模型") }
                }
                if (model.installed || model.downloadedBytes > 0) OutlinedButton(
                    onClick = { deleting = model }, enabled = enabled && !model.active && state.busyModelId == null,
                    shape = MaterialTheme.shapes.small, colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.record),
                ) { Text("删除本地文件") }
                if (model.active) Text("切换到其他模型后可删除。")
            }
        }
    }
    deleting?.let { model ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除${model.spec.displayName}？") },
            text = { Text("删除下载文件和未完成的下载。之后可重新安装；APK 中的内置资源不会移除。") },
            confirmButton = { TextButton(onClick = { onAction(VoxtAction.DeleteModel(model.spec.id)); deleting = null }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}
