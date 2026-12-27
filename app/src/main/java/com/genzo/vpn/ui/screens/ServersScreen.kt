package com.genzo.vpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.genzo.vpn.data.ProfileEntity
import com.genzo.vpn.data.SourceTypes
import com.genzo.vpn.ui.GenzoViewModel
import com.genzo.vpn.ui.components.GenzoTextField

private enum class ServerDialog { NONE, MANUAL, TEXT }

@Composable
fun ServersScreen(viewModel: GenzoViewModel) {
    val profiles by viewModel.profiles.collectAsState()
    val sources by viewModel.sources.collectAsState()
    val progress by viewModel.latencyProgress.collectAsState()
    val sourceUpdateRunning by viewModel.sourceUpdateRunning.collectAsState()
    var dialog by rememberSaveable { mutableStateOf(ServerDialog.NONE) }
    var input by rememberSaveable { mutableStateOf("") }
    var sourceName by rememberSaveable { mutableStateOf("Текстовый импорт") }
    var sortMode by rememberSaveable { mutableStateOf("NAME") }
    var sortMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var menuProfileId by rememberSaveable { mutableStateOf<String?>(null) }

    val sorted = remember(profiles, sortMode) {
        when (sortMode) {
            "LATENCY" -> profiles.sortedWith(
                compareBy<ProfileEntity> { it.latencyMs ?: Int.MAX_VALUE }.thenBy { it.name.lowercase() },
            )
            "STATUS" -> profiles.sortedWith(
                compareBy<ProfileEntity> { it.latencyStatus }.thenBy { it.name.lowercase() },
            )
            else -> profiles.sortedBy { it.name.lowercase() }
        }
    }
    val sourceProfileCount = profiles.count { it.sourceId != null }
    val canUpdateSources = sources.any { it.enabled && it.type != SourceTypes.MANUAL }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { viewModel.pingAllServers() },
                    enabled = profiles.isNotEmpty() && !progress.running,
                ) {
                    Icon(Icons.Filled.Speed, contentDescription = "Пинг всех серверов")
                }
                IconButton(onClick = { dialog = ServerDialog.TEXT }) {
                    Icon(Icons.Filled.ContentPaste, contentDescription = "Импорт из текста")
                }
                FilledTonalIconButton(onClick = { dialog = ServerDialog.MANUAL }) {
                    Icon(Icons.Filled.Add, contentDescription = "Добавить сервер вручную")
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Серверы",
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "Конфигурации и проверка задержки",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Подписки и источники", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (sourceUpdateRunning) "Обновление…"
                            else "Серверов из источников: $sourceProfileCount",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "Всего профилей: ${profiles.size} · Источников: ${sources.size}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = { viewModel.updateAllSources() },
                        enabled = canUpdateSources && !sourceUpdateRunning,
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Обновить все источники")
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { viewModel.pingAllServers() },
                    enabled = profiles.isNotEmpty() && !progress.running,
                ) {
                    Icon(Icons.Filled.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Пинг")
                }
                OutlinedButton(
                    onClick = { viewModel.connectFastest() },
                    enabled = profiles.isNotEmpty() && !progress.running,
                ) { Text("Быстрейший") }
            }
        }

        if (progress.total > 0 || progress.message.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Пинг всех серверов", style = MaterialTheme.typography.titleMedium)
                        if (progress.running) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = if (progress.total == 0) 0f
                                else progress.completed.toFloat() / progress.total,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "${progress.completed}/${progress.total} · ${progress.message}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (progress.running) {
                            TextButton(onClick = { viewModel.cancelLatencyTest() }) { Text("Отменить") }
                        }
                    }
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Профилей: ${sorted.size}",
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box {
                    TextButton(onClick = { sortMenuExpanded = true }) {
                        Text("Сортировка: ${sortLabel(sortMode)}")
                    }
                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                    ) {
                        listOf("NAME" to "По названию", "LATENCY" to "По задержке", "STATUS" to "По статусу")
                            .forEach { (id, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        sortMode = id
                                        sortMenuExpanded = false
                                    },
                                )
                            }
                    }
                }
            }
        }

        if (profiles.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text("Пока нет серверов", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Добавьте профиль вручную, импортируйте текст или обновите источник.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        itemsIndexed(items = sorted, key = { _, profile -> profile.id }) { index, profile ->
            ServerProfileRow(
                profile = profile,
                index = index,
                latencyRunning = progress.running,
                menuExpanded = menuProfileId == profile.id,
                onMenuExpandedChange = { menuProfileId = if (it) profile.id else null },
                onConnect = { viewModel.connect(profile.id) },
                onPing = { viewModel.startLatencyTest(profile.id) },
                onDelete = { viewModel.deleteProfile(profile.id) },
            )
        }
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
                        if (dialog == ServerDialog.MANUAL) viewModel.addManual(input)
                        else viewModel.importText(sourceName, input)
                        dialog = ServerDialog.NONE
                        input = ""
                    },
                ) { Text("Импортировать") }
            },
            dismissButton = { TextButton(onClick = { dialog = ServerDialog.NONE }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun ServerProfileRow(
    profile: ProfileEntity,
    index: Int,
    latencyRunning: Boolean,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    onConnect: () -> Unit,
    onPing: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    protocolIcon(profile.protocol),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Public,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${index + 1}. ${profile.name}",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "${profile.host}:${profile.port}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        profile.protocol.uppercase(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                    LatencyStatus(profile)
                }
            }
            Box {
                IconButton(onClick = { onMenuExpandedChange(true) }) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "Действия с сервером ${profile.name}",
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { onMenuExpandedChange(false) },
                ) {
                    DropdownMenuItem(
                        text = { Text("Подключить") },
                        onClick = {
                            onMenuExpandedChange(false)
                            onConnect()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Проверить задержку") },
                        enabled = !latencyRunning,
                        onClick = {
                            onMenuExpandedChange(false)
                            onPing()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Удалить") },
                        onClick = {
                            onMenuExpandedChange(false)
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LatencyStatus(profile: ProfileEntity) {
    when (profile.latencyStatus) {
        "SUCCESS" -> Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                profile.latencyMs?.let { "$it мс" } ?: "Успешно",
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        "FAILED" -> Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp),
            )
            Text("Ошибка теста", color = MaterialTheme.colorScheme.error)
        }
        "TESTING" -> Text("Тестируется…", color = MaterialTheme.colorScheme.secondary)
        "CANCELLED" -> Text("Отменено", color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> Text("Не проверен", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun protocolIcon(protocol: String): ImageVector = when (protocol.uppercase()) {
    "VLESS" -> Icons.Filled.Public
    "VMESS" -> Icons.Filled.Wifi
    "SHADOWSOCKS", "SS" -> Icons.Filled.Key
    "TROJAN", "TUIC" -> Icons.Filled.Shield
    "HYSTERIA", "HYSTERIA2" -> Icons.Filled.Speed
    else -> Icons.Filled.Dns
}

private fun sortLabel(mode: String): String = when (mode) {
    "LATENCY" -> "задержке"
    "STATUS" -> "статусу"
    else -> "названию"
}
