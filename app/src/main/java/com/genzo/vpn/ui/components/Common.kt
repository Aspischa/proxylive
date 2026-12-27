package com.genzo.vpn.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun GenzoScreen(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp).padding(bottom = 24.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        content()
    }
}

@Composable
fun GenzoCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
fun GenzoTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    singleLine: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = modifier,
        singleLine = singleLine,
    )
}

fun formatBytes(value: Long): String {
    if (value <= 0) return "0 Б"
    val units = listOf("Б", "КБ", "МБ", "ГБ")
    var amount = value.toDouble()
    var unit = 0
    while (amount >= 1024 && unit < units.lastIndex) {
        amount /= 1024
        unit++
    }
    return "%.1f %s".format(Locale.getDefault(), amount, units[unit])
}

fun formatDate(value: Long?): String = value?.let {
    SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(it))
} ?: "никогда"

fun displayUrl(value: String): String {
    if (value.isBlank()) return "—"
    return runCatching {
        val uri = URI(value)
        buildString {
            append(uri.scheme).append("://").append(uri.host)
            if (uri.port > 0) append(':').append(uri.port)
            if (!uri.path.isNullOrBlank()) append(uri.path)
        }
    }.getOrDefault("URL скрыт")
}
