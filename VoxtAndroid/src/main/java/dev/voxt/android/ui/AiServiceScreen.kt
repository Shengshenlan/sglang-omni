package dev.voxt.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.net.URI

@Composable
fun AiServiceScreen(state: AiServiceUiState, enabled: Boolean, onAction: (VoxtAction) -> Unit) {
    var endpoint by remember(state.endpoint) { mutableStateOf(state.endpoint) }
    var model by remember(state.model) { mutableStateOf(state.model) }
    var apiKey by remember { mutableStateOf("") }
    var cloudEnabled by remember(state.enabled) { mutableStateOf(state.enabled) }
    val validEndpoint = runCatching { URI(endpoint.trim()) }.getOrNull()?.let {
        it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null && it.fragment == null && it.query == null
    } == true
    val host = runCatching { URI(state.endpoint).host?.lowercase().orEmpty() }.getOrDefault("")
    val address = host.split('.').mapNotNull { it.toIntOrNull() }
    val place = when {
        host == "localhost" || host == "[::1]" || host.startsWith("127.") -> "本机"
        host.endsWith(".local") || (address.size == 4 && (address[0] == 10 ||
            (address[0] == 192 && address[1] == 168) || (address[0] == 172 && address[1] in 16..31))) -> "局域网"
        else -> "云端"
    }
    val changed = endpoint.trim() != state.endpoint || model.trim() != state.model || cloudEnabled != state.enabled || apiKey.isNotEmpty()
    val tokens = LocalVoxtTokens.current
    ScreenList {
        item {
            SectionCard("OpenAI 兼容服务") {
                Text("开启后，润色、翻译和改写会将文字发送到此服务。录音不随请求上传。")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("●", color = if (state.enabled) tokens.accent else tokens.text3)
                    PlaceTag(place)
                    if (state.enabled) PlaceTag("已启用", active = true)
                }
                ToggleRow("启用 AI 服务", cloudEnabled, enabled) { cloudEnabled = it }
                ToggleRow("听写后自动润色", state.polishEnabled, enabled && !state.testing) { onAction(VoxtAction.SetPolishEnabled(it)) }
                OutlinedTextField(endpoint, { endpoint = it }, label = { Text("服务地址（HTTPS）") }, singleLine = true, modifier = Modifier.fillMaxWidth(), isError = endpoint.isNotBlank() && !validEndpoint, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(model, { model = it }, label = { Text("模型名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    apiKey, { apiKey = it }, label = { Text(if (state.hasApiKey) "替换 API Key（留空保留）" else "API Key") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                )
                InkButton(
                    onClick = { onAction(VoxtAction.SaveAiService(endpoint.trim(), model.trim(), apiKey.takeIf { it.isNotBlank() }, cloudEnabled)); apiKey = "" },
                    enabled = enabled && changed && (!cloudEnabled || (validEndpoint && model.isNotBlank() && (state.hasApiKey || apiKey.isNotBlank()))),
                ) { Text("保存配置") }
                TextButton(onClick = { onAction(VoxtAction.TestAiService) }, enabled = enabled && !changed && validEndpoint && state.hasApiKey && !state.testing) { Text(if (state.testing) "正在测试…" else "测试已保存的连接") }
                if (state.hasApiKey) TextButton(onClick = { onAction(VoxtAction.ClearApiKey) }, enabled = enabled) { Text("移除 API Key") }
                Text(state.status)
            }
        }
    }
}
