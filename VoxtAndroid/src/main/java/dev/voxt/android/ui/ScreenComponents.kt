package dev.voxt.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
internal fun ScreenList(content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
    )
}

@Composable
internal fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    val tokens = LocalVoxtTokens.current
    Card(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(containerColor = tokens.bg),
        border = BorderStroke(tokens.hairline, tokens.line),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
internal fun InkButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    record: Boolean = false, content: @Composable RowScope.() -> Unit,
) {
    val tokens = LocalVoxtTokens.current
    Button(
        onClick = onClick, modifier = modifier, enabled = enabled,
        shape = RoundedCornerShape(tokens.controlRadius), elevation = null,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (record) tokens.record else tokens.ink,
            contentColor = if (record) Color.White else tokens.onInk,
            disabledContainerColor = tokens.pressed, disabledContentColor = tokens.text3,
        ), content = content,
    )
}

@Composable
internal fun ToggleRow(label: String, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
internal fun PlaceTag(label: String, active: Boolean = false) {
    val tokens = LocalVoxtTokens.current
    Text(
        label, style = MaterialTheme.typography.labelSmall,
        color = if (active) tokens.accentInk else tokens.text2,
        modifier = Modifier.background(if (active) tokens.accent.copy(alpha = 0.12f) else tokens.subtle,
            RoundedCornerShape(tokens.controlRadius)).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

internal fun formatBytes(bytes: Long): String = String.format(Locale.getDefault(), "%.1f MiB", bytes / (1024.0 * 1024.0))
