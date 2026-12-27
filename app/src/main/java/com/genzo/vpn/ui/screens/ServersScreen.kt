package com.genzo.vpn.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.genzo.vpn.data.ProfileEntity
import com.genzo.vpn.ui.GenzoViewModel
import com.genzo.vpn.ui.components.GenzoCard
import com.genzo.vpn.ui.components.GenzoScreen
import com.genzo.vpn.ui.components.GenzoTextField

private enum class ServerDialog { NONE, MANUAL, TEXT }

@Composable
fun ServersScreen(viewModel: GenzoViewModel) {
    val profiles by viewModel.profiles.collectAsState()
    val progress by viewModel.latencyProgress.collectAsState()
    var dialog by rememberSaveable { mutableStateOf(ServerDialog.NONE) }
    var input by rememberSaveable { mutableStateOf("") }
    var sourceName by rememberSaveable { mutableStateOf("Текстовый импорт") }
    var sortMode by rememberSaveable { mutableStateOf("NAME") }

    val sorted = when (sortMode) {
        "LATENCY" -> profiles.sortedWith(compareBy<ProfileEntity> { it.latencyMs ?: Int.MAX_VALUE }.thenBy { it.name })
        "STATUS" -> profiles.sortedWith(compareBy<ProfileEntity> { it.latencyStatus }.thenBy { it.name })
        else -> profiles.sortedBy { it.name.lowercase() }
    }
    GenzoScreen {
        Text("Серверы", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { dialog = ServerDialog.MANUAL }) { Text("Вручную") }
            OutlinedButton(onClick = { dialog = ServerDialog.TEXT }) { Text("Текст") }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { viewModel.startLatencyTest() }, enabled = profiles.isNotEmpty() && !progress.running) {
                Text("Проверить все")
            }
            if (progress.running) {
                OutlinedButton(onClick = { viewModel.cancelLatencyTest() }) { Text("Отменить") }
            } else {
                OutlinedButton(onClick = { viewModel.connectFastest() }, enabled = profiles.isNotEmpty()) {
                    Text("Fastest")
                }
            }
        }
        if (progress.total > 0 || progress.message.isNotEmpty()) {
            GenzoCard("Проверка через прокси") {
                if (progress.running) {
                    LinearProgressIndicator(
                        progress = if (progress.total == 0) 0f else progress.completed.toFloat() / progress.total,
                    )
                }
                Text("${progress.completed}/${progress.total}  ${progress.message}")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("NAME" to "Имя", "LATENCY" to "Delay", "STATUS" to "Статус").forEach { (id, label) ->
                FilterChip(
                    selected = sortMode == id,
                    onClick = { sortMode = id },
                    label = { Text(label) },
                )
            }
        }
        sorted.forEach { profile ->
            GenzoCard(profile.name) {
                Text("${profile.protocol} · ${profile.host}:${profile.port}")
                val color = when (profile.latencyStatus) {
                    "SUCCESS" -> MaterialTheme.colorScheme.primary
                    "FAILED" -> MaterialTheme.colorScheme.error
                    "TESTING" -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    when (profile.latencyStatus) {
                        "SUCCESS" -> "${profile.latencyMs} мс"
                        "FAILED" -> "Ошибка теста"
                        "TESTING" -> "Тестируется…"
                        "CANCELLED" -> "Отменено"
                        else -> "Не проверен"
                    },
                    color = color,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { viewModel.connect(profile.id) }) { Text("Подключить") }
                    TextButton(onClick = { viewModel.startLatencyTest(profile.id) }, enabled = !progress.running) {
                        Text("Тест")
                    }
                    TextButton(onClick = { viewModel.deleteProfile(profile.id) }) { Text("Удалить") }
                }
            }
        }
        if (profiles.isEmpty()) Text("Профили появятся после ручного добавления, импорта или обновления источника.")
    }

    if (dialog != ServerDialog.NONE) {
        AlertDialog(
            onDismissRequest = { dialog = ServerDialog.NONE },
            title = { Text(if (dialog == ServerDialog.MANUAL) "Новый профиль" else "Импорт текста") },
            text = {
                Column {
                    if (dialog == ServerDialog.TEXT) {
                        GenzoTextField(sourceName, { sourceName = it }, "Название источника")
                        Spacer(Modifier.height(8.dp))
                    }
                    GenzoTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = "URI, JSON или список URI",
                        singleLine = false,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (dialog == ServerDialog.MANUAL) viewModel.addManual(input) else viewModel.importText(sourceName, input)
                        dialog = ServerDialog.NONE
                        input = ""
                    },
                ) { Text("Импортировать") }
            },
            dismissButton = { TextButton(onClick = { dialog = ServerDialog.NONE }) { Text("Отмена") } },
        )
    }
}
