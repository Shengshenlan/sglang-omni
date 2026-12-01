package dev.voxt.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun DictionaryScreen(dictionary: List<DictionaryItemUi>, enabled: Boolean, onAction: (VoxtAction) -> Unit) {
    var editorOpen by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var phrase by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val tokens = LocalVoxtTokens.current
    ScreenList {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                InkButton(onClick = { editingId = null; phrase = ""; replacement = ""; editorOpen = true }, enabled = enabled) { Text("添加词条") }
            }
            Text("添加姓名、品牌和常用词，让听写更准确。", color = tokens.text2)
        }
        item {
            TextField(query, { query = it }, placeholder = { Text("搜索词典") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                shape = MaterialTheme.shapes.small,
                colors = TextFieldDefaults.colors(unfocusedContainerColor = tokens.subtle, focusedContainerColor = tokens.subtle,
                    unfocusedIndicatorColor = Color.Transparent, focusedIndicatorColor = Color.Transparent))
        }
        item {
            Row {
                TextButton(onClick = { onAction(VoxtAction.PickDictionaryImport) }, enabled = enabled) { Text("导入") }
                TextButton(onClick = { onAction(VoxtAction.ExportDictionary(true)) }, enabled = enabled) { Text("导出 JSON") }
                TextButton(onClick = { onAction(VoxtAction.ExportDictionary(false)) }, enabled = enabled) { Text("导出文本") }
            }
            HorizontalDivider()
        }
        val filtered = dictionary.filter { it.phrase.contains(query, ignoreCase = true) || it.replacement.contains(query, ignoreCase = true) }
        if (filtered.isEmpty()) item { Text("暂无匹配的词条", color = tokens.text2) }
        items(filtered, key = { it.id }) { entry ->
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(entry.replacement.ifBlank { entry.phrase }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (entry.replacement.isBlank()) "专有名词" else "识别为 ${entry.phrase}", color = tokens.text2,
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { editingId = entry.id; phrase = entry.phrase; replacement = entry.replacement; editorOpen = true }, enabled = enabled) { Text("编辑") }
                    TextButton(onClick = { onAction(VoxtAction.DeleteDictionaryEntry(entry.id)) }, enabled = enabled) { Text("删除", color = tokens.record) }
                }
                HorizontalDivider()
            }
        }
    }
    if (editorOpen) AlertDialog(
        onDismissRequest = { editorOpen = false },
        title = { Text(if (editingId == null) "添加词条" else "编辑词条") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(phrase, { phrase = it }, label = { Text("识别词语") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(replacement, { replacement = it }, label = { Text("替换为（留空用于专有名词）") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
        },
        confirmButton = {
            InkButton(onClick = {
                onAction(editingId?.let { VoxtAction.EditDictionaryEntry(it, phrase.trim(), replacement.trim()) }
                    ?: VoxtAction.AddDictionaryEntry(phrase.trim(), replacement.trim()))
                editorOpen = false
            }, enabled = enabled && phrase.isNotBlank() && phrase.length <= 100 && replacement.length <= 200) { Text("保存词条") }
        },
        dismissButton = { TextButton(onClick = { editorOpen = false }) { Text("取消") } },
    )
}
