package com.genzo.vpn.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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

@Composable
fun GithubDownloadScreen(viewModel: GenzoViewModel) {
    val sources by viewModel.sources.collectAsState()
    val profiles by viewModel.profiles.collectAsState()
    var url by rememberSaveable { mutableStateOf("") }
    val githubSources = sources.filter { it.type == SourceTypes.GITHUB_REPO }

    GenzoScreen {
        Text(
            "Скачать из GitHub",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text("Публичный репозиторий или файл: профили скачиваются как текст и не выполняются.")
        GenzoCard("Новый GitHub-источник") {
            GenzoTextField(
                value = url,
                onValueChange = { url = it },
                label = "https://github.com/owner/repo или ссылка на файл",
                singleLine = false,
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { viewModel.downloadGithub(url) },
                enabled = url.isNotBlank(),
            ) { Text("Скачать и импортировать") }
            Text(
                "Поддерживаются VLESS, VMess, Shadowsocks, Trojan, Hysteria 2, TUIC, SOCKS и HTTP.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (githubSources.isNotEmpty()) {
            OutlinedButton(onClick = { viewModel.updateGithubSources() }) {
                Text("Обновить все GitHub")
            }
            Spacer(Modifier.height(8.dp))
        }
        githubSources.forEach { source ->
            val profileCount = profiles.count { it.sourceId == source.id }
            GenzoCard(source.name) {
                Text(displayUrl(source.url))
                Text("Профилей: $profileCount · успешно: ${formatDate(source.lastSuccessAt)}")
                if (source.warning != null) {
                    Text(source.warning!!, color = MaterialTheme.colorScheme.secondary)
                }
                if (source.lastError != null) {
                    Text(source.lastError!!, color = MaterialTheme.colorScheme.error)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { viewModel.updateSource(source.id) }) { Text("Обновить") }
                    TextButton(onClick = { viewModel.deleteSource(source.id) }) { Text("Удалить") }
                }
            }
        }
        if (githubSources.isEmpty()) {
            Text("Добавьте публичный репозиторий или RAW-ссылку на файл конфигураций.")
        }
    }
}
