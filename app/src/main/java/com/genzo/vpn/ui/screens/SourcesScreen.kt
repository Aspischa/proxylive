package com.genzo.vpn.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.genzo.vpn.data.SourceTypes
import com.genzo.vpn.ui.GenzoViewModel
import com.genzo.vpn.ui.components.GenzoCard
import com.genzo.vpn.ui.components.GenzoScreen
import com.genzo.vpn.ui.components.GenzoTextField
import com.genzo.vpn.ui.components.displayUrl
import com.genzo.vpn.ui.components.formatDate

private enum class SourceDialog { NONE, ADD, TEXT }

@Composable
fun SourcesScreen(viewModel: GenzoViewModel) {
    val sources by viewModel.sources.collectAsState()
    var dialog by rememberSaveable { mutableStateOf(SourceDialog.NONE) }
    var name by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(SourceTypes.RAW) }
    var url by rememberSaveable { mutableStateOf("") }
    var schedule by rememberSaveable { mutableStateOf("60") }
    var text by rememberSaveable { mutableStateOf("") }

    GenzoScreen {
        Text("Источники", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Text("GitHub репозитории, RAW, подписки и текстовые импорты. Ненадёжные источники помечаются, а не скрываются.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { dialog = SourceDialog.ADD }) { Text("Добавить") }
            OutlinedButton(onClick = { dialog = SourceDialog.TEXT }) { Text("Текстовый импорт") }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { viewModel.updateAllSources() }) { Text("Обновить все") }
        sources.forEach { source ->
            GenzoCard(source.name) {
                Text("${source.type} · ${displayUrl(source.url)}")
                Text("Интервал: ${source.scheduleMinutes} мин · успешно: ${formatDate(source.lastSuccessAt)}")
                if (source.warning != null) Text(source.warning!!, color = MaterialTheme.colorScheme.secondary)
                if (source.lastError != null) Text(source.lastError!!, color = MaterialTheme.colorScheme.error)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Включен")
                    Switch(checked = source.enabled, onCheckedChange = { viewModel.setSourceEnabled(source.id, it) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { viewModel.updateSource(source.id) }) { Text("Обновить") }
                    TextButton(onClick = { viewModel.deleteSource(source.id) }) { Text("Удалить") }
                }
            }
        }
        if (sources.isEmpty()) Text("Добавьте источник или выполните текстовый импорт.")
    }

    if (dialog == SourceDialog.ADD) {
        AlertDialog(
            onDismissRequest = { dialog = SourceDialog.NONE },
            title = { Text("Новый источник") },
            text = {
                Column {
                    GenzoTextField(name, { name = it }, "Название")
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            SourceTypes.GITHUB_REPO to "GitHub",
                            SourceTypes.RAW to "RAW",
                            SourceTypes.SUBSCRIPTION to "Подписка",
                        ).forEach { (id, label) ->
                            FilterChip(selected = type == id, onClick = { type = id }, label = { Text(label) })
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    GenzoTextField(url, { url = it }, "HTTP(S) URL")
                    Spacer(Modifier.height(8.dp))
                    GenzoTextField(schedule, { schedule = it }, "Интервал в минутах (от 15)")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.addSource(name, type, url, schedule.toIntOrNull() ?: 60)
                    dialog = SourceDialog.NONE
                    name = ""; url = ""; text = ""
                }) { Text("Добавить") }
            },
            dismissButton = { TextButton(onClick = { dialog = SourceDialog.NONE }) { Text("Отмена") } },
        )
    }

    if (dialog == SourceDialog.TEXT) {
        AlertDialog(
            onDismissRequest = { dialog = SourceDialog.NONE },
            title = { Text("Текстовый импорт") },
            text = {
                Column {
                    GenzoTextField(name, { name = it }, "Название")
                    Spacer(Modifier.height(8.dp))
                    GenzoTextField(text, { text = it }, "URI, JSON или подписка", singleLine = false)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.importText(name.ifBlank { "Текстовый импорт" }, text)
                    dialog = SourceDialog.NONE
                    name = ""; text = ""
                }) { Text("Импортировать") }
            },
            dismissButton = { TextButton(onClick = { dialog = SourceDialog.NONE }) { Text("Отмена") } },
        )
    }
}
