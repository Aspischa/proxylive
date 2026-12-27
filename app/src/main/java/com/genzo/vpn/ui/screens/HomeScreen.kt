package com.genzo.vpn.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.genzo.vpn.core.CoreMode
import com.genzo.vpn.core.CoreStatus
import com.genzo.vpn.ui.GenzoViewModel
import com.genzo.vpn.ui.components.GenzoCard
import com.genzo.vpn.ui.components.GenzoScreen
import com.genzo.vpn.ui.components.formatBytes

@Composable
fun HomeScreen(viewModel: GenzoViewModel) {
    val core by viewModel.coreState.collectAsState()
    val profiles by viewModel.profiles.collectAsState()
    val connected = core.status == CoreStatus.CONNECTED && core.mode == CoreMode.VPN
    val statusText = when (core.status) {
        CoreStatus.STOPPED -> "Отключён"
        CoreStatus.STARTING -> "Подключение…"
        CoreStatus.PROXY_READY -> "Локальный прокси активен"
        CoreStatus.CONNECTED -> "VPN подключён"
        CoreStatus.ERROR -> "Ошибка"
    }
    val statusColor = when (core.status) {
        CoreStatus.CONNECTED -> MaterialTheme.colorScheme.primary
        CoreStatus.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.secondary
    }
    GenzoScreen {
        Text("Genzo", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Text("Собственный Android VPN клиент", color = MaterialTheme.colorScheme.onSurfaceVariant)
        GenzoCard("Подключение") {
            Text(statusText, color = statusColor, style = MaterialTheme.typography.titleLarge)
            if (!core.profileName.isNullOrBlank()) Text(core.profileName!!)
            if (core.error != null) Text(core.error!!, color = MaterialTheme.colorScheme.error)
            if (core.status == CoreStatus.STARTING) LinearProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Row {
                Button(
                    onClick = { viewModel.connectFastest() },
                    enabled = profiles.isNotEmpty() && !connected,
                ) { Text("Подключить fastest") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { viewModel.disconnect() }, enabled = core.status != CoreStatus.STOPPED) {
                    Text("Отключить")
                }
            }
        }
        GenzoCard("Статистика соединения") {
            Text("Текущие: ↑ ${core.stats.connectionsIn} / ↓ ${core.stats.connectionsOut}")
            Text("Скорость: ↑ ${formatBytes(core.stats.uplink)}/с  ↓ ${formatBytes(core.stats.downlink)}/с")
            Text("Всего: ↑ ${formatBytes(core.stats.uplinkTotal)}  ↓ ${formatBytes(core.stats.downlinkTotal)}")
            Text("Профили: ${profiles.size}")
        }
        GenzoCard("Безопасность") {
            Text("Секреты профилей зашифрованы. Журнал конфигурации отключён.")
            Text("Kill switch доступен в Настройках; VPN permission требуется для TUN.")
        }
    }
}
