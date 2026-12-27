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
import androidx.compose.ui.unit.dp
import com.genzo.vpn.ui.GenzoViewModel
import com.genzo.vpn.ui.components.GenzoCard
import com.genzo.vpn.ui.components.GenzoScreen
import com.genzo.vpn.ui.components.GenzoTextField
import com.genzo.vpn.ui.components.displayUrl

private enum class RoutingDialog { NONE, ADD, RULES }

@Composable
fun RoutingScreen(viewModel: GenzoViewModel) {
    val lists by viewModel.routingLists.collectAsState()
    var routingDialog by rememberSaveable { mutableStateOf(RoutingDialog.NONE) }
    var editingListId by rememberSaveable { mutableStateOf<String?>(null) }
    var rulesText by rememberSaveable { mutableStateOf("") }
    var exportListId by rememberSaveable { mutableStateOf<String?>(null) }
    var importListId by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("DOMAIN") }
    var action by rememberSaveable { mutableStateOf("PROXY") }
    var sourceUrl by rememberSaveable { mutableStateOf("") }
    var priority by rememberSaveable { mutableStateOf("100") }

    val importRules = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = importListId
        if (uri != null && id != null) viewModel.importRoutingRulesFromUri(uri, id)
        importListId = null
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
        Text(
            "Маршрутизация",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text("Домены, IP и CIDR. Меньшее число priority выполняется раньше; дубликаты удаляются.")
        Button(onClick = { routingDialog = RoutingDialog.ADD }) { Text("Добавить список") }
        lists.forEach { list ->
            GenzoCard("${list.name} · ${list.kind}") {
                Text("Priority ${list.priority} · ${list.action} · правил: ${list.entryCount}")
                if (list.sourceUrl.isNotBlank()) Text(displayUrl(list.sourceUrl))
                if (list.lastError != null) {
                    Text(list.lastError!!, color = MaterialTheme.colorScheme.error)
                }
                if (list.lastWarning != null) {
                    Text(list.lastWarning!!, color = MaterialTheme.colorScheme.secondary)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Включен")
                    Switch(
                        checked = list.enabled,
                        onCheckedChange = { enabled ->
                            viewModel.updateRoutingList(list.copy(enabled = enabled))
                        },
                    )
                }
                Row {
                    if (list.sourceUrl.isNotBlank()) {
                        TextButton(onClick = { viewModel.updateRoutingFromUrl(list.id) }) { Text("URL") }
                    }
                    TextButton(onClick = {
                        editingListId = list.id
                        routingDialog = RoutingDialog.RULES
                    }) { Text("Правила") }
                    TextButton(onClick = {
                        importListId = list.id
                        importRules.launch(arrayOf("text/plain", "application/octet-stream"))
                    }) { Text("Импорт") }
                    TextButton(onClick = {
                        exportListId = list.id
                        exportRules.launch("genzo-rules.txt")
                    }) { Text("Экспорт") }
                    TextButton(onClick = { viewModel.deleteRoutingList(list.id) }) { Text("Удалить") }
                }
            }
        }
        if (lists.isEmpty()) {
            Text("Добавьте список доменов, IP-адресов или CIDR-сетей для маршрутизации.")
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
                            FilterChip(
                                selected = kind == id,
                                onClick = { kind = id },
                                label = { Text(label) },
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row {
                        listOf("PROXY" to "Proxy", "DIRECT" to "Direct", "BLOCK" to "Block").forEach { (id, label) ->
                            FilterChip(
                                selected = action == id,
                                onClick = { action = id },
                                label = { Text(label) },
                            )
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
                    name = ""
                    sourceUrl = ""
                }) { Text("Добавить") }
            },
            dismissButton = {
                TextButton(onClick = { routingDialog = RoutingDialog.NONE }) { Text("Отмена") }
            },
        )
    }

    if (routingDialog == RoutingDialog.RULES) {
        AlertDialog(
            onDismissRequest = {
                routingDialog = RoutingDialog.NONE
                editingListId = null
            },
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
                TextButton(onClick = {
                    routingDialog = RoutingDialog.NONE
                    editingListId = null
                }) { Text("Отмена") }
            },
        )
    }
}
