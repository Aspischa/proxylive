package com.genzo.vpn.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.genzo.vpn.data.RoutingListEntity
import com.genzo.vpn.ui.GenzoViewModel
import com.genzo.vpn.ui.components.GenzoCard
import com.genzo.vpn.ui.components.GenzoScreen
import com.genzo.vpn.ui.components.GenzoTextField
import com.genzo.vpn.ui.components.displayUrl

private enum class RoutingDialog { NONE, ADD, RULES }

@Composable
fun SettingsScreen(viewModel: GenzoViewModel) {
    val settings by viewModel.settings.collectAsState()
    val lists by viewModel.routingLists.collectAsState()
    var backupPassword by rememberSaveable { mutableStateOf("") }
    var routingDialog by rememberSaveable { mutableStateOf(RoutingDialog.NONE) }
    var editingListId by rememberSaveable { mutableStateOf<String?>(null) }
    var rulesText by rememberSaveable { mutableStateOf("") }
    var exportListId by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("DOMAIN") }
    var action by rememberSaveable { mutableStateOf("PROXY") }
    var sourceUrl by rememberSaveable { mutableStateOf("") }
    var priority by rememberSaveable { mutableStateOf("100") }

    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importBackupFromUri(uri, backupPassword)
    }
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) viewModel.exportBackupToUri(uri, backupPassword)
    }
    val exportRules = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val id = exportListId
        if (uri != null && id != null) viewModel.exportRoutingRulesToUri(uri, id)
        exportListId = null
    }

    LaunchedEffect(editingListId) {
        val id = editingListId
        if (id != null) rulesText = viewModel.routingRuleText(id)
    }

    GenzoScreen {
        Text("Настройки", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        GenzoCard("Интерфейс и tunnel") {
            SettingsSwitch("Тёмная тема (по умолчанию)", settings.darkMode) { enabled ->
                viewModel.updateSettings { current -> current.copy(darkMode = enabled) }
            }
            SettingsSwitch("IPv6", settings.ipv6Enabled) {
                viewModel.updateSettings { current -> current.copy(ipv6Enabled = it) }
            }
            SettingsSwitch("Split tunnel / локальные сети", settings.splitTunnel) {
                viewModel.updateSettings { current -> current.copy(splitTunnel = it) }
            }
            SettingsSwitch("Kill switch (блокировать утечки)", settings.killSwitch) {
                viewModel.updateSettings { current -> current.copy(killSwitch = it) }
            }
        }
        GenzoCard("DNS") {
            Row {
                listOf("SYSTEM" to "Системный", "CUSTOM" to "Пользовательский").forEach { (id, label) ->
                    FilterChip(
                        selected = settings.dnsMode == id,
                        onClick = { viewModel.updateSettings { current -> current.copy(dnsMode = id) } },
                        label = { Text(label) },
                    )
                    Spacer(Modifier.width(4.dp))
                }
            }
            if (settings.dnsMode == "CUSTOM") {
                Spacer(Modifier.height(8.dp))
                GenzoTextField(settings.customDnsUrl, { value ->
                    viewModel.updateSettings { it.copy(customDnsUrl = value) }
                }, "HTTPS DNS URL")
                SettingsSwitch("DNS через прокси", settings.dnsThroughProxy) {
                    viewModel.updateSettings { current -> current.copy(dnsThroughProxy = it) }
                }
            }
            Text("Системный DNS не отправляет запросы стороннему DNS-провайдеру.")
        }
        GenzoCard("Маршрут по умолчанию") {
            Row {
                listOf("proxy" to "Через прокси", "direct" to "Напрямую").forEach { (id, label) ->
                    FilterChip(
                        selected = settings.defaultOutbound == id,
                        onClick = { viewModel.updateSettings { current -> current.copy(defaultOutbound = id) } },
                        label = { Text(label) },
                    )
                    Spacer(Modifier.width(4.dp))
                }
            }
        }
        GenzoCard("Проверка задержки") {
            GenzoTextField(settings.latencyUrl, { value ->
                viewModel.updateSettings { it.copy(latencyUrl = value) }
            }, "HTTP(S) URL проверки")
            GenzoTextField(settings.latencyTimeoutMs.toString(), { value ->
                value.toIntOrNull()?.let { timeout ->
                    viewModel.updateSettings { it.copy(latencyTimeoutMs = timeout.coerceIn(2_000, 60_000)) }
                }
            }, "Таймаут, мс")
        }
        GenzoCard("Списки маршрутизации") {
            Text("Домены, IP и CIDR. Меньшее число priority выполняется раньше; дубликаты удаляются.")
            Button(onClick = { routingDialog = RoutingDialog.ADD }) { Text("Добавить список") }
            lists.forEach { list ->
                GenzoCard("${list.name} · ${list.kind}") {
                    Text("Priority ${list.priority} · ${list.action} · правил: ${list.entryCount}")
                    if (list.sourceUrl.isNotBlank()) Text(displayUrl(list.sourceUrl))
                    if (list.lastError != null) Text(list.lastError!!, color = MaterialTheme.colorScheme.error)
                    if (list.lastWarning != null) Text(list.lastWarning!!, color = MaterialTheme.colorScheme.secondary)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Включен")
                        Switch(checked = list.enabled, onCheckedChange = { enabled ->
                            viewModel.updateRoutingList(list.copy(enabled = enabled))
                        })
                    }
                    Row {
                        if (list.sourceUrl.isNotBlank()) {
                            TextButton(onClick = { viewModel.updateRoutingFromUrl(list.id) }) { Text("URL") }
                        }
                        TextButton(onClick = {
                            editingListId = list.id
                            routingDialog = RoutingDialog.RULES
                        }) { Text("Правила") }
                        TextButton(onClick = { exportListId = list.id; exportRules.launch("genzo-rules.txt") }) {
                            Text("Экспорт")
                        }
                        TextButton(onClick = { viewModel.deleteRoutingList(list.id) }) { Text("Удалить") }
                    }
                }
            }
        }
        GenzoCard("Зашифрованная резервная копия") {
            Text("AES-GCM + PBKDF2. Пароль нужен и для экспорта, и для импорта.")
            OutlinedTextField(
                value = backupPassword,
                onValueChange = { backupPassword = it },
                label = { Text("Пароль копии (минимум 8 символов)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
            Spacer(Modifier.height(8.dp))
            Row {
                Button(
                    onClick = { exportBackup.launch("genzo-backup.genzo") },
                    enabled = backupPassword.length >= 8,
                ) { Text("Экспорт") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = { importBackup.launch(arrayOf("*/*")) },
                    enabled = backupPassword.length >= 8,
                ) { Text("Импорт") }
            }
        }
    }

    if (routingDialog == RoutingDialog.ADD) {
        AlertDialog(
            onDismissRequest = { routingDialog = RoutingDialog.NONE },
            title = { Text("Новый список маршрутов") },
            text = {
                Column {
                    GenzoTextField(name, { name = it }, "Название")
                    Spacer(Modifier.height(8.dp))
                    Row {
                        listOf("DOMAIN" to "Домены", "IP" to "IP", "CIDR" to "CIDR").forEach { (id, label) ->
                            FilterChip(selected = kind == id, onClick = { kind = id }, label = { Text(label) })
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row {
                        listOf("PROXY" to "Proxy", "DIRECT" to "Direct", "BLOCK" to "Block").forEach { (id, label) ->
                            FilterChip(selected = action == id, onClick = { action = id }, label = { Text(label) })
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    GenzoTextField(sourceUrl, { sourceUrl = it }, "URL списка (необязательно)")
                    Spacer(Modifier.height(8.dp))
                    GenzoTextField(priority, { priority = it }, "Priority")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.addRoutingList(name, kind, action, sourceUrl, priority.toIntOrNull() ?: 100)
                    routingDialog = RoutingDialog.NONE
                    name = ""; sourceUrl = ""
                }) { Text("Добавить") }
            },
            dismissButton = { TextButton(onClick = { routingDialog = RoutingDialog.NONE }) { Text("Отмена") } },
        )
    }

    if (routingDialog == RoutingDialog.RULES) {
        AlertDialog(
            onDismissRequest = { routingDialog = RoutingDialog.NONE; editingListId = null },
            title = { Text("Правила списка") },
            text = {
                GenzoTextField(rulesText, { rulesText = it }, "По одному правилу на строку", singleLine = false)
            },
            confirmButton = {
                TextButton(onClick = {
                    editingListId?.let { viewModel.replaceRoutingRules(it, rulesText) }
                    routingDialog = RoutingDialog.NONE
                    editingListId = null
                }) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { routingDialog = RoutingDialog.NONE; editingListId = null }) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun SettingsSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
