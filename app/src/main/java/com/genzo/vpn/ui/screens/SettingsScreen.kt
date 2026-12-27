package com.genzo.vpn.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.genzo.vpn.ui.GenzoViewModel
import com.genzo.vpn.ui.components.GenzoCard
import com.genzo.vpn.ui.components.GenzoScreen
import com.genzo.vpn.ui.components.GenzoTextField

@Composable
fun SettingsScreen(viewModel: GenzoViewModel) {
    val settings by viewModel.settings.collectAsState()
    val context = LocalContext.current
    var backupPassword by rememberSaveable { mutableStateOf("") }

    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importBackupFromUri(uri, backupPassword)
    }
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) viewModel.exportBackupToUri(uri, backupPassword)
    }
    val backgroundPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.setBackgroundImage(uri.toString())
        }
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
        GenzoCard("Фон") {
            Text(
                if (settings.backgroundImageUri.isBlank()) {
                    "Стандартный фон"
                } else {
                    "Пользовательское изображение сохранено"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row {
                Button(onClick = { backgroundPicker.launch(arrayOf("image/*")) }) {
                    Text("Выбрать фон")
                }
                if (settings.backgroundImageUri.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { viewModel.setBackgroundImage(null) }) {
                        Text("Убрать фон")
                    }
                }
            }
            Text("Изображение выбрано на устройстве; данные не загружаются на сервер.")
        }
        Text(
            "Маршрутизация: откройте вкладку «Маршрутизация» внизу экрана.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
}

@Composable
private fun SettingsSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
